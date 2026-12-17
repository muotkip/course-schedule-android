package com.hetao.schedule.ocr

import com.hetao.schedule.util.WeekPattern
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 「课程列表」式网页表格 + 从混合文本里抠周次。
 *
 * 教务系统的课表有两种版式:
 *  1. 网格 —— 行是节次、列是星期(见 [WebTableImportTest]);
 *  2. 列表 —— 每行一门课,列是 课程名称 / 任课教师 / 上课时间 / 上课地点。
 * 只支持网格的话,遇到只提供列表的页面就整趟白跑,所以这里单独兜住第二种。
 */
class WebCourseListTest {

    @Test
    fun courseListTableYieldsOneCoursePerRow() {
        val table = listOf(
            listOf("序号", "课程名称", "任课教师", "上课时间", "上课地点"),
            listOf("1", "医学信息系统", "张兰华", "星期一第1-2节{第1-16周}", "教学北楼B1009"),
            listOf("2", "Java EE", "李四", "星期三第5-6节{第3-16周}", "机房C"),
            listOf("3", "软件工程", "孙增武", "星期三第7-8节;星期五第7-8节{第1-16周}", "教学北楼B-08")
        )
        val r = CourseParser.parseHtmlGrid(listOf(table), 20)
        assertEquals("web", r.mode)
        // 软件工程一周上两次 -> 两条
        assertEquals(4, r.courses.size)

        val mis = r.courses.first { it.name == "医学信息系统" }
        assertEquals(1, mis.dayOfWeek)
        assertEquals(1, mis.startSection)
        assertEquals(2, mis.endSection)
        assertEquals("张兰华", mis.teacher)
        assertEquals("教学北楼B1009", mis.location)
        assertEquals("1-16", mis.weekPattern)

        val soft = r.courses.filter { it.name == "软件工程" }
        assertEquals(setOf(3, 5), soft.map { it.dayOfWeek }.toSet())
        assertTrue(soft.all { it.startSection == 7 && it.endSection == 8 })
        assertEquals("教学北楼B-08", soft.first().location)
    }

    @Test
    fun courseListHandlesSeparateWeekdayColumn() {
        // 分栏版式:星期单独一列,时间列只写"3-4节"
        val table = listOf(
            listOf("课程名", "教师", "星期", "节次", "地点"),
            listOf("微处理器原理及应用", "王五", "星期五", "3-4节", "教学北楼B2003")
        )
        val r = CourseParser.parseHtmlGrid(listOf(table), 20)
        assertEquals(1, r.courses.size)
        val c = r.courses[0]
        assertEquals("微处理器原理及应用", c.name)
        assertEquals(5, c.dayOfWeek)
        assertEquals(3, c.startSection)
        assertEquals(4, c.endSection)
        assertEquals("教学北楼B2003", c.location)
    }

    @Test
    fun courseListSkipsRowsWithoutUsableTime() {
        // 时间读不出来时**不猜**:宁可少一条(交给 AI 复核补),也不要塞一条时间错的课。
        val table = listOf(
            listOf("课程名称", "任课教师", "上课时间", "上课地点"),
            listOf("医学信息安全", "张兰华", "待定", "B3015")
        )
        val r = CourseParser.parseHtmlGrid(listOf(table), 20)
        assertTrue(r.courses.isEmpty())
        assertTrue(r.warnings.any { it.contains("信息不全") })
    }

    @Test
    fun weekPatternIsExtractedFromMixedText() {
        // 时间和周次写在同一格是教务系统最常见的写法,
        // 整串丢给 normalize 会因为有"星期一""第1-2节"而失败。
        assertEquals("1-16", WeekPattern.extractFrom("星期一第1-2节{第1-16周}"))
        assertEquals("1-10|E", WeekPattern.extractFrom("周三 3-4节 1-10周(双)"))
        assertEquals("12,14,16", WeekPattern.extractFrom("星期二第3-4节 12,14,16周"))
        // 只有节次、没有周次时必须返回 null —— 绝不能把节次 "3-4" 当成"第3~4周"
        assertNull(WeekPattern.extractFrom("星期一第3-4节"))
        assertNull(WeekPattern.extractFrom("教学北楼B-08"))
    }
}
