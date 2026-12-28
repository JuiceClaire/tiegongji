package com.tiegongji88.auto.ocr

/**
 * OCR 识别出的一行文字，带四点坐标（扁平 8 元数组）和置信度。
 * 坐标只用于稳定阅读顺序和机械证据定位，不用于关键词/版式规则。
 */
data class OcrLine(
    val text: String,
    val score: Float,
    val box: List<Float>,
) {
    val top: Float get() = box.getOrNull(1) ?: 0f
    val left: Float get() = box.getOrNull(0) ?: 0f
    val right: Float get() = box.getOrNull(2) ?: 0f
    val bottom: Float get() = box.getOrNull(5) ?: 0f
}
