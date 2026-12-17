package com.hetao.schedule.ocr

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 「从教务系统网页导入」的解析测试。
 *
 * 这条路的意义在于**绕开 OCR**:网页课表的行列结构是页面自己给出的
 * (表头就是星期一~星期日、首列就是节次),不需要像截图那样靠像素猜坐标。
 * 因此这里断言的都是"结构必须被忠实还原"这类性质 —— 一旦回归,
 * 用户看到的就是课程跑到别的星期上,而不是报错,所以必须有测试兜着。
 */
class WebTableImportTest {

    @Test
    fun `webTableKeepsStructureOfRealTimetable`() {
        val ai = "<<人工智能及医学应用>>;1\n计算机实验室E1307\n彭磊\n第1-11周"
        val sec = "<<医学信息安全>>;2\nB3015\n张兰华\n第1-16周"
        val java = "<<Java EE>>;3\n机房D\n李四\n第1-16周"
        val soft = "<<软件工程>>;2\n教学北楼B-08\n孙增武\n第1-16周"

        // JS 已按 rowspan/colspan 展开成完整矩阵:大节课表里跨节的课会在每个节次行重复,
        // 与真实网页的行为一致。
        val table = listOf(
            listOf("", "星期一", "星期二", "星期三", "星期四", "星期五"),
            listOf("第1节", ai, sec, "", "", ""),
            listOf("第2节", ai, sec, "", "", ""),
            listOf("第3节", "", "", "", java, ""),
            listOf("第4节", "", "", "", java, ""),
            listOf("第5节", "", "", "$soft\n$java", "", ""),
            listOf("第6节", "", "", "$soft\n$java", "", "")
        )

        val result = CourseParser.parseHtmlGrid(listOf(table), 20)
        assertEquals("web", result.mode)
        assertEquals(5, result.courses.size)

        val aiCourse = result.courses.first { it.name.contains("人工智能") }
        assertEquals(1, aiCourse.dayOfWeek)
        assertEquals(1, aiCourse.startSection)
        assertEquals(2, aiCourse.endSection)
        assertEquals("彭磊", aiCourse.teacher)
        assertEquals("计算机实验室E1307", aiCourse.location)
        assertEquals("1-11", aiCourse.weekPattern)

        val secCourse = result.courses.first { it.name.contains("医学信息安全") }
        assertEquals(2, secCourse.dayOfWeek)
        assertEquals(1, secCourse.startSection)
        assertEquals(2, secCourse.endSection)
        assertEquals("张兰华", secCourse.teacher)

        val thursday = result.courses.first { it.name == "Java EE" && it.dayOfWeek == 4 }
        assertEquals(3, thursday.startSection)
        assertEquals(4, thursday.endSection)

        // 周三 5-6 那一格排了两门课(讲课 + 实验):必须拆成两条,不能并成一条
        val wednesday = result.courses.filter { it.dayOfWeek == 3 }
        assertEquals(2, wednesday.size)
        assertEquals(setOf("软件工程", "Java EE"), wednesday.map { it.name }.toSet())
        assertTrue(wednesday.all { it.startSection == 5 && it.endSection == 6 })
    }

    @Test
    fun `webTableHandlesCompactSectionLabelsAndDateRow`() {
        // 强智科技把连排两小节写成 "0102";课表上方常有一行日期("09/01"),
        // 日期被误当节次的话,那一整行的课会被挂到第 9 节上。
        val table = listOf(
            listOf("", "星期一", "星期二"),
            listOf("09/01", "9/1", "9/2"),
            listOf("0102", "<<医学信息系统>>;2\n教学北楼B1009\n张兰华\n第1-16周", ""),
            listOf("0304", "", "")
        )
        val result = CourseParser.parseHtmlGrid(listOf(table), 20)
        assertEquals(1, result.courses.size)
        val c = result.courses[0]
        assertEquals("医学信息系统", c.name)
        assertEquals(1, c.dayOfWeek)
        assertEquals(1, c.startSection)
        assertEquals(2, c.endSection)
    }

    @Test
    fun `webTableIgnoresTablesThatAreNotATimetable`() {
        // 页面里往往还有别的表格(课程清单、成绩单…),不能被当成课表导出课程
        val table = listOf(
            listOf("课程号", "课程名", "学分", "教师"),
            listOf("sd001", "数据库原理", "3", "冯敏"),
            listOf("sd002", "软件工程", "2", "孙增武")
        )
        val result = CourseParser.parseHtmlGrid(listOf(table), 20)
        assertTrue(result.courses.isEmpty())
        assertTrue(result.warnings.isNotEmpty())
    }

    @Test
    fun `webTableWithoutAnyTableReportsReadableReason`() {
        val result = CourseParser.parseHtmlGrid(emptyList(), 20)
        assertTrue(result.courses.isEmpty())
        assertTrue(result.warnings.any { it.contains("课表") })
    }
}
