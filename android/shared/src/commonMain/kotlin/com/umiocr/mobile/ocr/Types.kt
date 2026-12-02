package com.umiocr.mobile.ocr

/**
 * 一个文本块：四点坐标 + 文本 + 置信度。
 *
 * [pts] 保持检测阶段的原始四点（左上、右上、右下、左下），
 * [nx0..ny1] 是排版解析阶段写入的归一化外接矩形（可能经过整体旋转校正）。
 */
class Block(
    val pts: Array<FloatArray>,
    var text: String,
    var score: Float
) {
    var nx0 = 0f
    var ny0 = 0f
    var nx1 = 0f
    var ny1 = 0f

    /** 该块之后要接的连接符（空格 / 空串 / 换行），由 [Tbpu] 填充 */
    var end: String = ""

    val nw get() = nx1 - nx0
    val nh get() = ny1 - ny0
}

data class OcrResult(
    val text: String,
    val blocks: List<Block>,
    val elapsedMs: Long,
    val width: Int,
    val height: Int
)

enum class LayoutMode(val label: String) {
    SINGLE_LINE("单栏·单行"),
    SINGLE_PARA("单栏·自然段"),
    MULTI_LINE("多栏·单行"),
    MULTI_PARA("多栏·自然段"),
    RAW("不解析排版")
}
