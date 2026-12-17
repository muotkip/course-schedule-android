package com.hetao.schedule.data.model

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import com.hetao.schedule.util.WeekPattern
import java.time.LocalDate

/** 周次类型 */
object WeekType {
    const val ALL = 0   // 每周
    const val ODD = 1   // 单周
    const val EVEN = 2  // 双周
}

/** 学期:一个学期对应一张课表 */
@Entity(tableName = "terms")
data class Term(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    /** 开学第一周的周一 */
    val startDate: LocalDate,
    val totalWeeks: Int = 20,
    val isCurrent: Boolean = false,
    val createdAt: Long = System.currentTimeMillis()
)

/**
 * 课程
 * 时间定位:dayOfWeek(1-7) + startSection..endSection
 * 周次范围:startWeek..endWeek,weekType 控制单双周
 */
@Entity(
    tableName = "courses",
    indices = [Index("termId")]
)
data class Course(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val termId: Long = 0,
    val name: String = "",
    val teacher: String = "",
    val location: String = "",
    val dayOfWeek: Int = 1,
    val startSection: Int = 1,
    val endSection: Int = 1,
    val startWeek: Int = 1,
    val endWeek: Int = 20,
    val weekType: Int = WeekType.ALL,
    /**
     * 规范化周次表达式(见 WeekPattern)。
     * 非空时优先于 startWeek/endWeek/weekType,可表达"仅 12、14、16 周"这类离散周次。
     */
    val weekPattern: String = "",
    val colorIndex: Int = 0,
    val note: String = "",
    val credit: Float = 0f,
    val remindEnabled: Boolean = true
) {
    /** 该课程在指定周是否上课 */
    fun occursOnWeek(week: Int): Boolean {
        if (weekPattern.isNotBlank()) return WeekPattern.contains(weekPattern, week)
        if (week < startWeek || week > endWeek) return false
        return when (weekType) {
            WeekType.ODD -> week % 2 == 1
            WeekType.EVEN -> week % 2 == 0
            else -> true
        }
    }

    /** 周次描述文本,如 "1~16周"、"1~10周(双)"、"12,14,16周" */
    fun weekText(): String {
        if (weekPattern.isNotBlank()) return WeekPattern.display(weekPattern)
        val typeSuffix = when (weekType) {
            WeekType.ODD -> "(单)"
            WeekType.EVEN -> "(双)"
            else -> ""
        }
        return if (startWeek == endWeek) "${startWeek}周$typeSuffix" else "${startWeek}-${endWeek}周$typeSuffix"
    }

    fun sectionText(): String =
        if (startSection == endSection) "第${startSection}节" else "第${startSection}-${endSection}节"

    /**
     * 卡片右下角的周次角标文本。
     * 整学期每周都上的课返回空串(不显示角标);单/双周显示「单周」「双周」;
     * 其余离散周次显示压缩区间(如 "12~16周")。
     */
    fun weekBadge(totalWeeks: Int): String {
        if (weekPattern.isNotBlank()) return WeekPattern.badge(weekPattern, totalWeeks)
        if (weekType == WeekType.ALL && startWeek <= 1 && endWeek >= totalWeeks) return ""
        return when (weekType) {
            WeekType.ODD -> "单周"
            WeekType.EVEN -> "双周"
            else -> if (startWeek == endWeek) "${startWeek}周" else "${startWeek}~${endWeek}周"
        }
    }
}

/** 节次时间表(存于 DataStore,可编辑) */
data class TimeSlot(
    val index: Int,        // 1..N
    val start: String,     // "08:00"
    val end: String        // "08:45"
) {
    fun display(): String = "$start\n$end"
}

/** 课表中的一个展示单元 */
data class CourseCell(
    val course: Course,
    val isThisWeek: Boolean = true
)
