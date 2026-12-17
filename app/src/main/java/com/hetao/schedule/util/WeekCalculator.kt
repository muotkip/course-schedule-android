package com.hetao.schedule.util

import com.hetao.schedule.data.model.Term
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.temporal.ChronoUnit

object WeekCalculator {

    /** 把任意日期对齐到所在周的周一 */
    fun mondayOf(date: LocalDate): LocalDate =
        date.with(DayOfWeek.MONDAY)

    /**
     * 计算 date 处于学期的第几周。
     * 返回值:<1 表示尚未开学;>totalWeeks 表示学期已结束(仍返回实际周序号)
     */
    fun weekOf(term: Term, date: LocalDate = LocalDate.now()): Int {
        val start = mondayOf(term.startDate)
        val days = ChronoUnit.DAYS.between(start, date).toInt()
        if (days < 0) return 0
        return days / 7 + 1
    }

    /** 当前周,超出学期总周数时钳制在 [1, totalWeeks] */
    fun currentWeekClamped(term: Term, date: LocalDate = LocalDate.now()): Int {
        val w = weekOf(term, date)
        if (w < 1) return 1
        return w.coerceAtMost(term.totalWeeks)
    }

    /** 第 week 周、星期 dayOfWeek(1-7) 对应的日期 */
    fun dateOfWeek(term: Term, week: Int, dayOfWeek: Int): LocalDate {
        val start = mondayOf(term.startDate)
        return start.plusWeeks((week - 1).toLong()).plusDays((dayOfWeek - 1).toLong())
    }

    /**
     * 推测学期「第一周的周一」。
     *
     * 不能简单取「本周周一」——那样无论哪天首次打开 App,当前周都会被当成第 1 周。
     * 这里按国内高校的通行作息取锚点:
     *  - 秋季学期(8 月~次年 1 月)锚定 9 月 1 日;
     *  - 春季学期(2 月~7 月)锚定 2 月 20 日。
     * 再取该锚点当周或之后**第一个完整教学周的周一**作为开学日,
     * 这样 2026-09-18 会落在第 2 周(第 1 周为 2026-09-07),与教务系统一致。
     */
    fun defaultTermStart(now: LocalDate = LocalDate.now()): LocalDate {
        val anchor = if (now.monthValue >= 8 || now.monthValue <= 1) {
            LocalDate.of(if (now.monthValue <= 1) now.year - 1 else now.year, 9, 1)
        } else {
            LocalDate.of(now.year, 2, 20)
        }
        val monday = mondayOf(anchor)
        return if (monday < anchor) monday.plusWeeks(1) else monday
    }

    /**
     * 已知「本周是第 N 周」时反推开学日 —— 供用户按教务系统的周次快速校准。
     */
    fun startDateFromCurrentWeek(weekNo: Int, now: LocalDate = LocalDate.now()): LocalDate =
        mondayOf(now).minusWeeks((weekNo - 1).coerceAtLeast(0).toLong())
}
