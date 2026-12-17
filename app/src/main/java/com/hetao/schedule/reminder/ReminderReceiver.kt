package com.hetao.schedule.reminder

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class ReminderReceiver : BroadcastReceiver() {

    companion object {
        const val EXTRA_COURSE_ID = "extra_course_id"
        const val EXTRA_TITLE = "extra_title"
        const val EXTRA_TEXT = "extra_text"
        const val EXTRA_REQ_CODE = "extra_req_code"
    }

    override fun onReceive(context: Context, intent: Intent) {
        val courseId = intent.getLongExtra(EXTRA_COURSE_ID, -1L)
        val title = intent.getStringExtra(EXTRA_TITLE) ?: "上课提醒"
        val text = intent.getStringExtra(EXTRA_TEXT) ?: ""
        val req = intent.getIntExtra(EXTRA_REQ_CODE, 10001)

        NotificationHelper.notify(context, req, courseId, title, text)

        // 触发后重新排程,保持后续提醒有效
        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                ReminderScheduler.reschedule(context)
            } finally {
                pending.finish()
            }
        }
    }
}
