package com.simplecraft.pdfcraft.structural

import android.content.Context
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.system.Os
import com.simplecraft.pdfcraft.reader.*
import kotlinx.coroutines.*
import java.io.*
import java.nio.ByteBuffer
import java.security.KeyStore
import java.security.SecureRandom
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

internal class PrivateStore(
    private val context: Context,
    private val root: File = File(context.noBackupFilesDir, "vault-v1"),
    private val keyProvider: (() -> SecretKey)? = null,
) {
    private val alias = "pdfcraft.vault.v1"
    private val random = SecureRandom()

    @Suppress("DEPRECATION")
    private fun wrappingKey(): SecretKey = keyProvider?.invoke() ?: synchronized(PrivateStore::class.java) {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        store.getKey(alias, null)?.let { return@synchronized it as SecretKey }
        check(entries().isEmpty())
        KeyGenerator.getInstance("AES", "AndroidKeyStore").run {
            init(KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setKeySize(256).setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setUserAuthenticationRequired(true).setUserAuthenticationValidityDurationSeconds(30).build())
            generateKey()
        }
    }

    fun entries() = root.listFiles()?.filter { it.extension == "sealed" }?.sortedBy { it.name }.orEmpty()

    private fun cipher() = Cipher.getInstance("AES/GCM/NoPadding")

    private fun block(key: ByteArray, index: Int, size: Long, bytes: ByteArray, length: Int, mode: Int): ByteArray {
        // Each document has its own random key. The index never repeats within a document.
        val nonce = ByteBuffer.allocate(12).putLong(0).putInt(index).array()
        return cipher().run {
            init(mode, SecretKeySpec(key, "AES"), GCMParameterSpec(128, nonce))
            updateAAD(ByteBuffer.allocate(12).putLong(size).putInt(index).array())
            doFinal(bytes, 0, length)
        }
    }

    suspend fun importPdf(uri: Uri) = withContext(Dispatchers.IO) {
        val transaction = StructuralTransaction(context)
        val input = securityInput(context, uri)
        val (expected, _) = transaction.snapshot(input)
        check(root.isDirectory || root.mkdirs())
        reserve(root, expected.bytes + 65536)
        val id = UUID.randomUUID().toString()
        val pending = File(root, "$id.part")
        val target = File(root, "$id.sealed")
        val key = ByteArray(32).also(random::nextBytes)
        val buffer = ByteArray(262144)
        try {
            val wrapper = cipher().apply {
                init(Cipher.ENCRYPT_MODE, wrappingKey())
                updateAAD(id.toByteArray())
            }
            val wrapped = wrapper.doFinal(key)
            check(wrapper.iv.size == 12 && wrapped.size == 48)
            transaction.acquire(input).use { lease ->
                FileOutputStream(pending).use { stream ->
                    val output = DataOutputStream(stream)
                    output.writeInt(1)
                    output.writeLong(expected.bytes)
                    output.write(wrapper.iv)
                    output.write(wrapped)
                    var offset = 0L
                    var index = 0
                    while (offset < expected.bytes) {
                        currentCoroutineContext().ensureActive()
                        val count = minOf(buffer.size.toLong(), expected.bytes - offset).toInt()
                        check(Os.pread(lease.descriptor.fileDescriptor, buffer, 0, count, offset) == count)
                        output.write(block(key, index++, expected.bytes, buffer, count, Cipher.ENCRYPT_MODE))
                        offset += count
                    }
                    stream.fd.sync()
                }
                lease.checkAccess()
                check(fingerprint(lease.descriptor, MAX_BYTES) == expected)
                val digest = java.security.MessageDigest.getInstance("SHA-256")
                decrypt(pending) { digest.update(it) }
                check(digest.digest().joinToString("") { "%02x".format(it) }.equals(expected.sha256, true))
                currentCoroutineContext().ensureActive()
                check(pending.renameTo(target))
            }
        } finally {
            pending.delete()
            key.fill(0)
            buffer.fill(0)
        }
    }

    private suspend fun decrypt(file: File, consume: (ByteArray) -> Unit) {
        require(file.parentFile == root)
        DataInputStream(file.inputStream().buffered()).use { input ->
            check(input.readInt() == 1)
            val size = input.readLong()
            check(size in 1..MAX_BYTES)
            val iv = ByteArray(12).also(input::readFully)
            val wrapped = ByteArray(48).also(input::readFully)
            val key = cipher().run {
                init(Cipher.DECRYPT_MODE, wrappingKey(), GCMParameterSpec(128, iv))
                updateAAD(file.nameWithoutExtension.toByteArray())
                doFinal(wrapped)
            }
            try {
                var remaining = size
                var index = 0
                val buffer = ByteArray(262144 + 16)
                while (remaining > 0) {
                    currentCoroutineContext().ensureActive()
                    val count = minOf(262144L, remaining).toInt()
                    input.readFully(buffer, 0, count + 16)
                    val plain = block(key, index++, size, buffer, count + 16, Cipher.DECRYPT_MODE)
                    try { consume(plain) } finally { plain.fill(0) }
                    remaining -= count
                }
                check(input.read() == -1)
            } finally { key.fill(0) }
        }
    }

    suspend fun view(file: File, page: Int) = withContext(Dispatchers.IO) {
        val temp = File.createTempFile("view", ".tmp", root)
        try {
            FileOutputStream(temp).use { output ->
                ParcelFileDescriptor.open(temp, ParcelFileDescriptor.MODE_READ_ONLY).use { descriptor ->
                    check(temp.delete())
                    decrypt(file) { output.write(it) }
                    val document = IsolatedPdfEngine(context).open(PdfSourceLease(descriptor), null)
                    try {
                        val region = RenderRegion.fit(document.geometry(page), 1280, 1280)
                        document.render(page, region) to document.pageCount
                    } finally { withContext(NonCancellable) { document.close() } }
                }
            }
        } finally { temp.delete() }
    }

    suspend fun export(file: File, destination: OutputDestination) = withContext(Dispatchers.IO) {
        val temp = File.createTempFile("export", ".tmp", root)
        try {
            FileOutputStream(temp).use { output ->
                ParcelFileDescriptor.open(temp, ParcelFileDescriptor.MODE_READ_ONLY).use { descriptor ->
                    check(temp.delete())
                    decrypt(file) { output.write(it) }
                    output.fd.sync()
                    val hash = fingerprint(descriptor, MAX_BYTES)
                    val anonymous = File("/proc/self/fd/" + descriptor.fd)
                    destination.publish(UUID.randomUUID(), listOf("Export.pdf"), listOf(Artifact(anonymous, hash)),
                        emptyList(), emptyList()) {}
                }
            }
        } finally { temp.delete() }
    }
}
