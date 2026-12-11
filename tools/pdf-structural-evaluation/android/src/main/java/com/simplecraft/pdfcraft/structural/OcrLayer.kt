package com.simplecraft.pdfcraft.structural

internal const val MAX_OCR_WIRE = 72_000
internal data class OcrLayerWord(val left: Int, val top: Int, val right: Int, val bottom: Int, val text: String)
internal data class OcrLayer(val page: Int, val orientation: Int, val words: List<OcrLayerWord>)

internal fun ocrLayerWire(layers: List<OcrLayer>): IntArray {
    if (layers.size !in 1..16 || layers.map(OcrLayer::page).distinct().size != layers.size ||
        layers.any { it.page !in 0 until MAX_PAGES || it.orientation !in listOf(0, 90, 180, 270) || it.words.size !in 1..1000 })
        fail(StructuralError.INVALID_REQUEST)
    val size = 1L + layers.sumOf { 3L + it.words.sumOf { word -> 5L + word.text.length } }
    if (size > MAX_OCR_WIRE) fail(StructuralError.SIZE_LIMIT)
    return IntArray(size.toInt()).apply {
        var i = 0
        this[i++] = layers.size
        for (layer in layers) {
            this[i++] = layer.page
            this[i++] = layer.orientation
            this[i++] = layer.words.size
            for (word in layer.words) {
                if (word.left !in 0 until word.right || word.top !in 0 until word.bottom ||
                    word.right > 10_000 || word.bottom > 10_000 || word.text.length !in 1..160 ||
                    word.text.any(Char::isISOControl)) fail(StructuralError.INVALID_REQUEST)
                this[i++] = word.left
                this[i++] = word.top
                this[i++] = word.right
                this[i++] = word.bottom
                this[i++] = word.text.length
                word.text.forEach { this[i++] = it.code }
            }
        }
    }
}
