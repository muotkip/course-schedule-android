package com.hetao.schedule.widget

import android.app.AlarmManager
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.glance.appwidget.updateAll
import com.hetao.schedule.ScheduleApp
import com.hetao.schedule.data.repository.SettingsRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.time.ZoneId

/**
 * 小组件的刷新与闹钟调度。
 *
 * ## 省电设计(逐条都是刻意的)
 *
 * 1. **不轮询**。`schedule_widget_info.xml` 里的 `updatePeriodMillis` 归零 ——
 *    老实现是 30 分钟一次,一天 48 次唤醒 + 48 次重绘,纯属浪费。
 * 2. **只在"画面会变"的时刻醒**:下一门课的**开始**(要标成"进行中")、
 *    下一门课的**结束**(要让它消失)、以及跨零点换天。一天通常 2~6 次,
 *    某天没课时只有零点那 1 次。
 * 3. **非唤醒型闹钟**(`AlarmManager.RTC`,不加 `_WAKEUP`)。
 *    小组件只有**亮屏时才看得见**,所以完全没必要把 CPU 从睡眠里叫醒 ——
 *    等设备因为别的原因自然醒(比如你按下电源键)时再刷新即可。
 *    这一条把"额外唤醒次数"从 N 次压到了 **0 次**。
 * 4. **内容没变就不通知桌面**。每次刷新都会算一个内容指纹,指纹一致就直接跳过,
 *    省掉一次跨进程重绘。
 * 5. **没有小组件 = 完全不做任何事**:不排闹钟、不读数据库、不启动协程。
 * 6. **学期已结束 / 没有学期 → 连闹钟都不排**。
 * 7. 全程只有一个闹钟槽位,每次都是"先取消再重设",不会累积。
 */
object WidgetUpdater {

    private const val PREFS = "widget_state"
    private const val KEY_FP = "last_fingerprint"
    private const val ALARM_REQ = 9101
    const val ACTION_TICK = "com.hetao.schedule.action.WIDGET_TICK"

    /** 进程级作用域:只在 App 活着时存在,天然不会常驻 */
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var pending: Job? = null

    /** 数据变动后调用(带去抖,导入一次课表只会触发一次刷新) */
    fun requestRefresh(context: Context) {
        val app = context.applicationContext
        pending?.cancel()
        pending = scope.launch {
            delay(400)
            runCatching { refresh(app) }
        }
    }

    /** 立即重算 + (必要时)重绘 + 重排下一次闹钟 */
    suspend fun refresh(context: Context, force: Boolean = false) {
        val ids = widgetIds(context)
        if (ids.isEmpty()) {
            // 桌面上没有小组件:把闹钟清掉,不留下任何后台活动。
            cancelAlarm(context)
            clearFingerprint(context)
            return
        }
        val plan = loadPlan(context) ?: run {
            cancelAlarm(context)
            return
        }

        val fp = fingerprint(plan)
        val changed = force || prefs(context).getString(KEY_FP, null) != fp
        if (changed) {
            prefs(context).edit().putString(KEY_FP, fp).apply()
            runCatching { ScheduleWidget().updateAll(context) }
        }
        scheduleAlarm(context, plan.nextChangeAt)
    }

    /** 读一次"今天的课表 + 下次变化时刻"。小组件渲染也走这里,保证两边算的是同一份。 */
    suspend fun loadPlan(context: Context): TodayPlan? {
        val app = context.applicationContext as? ScheduleApp ?: return null
        val term = app.repository.getCurrentTerm()
        if (term == null) return TodayPlanner.plan(emptyList(), emptyList(), null)
        val courses = app.repository.getCourses(term.id)
        val times = app.settings.sectionTimes.first()
            .ifEmpty { SettingsRepository.DEFAULT_SECTION_TIMES }
        return TodayPlanner.plan(courses, times, term)
    }

    fun widgetIds(context: Context): IntArray {
        val mgr = AppWidgetManager.getInstance(context)
        val cn = ComponentName(context, ScheduleWidgetReceiver::class.java)
        return runCatching { mgr.getAppWidgetIds(cn) }.getOrDefault(IntArray(0))
    }

    // ---------------- 内部 ----------------

    private fun prefs(context: Context) =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun clearFingerprint(context: Context) {
        prefs(context).edit().remove(KEY_FP).apply()
    }

    /**
     * 内容指纹:只包含"画出来会不一样"的东西。
     * 刻意**不含**渲染时刻 —— 否则每次刷新指纹都不同,等价于每次都重绘。
     */
    private fun fingerprint(p: TodayPlan): String {
        val body = p.courses.joinToString(",") {
            "${it.id}:${it.startTime}-${it.endTime}:${it.ongoing}"
        }
        return "${p.date}|${p.weekOfTerm}|${p.totalToday}|$body"
    }

    private fun scheduleAlarm(context: Context, at: java.time.LocalDateTime?) {
        val am = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val pi = tickIntent(context)
        am.cancel(pi)
        if (at == null) return

        val target = at.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        // 兜个底:万一算出一个已经过去的时刻,也不要就此断链,5 秒后再看一次。
        // 重算时会用真实的 now,过期的课会被过滤掉,所以不会来回空转。
        val trigger = maxOf(target, System.currentTimeMillis() + 5_000)

        runCatching {
            if (canScheduleExact(am)) {
                am.setExact(AlarmManager.RTC, trigger, pi)
            } else {
                // 拿不到精确闹钟权限也没关系:不精确闹钟同样是非唤醒型的,
                // 顶多晚几分钟 —— 对"上完的课消失"这件事完全够用,而且更省电。
                am.set(AlarmManager.RTC, trigger, pi)
            }
        }
    }

    private fun cancelAlarm(context: Context) {
        val am = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        runCatching { am.cancel(tickIntent(context)) }
    }

    private fun tickIntent(context: Context): PendingIntent {
        val intent = Intent(context, WidgetAlarmReceiver::class.java).setAction(ACTION_TICK)
        return PendingIntent.getBroadcast(
            context,
            ALARM_REQ,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    fun canScheduleExact(am: AlarmManager): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.S || am.canScheduleExactAlarms()
}
