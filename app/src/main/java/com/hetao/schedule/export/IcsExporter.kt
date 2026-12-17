package com.hetao.schedule.export

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.FileProvider
import com.hetao.schedule.data.model.Course
import com.hetao.schedule.data.model.Term
import com.hetao.schedule.data.model.TimeSlot
import com.hetao.schedule.data.model.WeekType
import com.hetao.schedule.util.WeekCalculator
import java.io.File
import java.time.LocalDate
import java.time.LocalTime

/** 导出 .ics 日历文件,可导入系统日历或其他日历应用 */
object IcsExporter {

    fun build(term: Term, courses: List<Course>, sectionTimes: List<TimeSlot>): String {
        val sb = StringBuilder()
        sb.append("BEGIN:VCALENDAR\r\n")
        sb.append("VERSION:2.0\r\n")
        sb.append("PRODID:-//CourseTable//Android//CN\r\n")
        sb.append("CALSCALE:GREGORIAN\r\n")
        sb.append("METHOD:PUBLISH\r\n")
        sb.append("X-WR-CALNAME:").append(escape(term.name)).append("\r\n")

        val stamp = stampNow()
        for (course in courses) {
            val startSlot = sectionTimes.getOrNull(course.startSection - 1)
            val endSlot = sectionTimes.getOrNull(course.endSection - 1)
            val startTime = startSlot?.start?.let { parseTime(it) } ?: LocalTime.of(8, 0)
            val endTime = endSlot?.end?.let { parseTime(it) } ?: startTime.plusMinutes(45)

            // 展开实际上课周次,支持"1-5,7-11"、"12,14,16"这类离散周次
            val weeks = courseWeeks(course, term.totalWeeks)
            if (weeks.isEmpty()) continue

            val firstWeek = weeks.first()
            val date = WeekCalculator.dateOfWeek(term, firstWeek, course.dayOfWeek)
            val dtStart = dateTimeStamp(date, startTime)
            val dtEnd = dateTimeStamp(date, endTime)

            sb.append("BEGIN:VEVENT\r\n")
            sb.append("UID:course-").append(course.id).append("-").append(firstWeek)
                .append("@coursetable\r\n")
            sb.append("DTSTAMP:").append(stamp).append("\r\n")
            sb.append("DTSTART:").append(dtStart).append("\r\n")
            sb.append("DTEND:").append(dtEnd).append("\r\n")

            val step = if (weeks.size >= 2) weeks[1] - weeks[0] else 0
            val uniform = weeks.size >= 2 && weeks.zipWithNext().all { it.second - it.first == step }
            if (uniform) {
                // 周次为等差序列(每周/单周/双周) -> 一条 RRULE 即可表达
                sb.append("RRULE:FREQ=WEEKLY;INTERVAL=").append(step)
                    .append(";COUNT=").append(weeks.size).append("\r\n")
            } else if (weeks.size >= 2) {
                // 离散周次 -> 首周 + RDATE 逐条列出
                sb.append("RRULE:FREQ=WEEKLY;COUNT=1\r\n")
                for (w in weeks.drop(1)) {
                    val d = WeekCalculator.dateOfWeek(term, w, course.dayOfWeek)
                    sb.append("RDATE:").append(dateTimeStamp(d, startTime)).append("\r\n")
                }
            }
            sb.append("SUMMARY:").append(escape(course.name)).append("\r\n")
            val location = listOf(course.location, course.teacher).filter { it.isNotBlank() }
                .joinToString(" ")
            if (location.isNotBlank()) {
                sb.append("LOCATION:").append(escape(location)).append("\r\n")
            }
            val desc = buildList {
                add(course.weekText())
                if (course.teacher.isNotBlank()) add("教师:${course.teacher}")
                if (course.credit > 0f) add("学分:${course.credit}")
                if (course.note.isNotBlank()) add(course.note)
            }.joinToString("\n")
            if (desc.isNotBlank()) {
                sb.append("DESCRIPTION:").append(escape(desc)).append("\r\n")
            }
            sb.append("BEGIN:VALARM\r\n")
            sb.append("TRIGGER:-PT20M\r\n")
            sb.append("ACTION:DISPLAY\r\n")
            sb.append("DESCRIPTION:").append(escape(course.name)).append("\r\n")
            sb.append("END:VALARM\r\n")
            sb.append("END:VEVENT\r\n")
        }
        sb.append("END:VCALENDAR\r\n")
        return sb.toString()
    }

    fun saveToCache(context: Context, ics: String, fileName: String): Uri? {
        return try {
            val dir = File(context.cacheDir, "export").apply { mkdirs() }
            val file = File(dir, fileName)
            file.writeText(ics, Charsets.UTF_8)
            FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        } catch (e: Exception) {
            null
        }
    }

    fun shareIntent(context: Context, uri: Uri): Intent {
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "text/calendar"
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        return Intent.createChooser(intent, "导出课表到日历")
    }

    /** 展开该课程在学期内的所有上课周次 */
    private fun courseWeeks(course: Course, totalWeeks: Int): List<Int> =
        (1..maxOf(totalWeeks, 40)).filter { course.occursOnWeek(it) }

    private fun parseTime(s: String): LocalTime {
        val p = s.split(":")
        return LocalTime.of(
            (p.getOrNull(0)?.toIntOrNull() ?: 8).coerceIn(0, 23),
            (p.getOrNull(1)?.toIntOrNull() ?: 0).coerceIn(0, 59)
        )
    }

    private fun pad(n: Int): String = n.toString().padStart(2, '0')

    private fun dateTimeStamp(date: LocalDate, time: LocalTime): String =
        "${date.year}${pad(date.monthValue)}${pad(date.dayOfMonth)}T" +
            "${pad(time.hour)}${pad(time.minute)}00"

    private fun stampNow(): String {
        val now = java.time.LocalDateTime.now()
        return "${now.year}${pad(now.monthValue)}${pad(now.dayOfMonth)}T" +
            "${pad(now.hour)}${pad(now.minute)}${pad(now.second)}"
    }

    private fun escape(s: String): String =
        s.replace("\\", "\\\\")
            .replace(";", "\\;")
            .replace(",", "\\,")
            .replace("\n", "\\n")
}
