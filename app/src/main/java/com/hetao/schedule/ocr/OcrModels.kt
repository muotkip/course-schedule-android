package com.hetao.schedule.ocr

/**
 * 文本行的矩形区域。
 * 刻意不用 android.graphics.Rect,以便解析逻辑能在纯 JVM 单元测试中运行。
 */
data class TextBox(
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int
) {
    val cx: Int get() = (left + right) / 2
    val cy: Int get() = (top + bottom) / 2
    val width: Int get() = right - left
    val height: Int get() = bottom - top

    fun overlapX(o: TextBox): Int = minOf(right, o.right) - maxOf(left, o.left)
    fun overlapY(o: TextBox): Int = minOf(bottom, o.bottom) - maxOf(top, o.top)
}

/** OCR 识别出的一行文本及其位置 */
data class OcrLine(
    val text: String,
    val box: TextBox
) {
    val cx: Int get() = box.cx
    val cy: Int get() = box.cy
}

/** 网格中的一个单元格(若干行文本聚合而成) */
data class OcrCell(
    val text: String,
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int
) {
    val cx: Int get() = (left + right) / 2
    val cy: Int get() = (top + bottom) / 2
}

/** 解析出的一门课程(尚未入库,可在 UI 中编辑修正) */
data class ParsedCourse(
    val name: String = "",
    val teacher: String = "",
    val location: String = "",
    val dayOfWeek: Int = 1,        // 1..7
    val startSection: Int = 1,     // 1..N
    val endSection: Int = 1,
    val startWeek: Int = 1,
    val endWeek: Int = 20,
    val weekType: Int = 0,         // 0 每周 / 1 单周 / 2 双周
    /** 规范化周次表达式(见 WeekPattern),非空时优先生效,可表达离散周次 */
    val weekPattern: String = "",
    val confidence: Float = 0f,    // 0..1
    val sourceText: String = "",   // 原始文本,便于用户核对
    var selected: Boolean = true   // 导入前是否勾选
) {
    fun isValid(): Boolean = name.isNotBlank() && dayOfWeek in 1..7 && startSection >= 1
}

data class ParseResult(
    val courses: List<ParsedCourse>,
    val rawText: String,
    val mode: String,          // "grid" | "list" | "llm"
    val warnings: List<String> = emptyList()
)
