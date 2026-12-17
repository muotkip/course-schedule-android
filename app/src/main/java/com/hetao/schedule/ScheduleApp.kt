package com.hetao.schedule

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.os.Build
import androidx.room.Room
import com.hetao.schedule.data.db.AppDatabase
import com.hetao.schedule.data.repository.ScheduleRepository
import com.hetao.schedule.data.repository.SettingsRepository
import com.hetao.schedule.reminder.NotificationHelper
import com.hetao.schedule.widget.WidgetUpdater

class ScheduleApp : Application() {

    lateinit var database: AppDatabase
        private set
    lateinit var repository: ScheduleRepository
        private set
    lateinit var settings: SettingsRepository
        private set

    override fun onCreate() {
        super.onCreate()
        instance = this
        database = Room.databaseBuilder(this, AppDatabase::class.java, AppDatabase.NAME)
            .fallbackToDestructiveMigration()
            .build()
        repository = ScheduleRepository(
            database.termDao(),
            database.courseDao(),
            // 课表一改就通知桌面小组件重算。走的是去抖的请求,
            // 导一次课表(几十条 insert)只会刷新一次。
            onChanged = { WidgetUpdater.requestRefresh(this) }
        )
        settings = SettingsRepository(this)
        createChannels()
        // 冷启动时对齐一次:进程可能是被系统回收后重建的,
        // 此时闹钟还在,但内容未必是最新的。
        WidgetUpdater.requestRefresh(this)
    }

    private fun createChannels() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            val ch = NotificationChannel(
                NotificationHelper.CHANNEL_REMINDER,
                "上课提醒",
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = "课前自动推送即将开始的课程"
            }
            nm.createNotificationChannel(ch)
        }
    }

    companion object {
        lateinit var instance: ScheduleApp
            private set
    }
}
