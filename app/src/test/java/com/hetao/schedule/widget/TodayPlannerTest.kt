package com.hetao.schedule.widget

import com.hetao.schedule.data.model.Course
import com.hetao.schedule.data.model.Term
import com.hetao.schedule.data.model.TimeSlot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime

/**
 * 桌面小组件的"今天还剩哪些课 / 什么时候该醒一次"。
 *
 * 这两件事一旦算错,表现就是"上完的课还挂在那儿""半夜被叫醒""跨天了还显示昨天的课"。
 * 而且肉眼很难在手机上复现特定时刻 —— 所以这部分必须靠单测钉死。
 */
class TodayPlannerTest {

    /** 与设置里的默认作息一致:9 节,08:15 开始 */
    private val times = listOf(
        TimeSlot(1, "08:15", "09:00"),
        TimeSlot(2, "09:05", "09:50"),
        TimeSlot(3, "10:10", "10:55"),
        TimeSlot(4, "11:00", "11:45"),
        TimeSlot(5, "14:00", "14:45"),
        TimeSlot(6, "14:50", "15:35"),
        TimeSlot(7, "15:45", "16:30"),
        TimeSlot(8, "16:35", "17:20"),
        TimeSlot(9, "19:00", "19:45")
    )

    /** 2026-09-07 是周一;2026-09-19 是周六,落在第 2 周 */
    private val term = Term(
        id = 1,
        name = "2026 秋",
        startDate = LocalDate.parse("2026-09-07"),
        totalWeeks = 20,
        isCurrent = true
    )

    private fun course(
        name: String,
        day: Int,
        from: Int,
        to: Int = from,
        pattern: String = "",
        startWeek: Int = 1,
        endWeek: Int = 20,
        weekType: Int = 0
    ) = Course(
        name = name,
        location = "教学北楼B2003",
        dayOfWeek = day,
        startSection = from,
        endSection = to,
        startWeek = startWeek,
        endWeek = endWeek,
        weekType = weekType,
        weekPattern = pattern
    )

    private fun at(s: String) = LocalDateTime.parse(s)

    @Test
    fun finishedCoursesVanishAndNextWakeIsTheNextCourse() {
        // 周六 10:00。上午 1-2 节(08:15~09:50)已经上完,下午 5-6 节(14:00~15:35)还没上。
        val plan = TodayPlanner.plan(
            listOf(
                course("高等数学", day = 6, from = 1, to = 2),
                course("数据结构", day = 6, from = 5, to = 6)
            ),
            times, term, at("2026-09-19T10:00")
        )

        assertEquals("上完的课必须消失", 1, plan.courses.size)
        assertEquals("数据结构", plan.courses[0].name)
        assertEquals("14:00-15:35", plan.courses[0].timeRange)
        assertEquals(2, plan.totalToday)
        assertEquals(1, plan.finishedCount)
        assertFalse(plan.courses[0].ongoing)
        // 下一次该醒的时刻 = 下午那节的开始(要把它标成"进行中")
        assertEquals(at("2026-09-19T14:00"), plan.nextChangeAt)
    }

    @Test
    fun ongoingCourseStaysAndNextWakeIsItsEnd() {
        // 周六 14:20,正在上 5-6 节
        val plan = TodayPlanner.plan(
            listOf(course("数据结构", day = 6, from = 5, to = 6)),
            times, term, at("2026-09-19T14:20")
        )

        assertEquals(1, plan.courses.size)
        assertTrue("正在上的课必须留着", plan.courses[0].ongoing)
        assertEquals("14:00-15:35", plan.courses[0].timeRange)
        // 下一次该醒的时刻 = 这节课下课
        assertEquals(at("2026-09-19T15:35"), plan.nextChangeAt)
    }

    @Test
    fun theEndMomentItselfCountsAsFinished() {
        // 闹钟正好卡在下课那一刻触发。此时这一节必须算"已上完"消失掉,
        // 否则它会一直挂到第二天零点 —— 这正是老实现最容易出的那种 bug。
        val plan = TodayPlanner.plan(
            listOf(course("数据结构", day = 6, from = 5, to = 6)),
            times, term, at("2026-09-19T15:35")
        )

        assertTrue("下课瞬间就应该消失", plan.courses.isEmpty())
        assertEquals(1, plan.finishedCount)
        // 今天已经没有课了 -> 下一次醒 = 明天零点(换天)
        assertEquals(at("2026-09-20T00:00"), plan.nextChangeAt)
    }

    @Test
    fun emptyDayOnlyWakesAtMidnight() {
        // 周日,一门课都没有
        val plan = TodayPlanner.plan(
            listOf(course("高等数学", day = 6, from = 1, to = 2)),
            times, term, at("2026-09-20T09:00")
        )

        assertTrue(plan.isEmpty)
        assertEquals(0, plan.totalToday)
        assertEquals("没课的一天只该醒 1 次(跨零点)", at("2026-09-21T00:00"), plan.nextChangeAt)
    }

    @Test
    fun singleWeekAndEvenWeekCoursesAreFiltered() {
        // 第 2 周(周六 09-19):单周课不该出现,双周课该出现
        val odd = course("单周实验", day = 6, from = 5, to = 6, pattern = "1-16|O")
        val even = course("双周实验", day = 6, from = 5, to = 6, pattern = "1-16|E")

        val plan = TodayPlanner.plan(listOf(odd, even), times, term, at("2026-09-19T08:00"))

        assertEquals(1, plan.courses.size)
        assertEquals("双周实验", plan.courses[0].name)
    }

    @Test
    fun otherWeekdaysAreNotShown() {
        val plan = TodayPlanner.plan(
            listOf(course("周五的课", day = 5, from = 1, to = 2)),
            times, term, at("2026-09-19T08:00")
        )
        assertTrue(plan.isEmpty)
        assertEquals(0, plan.totalToday)
    }

    @Test
    fun finishedTermNeedsNoWakeUpAtAll() {
        // 学期结束(20 周之后)
        val plan = TodayPlanner.plan(
            listOf(course("高等数学", day = 6, from = 1, to = 2)),
            times, term, at("2027-03-01T09:00")
        )
        assertTrue(plan.isEmpty)
        assertNull("学期都结束了,不该再排任何唤醒", plan.nextChangeAt)
    }

    @Test
    fun noTermMeansNoAlarm() {
        val plan = TodayPlanner.plan(emptyList(), times, null, at("2026-09-19T09:00"))
        assertTrue(plan.isEmpty)
        assertNull(plan.nextChangeAt)
    }

    @Test
    fun beforeTermStartStillWakesOnceADay() {
        // 还没开学:什么都不显示,但每天过零点看一眼,开学那天才会自动出课
        val plan = TodayPlanner.plan(
            listOf(course("高等数学", day = 6, from = 1, to = 2)),
            times, term, at("2026-09-01T09:00")
        )
        assertTrue(plan.isEmpty)
        assertNotNull(plan.nextChangeAt)
        assertEquals(at("2026-09-02T00:00"), plan.nextChangeAt)
    }

    @Test
    fun brokenEndTimeDoesNotMakeACourseVanish() {
        // 脏数据:某一节的结束时间早于开始时间。这节课绝不能被判成"已上完"而凭空消失。
        val broken = listOf(
            TimeSlot(1, "09:00", "08:00"),
            TimeSlot(2, "09:05", "08:05")
        )
        val plan = TodayPlanner.plan(
            listOf(course("脏数据课", day = 6, from = 1, to = 2)),
            broken, term, at("2026-09-19T08:30")
        )

        assertEquals(1, plan.courses.size)
        // 兜底后的结束时间必须**同时**反映到显示上,否则会出现
        // "卡片写着 08:05 下课、却还好端端挂着"这种自相矛盾的画面。
        assertEquals("09:00", plan.courses[0].startTime)
        assertEquals("09:45", plan.courses[0].endTime)
        assertTrue(plan.courses[0].endTime > plan.courses[0].startTime)
    }

    @Test
    fun sectionBeyondTimetableFallsBackInsteadOfDroppingTheCourse() {
        // 课表配了 9 节,但课程被存成"第 10 节" —— 不能因为一行配置缺失就整天不显示
        val plan = TodayPlanner.plan(
            listOf(course("越界课", day = 6, from = 10, to = 11)),
            times, term, at("2026-09-19T08:00")
        )
        assertEquals(1, plan.courses.size)
        assertEquals("08:15", plan.courses[0].startTime)
    }

    @Test
    fun headerShowsMonthDayAndWeekday() {
        assertEquals("9.19 周六", TodayPlanner.headerDate(LocalDate.parse("2026-09-19")))
        assertEquals("3.1 周日", TodayPlanner.headerDate(LocalDate.parse("2026-03-01")))
    }

    @Test
    fun clockParsingToleratesMessyInput() {
        assertEquals("08:15", TodayPlanner.format(TodayPlanner.parseClock("08:15")!!))
        assertEquals("08:05", TodayPlanner.format(TodayPlanner.parseClock("8:5")!!))
        assertNull(TodayPlanner.parseClock(""))
        assertNull(TodayPlanner.parseClock("不是时间"))
        assertNull(TodayPlanner.parseClock("25:00"))
    }
}
