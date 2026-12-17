package com.hetao.schedule.widget

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * 小组件的定时唤醒。
 *
 * 只在"下一门课开始 / 上一门课结束 / 跨零点"这三个时刻被叫一次,
 * 醒来后重算今日课表、必要时重绘、并把下一次唤醒重新排上。
 */
class WidgetAlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != WidgetUpdater.ACTION_TICK) return
        val app = context.applicationContext
        val pending = goAsync()
        CoroutineScope(Dispatchers.Default).launch {
            try {
                WidgetUpdater.refresh(app)
            } catch (_: Exception) {
                // 小组件刷新失败不值得让系统弹崩溃报告
            } finally {
                pending.finish()
            }
        }
    }
}
