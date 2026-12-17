package com.hetao.schedule.util

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 近似匹配的边界用例 —— 全部取自真实课表截图里出现过的文本,
 * 改这里的阈值前先想清楚:合并太多会把两门课糊成一门,合并太少又会拆卡。
 */
class TextMatchTest {

    @Test
    fun treatsOcrVariantsAsSameCourseName() {
        // OCR 把"数字"读成"数学"
        assertTrue(TextMatch.sameName("医学数字图像处理", "医学数学图像处理"))
        // 大小写差异
        assertTrue(TextMatch.sameName("Java EE", "JaVa EE"))
        assertTrue(TextMatch.sameName("Java EE", "JavaEE"))
    }

    @Test
    fun keepsSimilarButDifferentCoursesApart() {
        // 本课表里同时存在这两门课,只差两个字,绝不能被合并
        assertFalse(TextMatch.sameName("医学信息安全", "医学信息系统"))
        assertFalse(TextMatch.sameName("微处理器原理及应用", "人工智能及医学应用"))
    }

    @Test
    fun matchesTruncatedLocationButNotDifferentRoom() {
        // 分块 OCR 会把括号截断
        assertTrue(TextMatch.sameField("泰山图书馆机房B（可网考）", "泰山图书馆机房B（可网"))
        // 只差一个字母的相邻机房必须保持独立
        assertFalse(TextMatch.sameField("泰山图书馆机房C（可网考）", "泰山图书馆机房D（可网考）"))
        assertFalse(TextMatch.sameField("教学北楼B2003", "教学北楼B3004"))
        // 一方缺失按"可补全"处理
        assertTrue(TextMatch.sameField("教学北楼B-08", ""))
    }
}
