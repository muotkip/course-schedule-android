package com.hetao.schedule.ui.settings

import android.app.AlarmManager
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.hetao.schedule.ScheduleApp
import com.hetao.schedule.data.model.TimeSlot
import com.hetao.schedule.export.IcsExporter
import com.hetao.schedule.export.ImageExporter
import com.hetao.schedule.ocr.LlmParser
import com.hetao.schedule.util.SlotLayout
import com.hetao.schedule.util.WeekCalculator
import com.hetao.schedule.widget.ScheduleWidgetReceiver
import com.hetao.schedule.widget.TodayPlan
import com.hetao.schedule.widget.WidgetUpdater
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** AI 接口连通性测试的状态 */
sealed interface LlmTestState {
    data object Idle : LlmTestState
    data object Testing : LlmTestState
    data class Ok(val echo: String) : LlmTestState
    data class Fail(val message: String) : LlmTestState
}

/** 桌面小组件的当前状态,供设置页展示 */
data class WidgetState(
    /** 桌面上已添加的小组件个数 */
    val added: Int = 0,
    /** 当前桌面(启动器)是否支持"一键添加" */
    val pinSupported: Boolean = false,
    /** 是否拿到精确定时权限(没有也能用,只是刷新时刻可能晚几分钟) */
    val exactAlarm: Boolean = true,
    /**
     * 桌面(启动器)是否**真的**把我们这个小组件列进了可选清单。
     *
     * 与 [pinSupported] 的区别:那个问的是"启动器会不会处理一键添加请求",
     * 这个问的是"清单里到底有没有我们"。两者都看一遍才能区分
     * "不支持一键添加" 和 "小组件根本没被桌面识别"(后者要检查安装)。
     */
    val listedByLauncher: Boolean = true
)

/**
 * 「一键添加到桌面」的结果。
 *
 * 之前这里只返回 Boolean,失败时无法区分"桌面不支持"还是"调用出错",
 * 界面上只能弹一句笼统的 Toast —— 用户看到的就是"点了没反应"。
 * 现在把结果分清楚,界面才能给出对应的手动添加步骤。
 */
sealed interface PinResult {
    /** 请求已发出,等用户在系统弹窗里确认。 */
    data object Requested : PinResult

    /** 当前桌面(启动器)不支持一键添加 —— 国产 ROM 上很常见。 */
    data object NotSupported : PinResult

    /** 调用过程抛了异常,带上原因便于定位。 */
    data class Error(val message: String) : PinResult
}

class SettingsViewModel(private val app: ScheduleApp) : ViewModel() {

    val sectionTimes: StateFlow<List<TimeSlot>> =
        app.settings.sectionTimes.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    val remindBeforeMin: StateFlow<Int> =
        app.settings.remindBeforeMin.stateIn(viewModelScope, SharingStarted.Eagerly, 20)

    val dndEnabled: StateFlow<Boolean> =
        app.settings.dndEnabled.stateIn(viewModelScope, SharingStarted.Eagerly, true)
    val dndStartHour: StateFlow<Int> =
        app.settings.dndStartHour.stateIn(viewModelScope, SharingStarted.Eagerly, 23)
    val dndEndHour: StateFlow<Int> =
        app.settings.dndEndHour.stateIn(viewModelScope, SharingStarted.Eagerly, 7)

    val showWeekend: StateFlow<Boolean> =
        app.settings.showWeekend.stateIn(viewModelScope, SharingStarted.Eagerly, true)
    val showTeacher: StateFlow<Boolean> =
        app.settings.showTeacher.stateIn(viewModelScope, SharingStarted.Eagerly, false)
    val dimNonCurrentWeek: StateFlow<Boolean> =
        app.settings.dimNonCurrentWeek.stateIn(viewModelScope, SharingStarted.Eagerly, false)

    val llmEnabled: StateFlow<Boolean> =
        app.settings.llmEnabled.stateIn(viewModelScope, SharingStarted.Eagerly, false)
    val llmBaseUrl: StateFlow<String> =
        app.settings.llmBaseUrl.stateIn(viewModelScope, SharingStarted.Eagerly, "")
    val llmApiKey: StateFlow<String> =
        app.settings.llmApiKey.stateIn(viewModelScope, SharingStarted.Eagerly, "")
    val llmModel: StateFlow<String> =
        app.settings.llmModel.stateIn(viewModelScope, SharingStarted.Eagerly, "")

    private val _llmTest = MutableStateFlow<LlmTestState>(LlmTestState.Idle)
    val llmTest: StateFlow<LlmTestState> = _llmTest.asStateFlow()

    private val _widgetState = MutableStateFlow(WidgetState())
    val widgetState: StateFlow<WidgetState> = _widgetState.asStateFlow()

    /** 设置页里那块"小组件预览"用的今日课表(与桌面上算的是同一份) */
    private val _previewPlan = MutableStateFlow<TodayPlan?>(null)
    val previewPlan: StateFlow<TodayPlan?> = _previewPlan.asStateFlow()

    fun loadPreview(context: Context) = viewModelScope.launch {
        _previewPlan.value = WidgetUpdater.loadPlan(context.applicationContext)
    }

    fun setRemindBefore(min: Int) = viewModelScope.launch { app.settings.setRemindBeforeMin(min) }
    fun setDndEnabled(v: Boolean) = viewModelScope.launch { app.settings.setDndEnabled(v) }
    fun setDndStart(h: Int) = viewModelScope.launch { app.settings.setDndStartHour(h) }
    fun setDndEnd(h: Int) = viewModelScope.launch { app.settings.setDndEndHour(h) }
    fun setShowWeekend(v: Boolean) = viewModelScope.launch { app.settings.setShowWeekend(v) }
    fun setShowTeacher(v: Boolean) = viewModelScope.launch { app.settings.setShowTeacher(v) }
    fun setDimNonCurrentWeek(v: Boolean) =
        viewModelScope.launch { app.settings.setDimNonCurrentWeek(v) }

    fun setLlmEnabled(v: Boolean) = viewModelScope.launch { app.settings.setLlmEnabled(v) }
    fun setLlmBaseUrl(v: String) = viewModelScope.launch { app.settings.setLlmBaseUrl(v) }
    fun setLlmApiKey(v: String) = viewModelScope.launch { app.settings.setLlmApiKey(v) }
    fun setLlmModel(v: String) = viewModelScope.launch { app.settings.setLlmModel(v) }

    /** 一键套用服务商预设 */
    fun applyPreset(baseUrl: String, model: String) = viewModelScope.launch {
        app.settings.setLlmBaseUrl(baseUrl)
        app.settings.setLlmModel(model)
        _llmTest.value = LlmTestState.Idle
    }

    /** 测试「接口地址 + Key + 模型名」是否可用 */
    fun testLlmConnection() = viewModelScope.launch {
        _llmTest.value = LlmTestState.Testing
        _llmTest.value = try {
            val echo = LlmParser().testConnection(
                llmBaseUrl.value, llmApiKey.value, llmModel.value
            )
            LlmTestState.Ok(echo)
        } catch (e: Exception) {
            LlmTestState.Fail(e.message ?: "未知错误")
        }
    }

    fun resetLlmTest() {
        _llmTest.value = LlmTestState.Idle
    }

    fun setSectionTimes(list: List<TimeSlot>) =
        viewModelScope.launch {
            app.settings.setSectionTimes(list)
            // 节次时间直接决定"这节课几点结束",改完必须让小组件重算
            WidgetUpdater.refresh(app, force = true)
        }

    // ---------------- 桌面小组件 ----------------

    /** 进入设置页/从桌面返回时调用,刷新"已添加几个"等状态 */
    fun refreshWidgetState(context: Context) {
        val c = context.applicationContext
        val mgr = AppWidgetManager.getInstance(c)
        val provider = ComponentName(c, ScheduleWidgetReceiver::class.java)
        val added = runCatching { mgr.getAppWidgetIds(provider).size }.getOrDefault(0)
        val pinSupported = runCatching { mgr.isRequestPinAppWidgetSupported }.getOrDefault(false)
        // 桌面到底认不认我们这个小组件:一键添加失败时,这条能区分
        // "启动器不支持这个能力" 与 "小组件压根没出现在桌面清单里"。
        val listed = runCatching {
            mgr.installedProviders.any { it.provider == provider }
        }.getOrDefault(true)
        val am = c.getSystemService(Context.ALARM_SERVICE) as? AlarmManager
        _widgetState.value = WidgetState(
            added = added,
            pinSupported = pinSupported,
            exactAlarm = am == null || WidgetUpdater.canScheduleExact(am),
            listedByLauncher = listed
        )
    }

    /**
     * App 内一键请求把小组件钉到桌面。
     *
     * 返回 [PinResult] 而不是 Boolean:国产 ROM 上这套 API 有三种典型的失败姿态 ——
     * 「桌面不支持」「调用报错」「接口说成功但桌面毫无反应」。前两种能立刻判定,
     * 第三种只能靠调用方过一会儿回查 [WidgetState.added] 才知道。
     */
    fun requestPinWidget(context: Context): PinResult {
        val c = context.applicationContext
        val mgr = AppWidgetManager.getInstance(c)
        val provider = ComponentName(c, ScheduleWidgetReceiver::class.java)
        val supported = runCatching { mgr.isRequestPinAppWidgetSupported }.getOrDefault(false)
        if (!supported) return PinResult.NotSupported
        return runCatching {
            // extras 传空 Bundle 而不是 null —— 个别启动器拿到 null 会 NPE 后静默失败,
            // 表现就是"点了按钮什么都没发生"。
            if (mgr.requestPinAppWidget(provider, android.os.Bundle(), null)) {
                PinResult.Requested
            } else {
                PinResult.NotSupported
            }
        }.getOrElse { PinResult.Error(it.message ?: it.javaClass.simpleName) }
    }

    /** 一键添加后回查:桌面上到底多出来没有(用来识别"接口说成功、桌面没反应") */
    fun widgetCountNow(context: Context): Int {
        val c = context.applicationContext
        return runCatching {
            AppWidgetManager.getInstance(c)
                .getAppWidgetIds(ComponentName(c, ScheduleWidgetReceiver::class.java))
                .size
        }.getOrDefault(0)
    }

    /** 立即重算并重绘小组件(给"手动刷新一次"用) */
    fun refreshWidgetNow(context: Context) = viewModelScope.launch {
        WidgetUpdater.refresh(context.applicationContext, force = true)
        refreshWidgetState(context)
    }

    /** 跳到系统的"闹钟与提醒"权限页(仅 Android 12+ 需要) */
    fun openExactAlarmSettings(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return
        runCatching {
            context.startActivity(
                Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        }
    }

    /** 清空当前学期的所有课程(重新识别前先把旧的、可能重复的课程清掉) */
    fun clearCurrentTermCourses(onDone: (Int) -> Unit = {}) = viewModelScope.launch {
        val term = app.repository.getCurrentTerm() ?: return@launch
        val n = app.repository.countCourses(term.id)
        app.repository.deleteCoursesByTerm(term.id)
        onDone(n)
    }

    suspend fun exportCurrentWeekImage(context: Context): Uri? {
        val term = app.repository.getCurrentTerm() ?: return null
        val all = app.repository.getCourses(term.id)
        val times = sectionTimes.value.ifEmpty { com.hetao.schedule.data.repository.SettingsRepository.DEFAULT_SECTION_TIMES }
        val week = WeekCalculator.currentWeekClamped(term)
        val dayCount = if (showWeekend.value) 7 else 5
        // 与课表页同一套收敛逻辑:同一时段只画一张卡,避免导出图里卡片互相叠压
        val courses = SlotLayout.cards(all, week)
        val bitmap: Bitmap = ImageExporter.render(term, week, courses, times, dayCount)
        val uri = ImageExporter.saveToGallery(context, bitmap, "${term.name}_第${week}周")
        bitmap.recycle()
        return uri
    }

    suspend fun exportIcs(context: Context): Uri? {
        val term = app.repository.getCurrentTerm() ?: return null
        val courses = app.repository.getCourses(term.id)
        val times = sectionTimes.value.ifEmpty { com.hetao.schedule.data.repository.SettingsRepository.DEFAULT_SECTION_TIMES }
        val ics = IcsExporter.build(term, courses, times)
        return IcsExporter.saveToCache(context, ics, "${term.name}.ics")
    }

    companion object {
        fun factory(app: ScheduleApp): ViewModelProvider.Factory =
            object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T {
                    return SettingsViewModel(app) as T
                }
            }
    }
}
