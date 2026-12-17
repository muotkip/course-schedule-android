package com.hetao.schedule.reminder

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.hetao.schedule.widget.WidgetUpdater
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * 开机 / 时间变更后重新注册提醒。
 *
 * 也要重排小组件的唤醒闹钟:系统重启会清空全部 AlarmManager 闹钟,
 * 不补一次的话小组件会一直停在关机前的画面。时间被改过同理。
 */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext
        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                ReminderScheduler.reschedule(app)
                // 强制刷一次,保证刚开机时画面就是对的
                runCatching { WidgetUpdater.refresh(app, force = true) }
            } finally {
                pending.finish()
            }
        }
    }
}
