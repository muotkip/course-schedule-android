package com.hetao.schedule.widget

import com.hetao.schedule.data.model.Course
import com.hetao.schedule.data.model.Term
import com.hetao.schedule.data.model.TimeSlot
import com.hetao.schedule.util.WeekCalculator
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime

/** 小组件里的一条课程 */
data class WidgetCourse(
    val id: Long,
    val name: String,
    val location: String,
    val teacher: String,
    /** "08:15" */
    val startTime: String,
    /** "09:50" */
    val endTime: String,
    val startSection: Int,
    val endSection: Int,
    val colorIndex: Int,
    /** 此刻正在上 */
    val ongoing: Boolean
) {
    val timeRange: String get() = "$startTime-$endTime"
}

/**
 * 「今天」的一次快照。
 *
 * [nextChangeAt] 是这套设计的省电核心:只有当"画出来的东西会变"的时刻才需要唤醒 ——
 * 也就是下一门课的**开始**或**结束**,以及跨零点的换天。除此之外一概不排唤醒。
 */
data class TodayPlan(
    val date: LocalDate,
    val weekOfTerm: Int,
    /** 今天原本有几门课(含已经上完的) */
    val totalToday: Int,
    /** 还没上完的课(正在上的 + 还没到点的),按节次升序 */
    val courses: List<WidgetCourse>,
    /**
     * 下一次内容会变化的时刻。
     * null 表示"再也不会变"(无学期 / 学期已结束)→ 连闹钟都不用排。
     */
    val nextChangeAt: LocalDateTime?
) {
    val isEmpty: Boolean get() = courses.isEmpty()

    /** 今天上完的课有几门 */
    val finishedCount: Int get() = (totalToday - courses.size).coerceAtLeast(0)
}

/**
 * 今日课程的纯计算逻辑。
 *
 * 刻意做成不碰 Android 的对象:小组件最容易出的问题恰恰是"时间算错"——
 * 哪天算错一节、哪节课该消失了还留着。这部分必须能在电脑上跑单测,
 * 而不是靠装上手机肉眼盯。
 */
object TodayPlanner {

    val WEEKDAY_CN = arrayOf("周一", "周二", "周三", "周四", "周五", "周六", "周日")

    fun plan(
        courses: List<Course>,
        times: List<TimeSlot>,
        term: Term?,
        now: LocalDateTime = LocalDateTime.now()
    ): TodayPlan {
        val date = now.toLocalDate()
        if (term == null) return TodayPlan(date, 0, 0, emptyList(), null)

        val week = WeekCalculator.weekOf(term, date)
        if (week > term.totalWeeks) {
            // 学期已经结束:课表不会再变了,不必再排任何唤醒。
            return TodayPlan(date, week, 0, emptyList(), null)
        }
        if (week < 1) {
            // 还没开学:每天过零点看一眼就够了(开学那天会自动开始出课)。
            return TodayPlan(date, week, 0, emptyList(), midnightAfter(date))
        }

        val dow = date.dayOfWeek.value
        val todays = courses
            .filter { it.dayOfWeek == dow && it.occursOnWeek(week) }
            .sortedWith(compareBy({ it.startSection }, { it.endSection }))

        val placed = todays.mapNotNull { c -> place(c, date, times, now) }

        // 「上完的课自动消失」:只保留 end 还没到的(含正在上的那门)。
        // 注意是 end.isAfter(now) 而不是 >=:闹钟正好卡在 09:50:00 触发时,
        // 这一节必须算"已经上完"消失掉,否则它会一直挂到第二天零点。
        val remaining = placed.filter { it.end.isAfter(now) }

        val boundaries = remaining
            .flatMap { listOf(it.start, it.end) }
            .filter { it.isAfter(now) }

        val next = boundaries.minOrNull() ?: midnightAfter(date)

        return TodayPlan(
            date = date,
            weekOfTerm = week,
            totalToday = placed.size,
            courses = remaining.map { it.item },
            nextChangeAt = next
        )
    }

    /** 日期 + 星期几的中文短名,如 "9.19 周六" */
    fun headerDate(date: LocalDate): String {
        val w = WEEKDAY_CN.getOrNull(date.dayOfWeek.value - 1).orEmpty()
        return "${date.monthValue}.${date.dayOfMonth} $w"
    }

    fun format(t: LocalTime): String = "%02d:%02d".format(t.hour, t.minute)

    fun parseClock(raw: String?): LocalTime? {
        if (raw.isNullOrBlank()) return null
        val p = raw.trim().split(":")
        val h = p.getOrNull(0)?.trim()?.toIntOrNull() ?: return null
        val m = p.getOrNull(1)?.trim()?.toIntOrNull() ?: 0
        if (h !in 0..23 || m !in 0..59) return null
        return LocalTime.of(h, m)
    }

    private fun midnightAfter(date: LocalDate): LocalDateTime =
        LocalDateTime.of(date.plusDays(1), LocalTime.MIDNIGHT)

    private class Placed(
        val item: WidgetCourse,
        val start: LocalDateTime,
        val end: LocalDateTime
    )

    private fun place(
        c: Course,
        date: LocalDate,
        times: List<TimeSlot>,
        now: LocalDateTime
    ): Placed? {
        // 节次号超出时间表时退回用首/末节的时间,不要因为一行配置缺失就整天不显示。
        val start = times.getOrNull(c.startSection - 1)?.start?.let(::parseClock)
            ?: times.firstOrNull()?.start?.let(::parseClock)
            ?: return null
        var end = times.getOrNull(c.endSection - 1)?.end?.let(::parseClock)
            ?: times.getOrNull(c.startSection - 1)?.end?.let(::parseClock)
            ?: start

        val s = LocalDateTime.of(date, start)
        var e = LocalDateTime.of(date, end)
        // 脏数据(结束时间早于开始时间)兜底,否则这节课会被判成"已上完"而凭空消失。
        // 注意要同时改掉 end —— 只改边界不改显示,会出现"卡片上写着 08:05 下课但还稳稳挂着"。
        if (!e.isAfter(s)) {
            e = s.plusMinutes(45)
            end = e.toLocalTime()
        }

        val nowTime = now.toLocalTime()
        return Placed(
            item = WidgetCourse(
                id = c.id,
                name = c.name.ifBlank { "未命名课程" },
                location = c.location,
                teacher = c.teacher,
                startTime = format(start),
                endTime = format(end),
                startSection = c.startSection,
                endSection = c.endSection,
                colorIndex = c.colorIndex,
                ongoing = !nowTime.isBefore(start) && nowTime.isBefore(end)
            ),
            start = s,
            end = e
        )
    }
}
