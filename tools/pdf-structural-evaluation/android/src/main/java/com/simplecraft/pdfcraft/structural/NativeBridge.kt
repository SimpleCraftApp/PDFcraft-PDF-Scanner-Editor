package com.simplecraft.pdfcraft.structural

internal object NativeBridge {
    init { System.loadLibrary("pdfcraft_structural") }

    @JvmStatic
    private external fun nativeRun(mode: Int, descriptors: IntArray, output: Int, mapping: IntArray,
        angle: Int, password: ByteArray): IntArray?

    @JvmStatic
    private external fun nativeEditingInfo(source: Int, page: Int): ByteArray?
    @JvmStatic
    private external fun nativeContentInfo(source: Int, page: Int): ByteArray?

    fun editingInfo(source: Int, page: Int): ByteArray = nativeEditingInfo(source, page) ?: byteArrayOf()
    fun contentInfo(source: Int, page: Int): ByteArray = nativeContentInfo(source, page) ?: byteArrayOf()

    fun run(mode: Int, sources: IntArray, output: Int, pairs: IntArray, angle: Int, password: ByteArray): IntArray {
        val stride = when (mode) { 3 -> ASSEMBLY_STRIDE; 7, 8, 9 -> 1; else -> 2 }
        val maxWire = when (mode) { 7 -> MAX_EDIT_WIRE; 8 -> MAX_OCR_WIRE; 9 -> MAX_CONTENT_WIRE; else -> MAX_PAGES * stride }
        if (mode !in 0..10 || sources.size !in 1..MAX_INPUTS || sources.any { it < 0 } ||
            (mode == 4 && (pairs.size != 4 || sources.size != 1)) || (mode == 5 && pairs.isNotEmpty()) ||
            (mode == 6 && (pairs.size !in 4..514 || sources.size != 1 || password.isNotEmpty())) ||
            (mode == 7 && (pairs.size !in 8..MAX_EDIT_WIRE || sources.size != 1 || password.isNotEmpty())) ||
            (mode == 8 && (pairs.size < 10 || sources.size != 1 || password.isNotEmpty())) ||
            (mode == 9 && (pairs.size < 13 || sources.size > 2 || password.isNotEmpty())) ||
            pairs.size > maxWire ||
            pairs.size % stride != 0 || password.size > MAX_PASSWORD ||
            password.any { it == 0.toByte() }) fail(StructuralError.INVALID_REQUEST)
        return nativeRun(mode, sources, output, pairs, angle, password) ?: fail(StructuralError.INTERNAL)
    }
}
