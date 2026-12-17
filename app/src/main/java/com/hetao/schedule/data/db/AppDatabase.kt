package com.hetao.schedule.data.db

import androidx.room.Database
import androidx.room.RoomDatabase
import androidx.room.TypeConverters
import com.hetao.schedule.data.model.Course
import com.hetao.schedule.data.model.Term

@Database(
    entities = [Term::class, Course::class],
    version = 2,            // v2:Course 增加 weekPattern(离散周次表达式)
    exportSchema = false
)
@TypeConverters(Converters::class)
abstract class AppDatabase : RoomDatabase() {

    abstract fun termDao(): TermDao
    abstract fun courseDao(): CourseDao

    companion object {
        const val NAME = "course_table.db"
    }
}
