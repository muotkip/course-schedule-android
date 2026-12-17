package com.hetao.schedule.ui.theme

import androidx.compose.ui.graphics.Color

/**
 * 课程卡片配色。
 *
 * 取自参考课表 App 的实测:卡片是「上浅下略深」的纵向渐变,文字为白色。
 * 色相保持中饱和粉彩 —— 太淡会显得寡淡,太浓又会盖过文字。
 *
 * 关于可读性:白字 + 粉彩底天然对比度不高,早先靠给每个文字加一层深色投影来补偿。
 * 但 Compose 的文字投影会走软件离屏渲染,一屏上百个标题在左右滑动时每帧都要重画,
 * 是掉帧的头号来源。现在改为**把渐变整体压深一档**(约 8%~15%)来拿到同样的清晰度,
 * 文字保持纯白、零投影 —— 观感基本不变,滑动却轻得多。
 */
data class CourseColor(
    /** 渐变起始色(卡片顶部) */
    val top: Color,
    /** 渐变结束色(卡片底部) */
    val bottom: Color,
    /** 卡片上的文字色 */
    val onBg: Color
)

/** 卡片文字统一用白色(与参考图一致) */
private val CardInk = Color(0xFFFFFFFF)

val COURSE_PALETTE: List<CourseColor> = listOf(
    CourseColor(Color(0xFFDD947C), Color(0xFFBF745E), CardInk), // 珊瑚
    CourseColor(Color(0xFFDC95A7), Color(0xFFC0758B), CardInk), // 粉
    CourseColor(Color(0xFF87A5E3), Color(0xFF6885CB), CardInk), // 蓝
    CourseColor(Color(0xFFDDB27D), Color(0xFFC0925A), CardInk), // 琥珀
    CourseColor(Color(0xFFB6A7E4), Color(0xFF9482CD), CardInk), // 紫
    CourseColor(Color(0xFF86C4CE), Color(0xFF63A6B2), CardInk), // 青
    CourseColor(Color(0xFF9BC9A8), Color(0xFF76AC86), CardInk), // 绿
    CourseColor(Color(0xFFA2A8E3), Color(0xFF7F86CB), CardInk), // 靛
    CourseColor(Color(0xFFBECC92), Color(0xFF9DAF6F), CardInk), // 橄榄
    CourseColor(Color(0xFFDD948D), Color(0xFFC37169), CardInk), // 砖红
    CourseColor(Color(0xFF8FC5B5), Color(0xFF69A794), CardInk), // 墨绿
    CourseColor(Color(0xFFD5BA99), Color(0xFFB89A76), CardInk)  // 棕
)

fun colorFor(index: Int): CourseColor =
    COURSE_PALETTE[((index % COURSE_PALETTE.size) + COURSE_PALETTE.size) % COURSE_PALETTE.size]
