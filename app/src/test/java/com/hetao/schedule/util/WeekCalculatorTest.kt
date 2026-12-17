package com.hetao.schedule.util

import com.hetao.schedule.data.model.Course
import com.hetao.schedule.data.model.Term
import com.hetao.schedule.data.model.WeekType
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate

class WeekCalculatorTest {

    private fun term(start: String, weeks: Int = 20) =
        Term(name = "测试学期", startDate = LocalDate.parse(start), totalWeeks = weeks)

    @Test
    fun guessesSemesterStartOfAutumnTerm() {
        // 2026-09-01 是周二,第一个完整教学周的周一是 09-07
        assertEquals(
            LocalDate.of(2026, 9, 7),
            WeekCalculator.defaultTermStart(LocalDate.of(2026, 9, 18))
        )
        // 2026-09-18 因此落在第 2 周(与教务系统一致)
        assertEquals(2, WeekCalculator.weekOf(term("2026-09-07"), LocalDate.of(2026, 9, 18)))

        // 2025-09-01 本身是周一,直接作为开学日
        assertEquals(
            LocalDate.of(2025, 9, 1),
            WeekCalculator.defaultTermStart(LocalDate.of(2025, 9, 5))
        )
    }

    @Test
    fun guessesSemesterStartOfSpringTerm() {
        // 2027-02-20 是周六,顺延到 02-22
        assertEquals(
            LocalDate.of(2027, 2, 22),
            WeekCalculator.defaultTermStart(LocalDate.of(2027, 3, 1))
        )
    }

    @Test
    fun derivesStartDateFromCurrentWeek() {
        // 「本周是第 2 周」-> 开学日为上周一
        assertEquals(
            LocalDate.of(2026, 9, 7),
            WeekCalculator.startDateFromCurrentWeek(2, LocalDate.of(2026, 9, 18))
        )
        assertEquals(
            LocalDate.of(2026, 9, 14),
            WeekCalculator.startDateFromCurrentWeek(1, LocalDate.of(2026, 9, 18))
        )
    }

    @Test
    fun buildsWeekBadgeForCards() {
        val base = Course(dayOfWeek = 1, startSection = 1, endSection = 2)
        // 整学期每周都上 -> 不显示角标
        assertEquals("", base.copy(weekPattern = "1-20").weekBadge(20))
        // 单/双周
        assertEquals("双周", base.copy(weekPattern = "1-16|E").weekBadge(20))
        assertEquals("单周", base.copy(weekPattern = "1-16|O").weekBadge(20))
        // 离散周次:角标宽度只有 ~30dp,过长的表达式退化成首末周区间
        assertEquals("12~16周", base.copy(weekPattern = "12,14,16").weekBadge(20))
        // 短的离散/区间表达式照常显示
        assertEquals("1~5周", base.copy(weekPattern = "1-5").weekBadge(20))
        // 旧字段(未填 weekPattern)也要能推出角标
        assertEquals(
            "双周",
            base.copy(weekType = WeekType.EVEN, startWeek = 1, endWeek = 10).weekBadge(20)
        )
        assertEquals(
            "",
            base.copy(weekType = WeekType.ALL, startWeek = 1, endWeek = 20).weekBadge(20)
        )
    }
}
