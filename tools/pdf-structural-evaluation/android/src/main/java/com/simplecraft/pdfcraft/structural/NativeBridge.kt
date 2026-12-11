package com.simplecraft.pdfcraft.structural

internal object NativeBridge {
    init { System.loadLibrary("pdfcraft_structural") }

    @JvmStatic
    private external fun nativeRun(mode: Int, descriptors: IntArray, output: Int, mapping: IntArray,
        angle: Int, password: ByteArray): IntArray?

    fun run(mode: Int, sources: IntArray, output: Int, pairs: IntArray, angle: Int, password: ByteArray): IntArray {
        val stride = if (mode == 3) ASSEMBLY_STRIDE else 2
        if (mode !in 0..6 || sources.size !in 1..MAX_INPUTS || sources.any { it < 0 } ||
            (mode == 4 && (pairs.size != 4 || sources.size != 1)) || (mode == 5 && pairs.isNotEmpty()) ||
            (mode == 6 && (pairs.size !in 4..514 || sources.size != 1 || password.isNotEmpty())) ||
            pairs.size > MAX_PAGES * stride || pairs.size % stride != 0 || password.size > MAX_PASSWORD ||
            password.any { it == 0.toByte() }) fail(StructuralError.INVALID_REQUEST)
        return nativeRun(mode, sources, output, pairs, angle, password) ?: fail(StructuralError.INTERNAL)
    }
}
