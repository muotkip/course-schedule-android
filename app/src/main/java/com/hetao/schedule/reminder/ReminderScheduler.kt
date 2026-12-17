package com.hetao.schedule.reminder

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import com.hetao.schedule.ScheduleApp
import com.hetao.schedule.data.model.Course
import com.hetao.schedule.data.model.TimeSlot
import com.hetao.schedule.data.repository.SettingsRepository
import com.hetao.schedule.util.WeekCalculator
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId

/**
 * 上课提醒调度器。
 * 只为未来若干天内的课程注册精确闹钟,避免闹钟数量膨胀;
 * 每次调度前先取消已注册的课程提醒。
 */
object ReminderScheduler {

    private const val DAYS_AHEAD = 8
    private const val REQ_BASE = 10000

    suspend fun reschedule(context: Context) = withContext(Dispatchers.IO) {
        if (!NotificationHelper.hasPermission(context)) return@withContext
        val app = context.applicationContext as ScheduleApp
        val term = app.repository.getCurrentTerm() ?: return@withContext
        val courses = app.repository.getCourses(term.id)
        if (courses.isEmpty()) return@withContext
        val times = app.settings.sectionTimes.first()
            .ifEmpty { SettingsRepository.DEFAULT_SECTION_TIMES }
        val beforeMin = app.settings.remindBeforeMin.first()

        val alarm = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager

        // 先取消所有旧的课程提醒
        cancelAll(context, courses)

        val now = System.currentTimeMillis()
        val today = LocalDate.now()
        for (offset in 0 until DAYS_AHEAD) {
            val date = today.plusDays(offset.toLong())
            val week = WeekCalculator.weekOf(term, date)
            if (week < 1 || week > term.totalWeeks) continue
            val dow = date.dayOfWeek.value
            val todayCourses = courses.filter {
                it.dayOfWeek == dow && it.occursOnWeek(week) && it.remindEnabled
            }
            for (course in todayCourses) {
                val slot = times.getOrNull(course.startSection - 1) ?: continue
                val start = LocalDateTime.of(date, parseTime(slot.start))
                val triggerAt = start.minusMinutes(beforeMin.toLong())
                    .atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
                if (triggerAt <= now) continue
                scheduleOne(context, alarm, course, triggerAt, date, slot)
            }
        }
    }

    private fun scheduleOne(
        context: Context,
        alarm: AlarmManager,
        course: Course,
        triggerAt: Long,
        date: LocalDate,
        slot: TimeSlot
    ) {
        val req = requestCode(course.id, date)
        val intent = Intent(context, ReminderReceiver::class.java).apply {
            putExtra(ReminderReceiver.EXTRA_COURSE_ID, course.id)
            putExtra(ReminderReceiver.EXTRA_TITLE, course.name)
            putExtra(
                ReminderReceiver.EXTRA_TEXT,
                "${slot.start} 上课" +
                    (if (course.location.isNotBlank()) " · ${course.location}" else "") +
                    (if (course.teacher.isNotBlank()) " · ${course.teacher}" else "")
            )
            putExtra(ReminderReceiver.EXTRA_REQ_CODE, req)
        }
        val pi = PendingIntent.getBroadcast(
            context,
            req,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        runCatching {
            val exact = Build.VERSION.SDK_INT < Build.VERSION_CODES.S || alarm.canScheduleExactAlarms()
            if (exact) {
                // 提醒必须准点,这里值得把 CPU 叫醒
                alarm.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pi)
            } else {
                // 以前这里是直接 return —— Android 14 起 SCHEDULE_EXACT_ALARM 默认不授予,
                // 结果就是"提醒一个都没注册,而且没有任何提示"。
                // 退化成不精确闹钟(可能晚几分钟)也远好过彻底不提醒。
                alarm.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pi)
            }
        }
    }

    fun cancelAll(context: Context, courses: List<Course>) {
        val alarm = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val today = LocalDate.now()
        for (c in courses) {
            for (offset in -1..DAYS_AHEAD) {
                val date = today.plusDays(offset.toLong())
                val req = requestCode(c.id, date)
                val intent = Intent(context, ReminderReceiver::class.java)
                val pi = PendingIntent.getBroadcast(
                    context,
                    req,
                    intent,
                    PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE
                )
                if (pi != null) {
                    alarm.cancel(pi)
                    pi.cancel()
                }
            }
        }
    }

    private fun requestCode(courseId: Long, date: LocalDate): Int =
        ((courseId % 100000) * 1000 + date.toEpochDay() % 1000).toInt() + REQ_BASE

    private fun parseTime(s: String): LocalTime {
        val p = s.split(":")
        val h = p.getOrNull(0)?.toIntOrNull() ?: 8
        val m = p.getOrNull(1)?.toIntOrNull() ?: 0
        return LocalTime.of(h.coerceIn(0, 23), m.coerceIn(0, 59))
    }
}
