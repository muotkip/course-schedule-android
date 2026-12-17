package com.hetao.schedule.data.repository

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.hetao.schedule.data.model.TimeSlot
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "settings")

/** 应用偏好设置(节次时间、提醒、大模型配置等) */
class SettingsRepository(private val context: Context) {

    private object Keys {
        val SECTION_TIMES = stringPreferencesKey("section_times")
        val SECTION_TIMES_REV = intPreferencesKey("section_times_rev")
        val REMIND_BEFORE = intPreferencesKey("remind_before_min")
        val DND_ENABLED = booleanPreferencesKey("dnd_enabled")
        val DND_START = intPreferencesKey("dnd_start_hour")
        val DND_END = intPreferencesKey("dnd_end_hour")
        val SHOW_WEEKEND = booleanPreferencesKey("show_weekend")
        val SHOW_TEACHER = booleanPreferencesKey("show_teacher")
        val DIM_NON_CURRENT_WEEK = booleanPreferencesKey("dim_non_current_week")
        val LLM_ENABLED = booleanPreferencesKey("llm_enabled")
        val LLM_BASE_URL = stringPreferencesKey("llm_base_url")
        val LLM_API_KEY = stringPreferencesKey("llm_api_key")
        val LLM_MODEL = stringPreferencesKey("llm_model")
    }

    companion object {
        const val DEFAULT_REMIND_BEFORE = 20

        /**
         * 节次时间表版本。
         *
         * 历史:v1 用的是"12 节、两小节一档"的通用时间(08:00/08:45…),
         * 与山东大学教务系统"大节课表"的实际时间不符(v1 的默认值见 [LEGACY_SECTION_TIMES])。
         * v2 起默认改为教务系统课表左列的真实时间。
         * 只有当用户**没有自定义过**节次时间时,才会自动升级;自定义过的一律保留。
         */
        const val SECTION_TIMES_REV = 2

        /** 教务系统「大节课表」的真实节次时间(9 节,08:15 ~ 17:20,第 9 节为晚间) */
        val DEFAULT_SECTION_TIMES: List<TimeSlot> = listOf(
            TimeSlot(1, "08:15", "09:00"),
            TimeSlot(2, "09:05", "09:50"),
            TimeSlot(3, "10:10", "10:55"),
            TimeSlot(4, "11:00", "11:45"),
            TimeSlot(5, "14:00", "14:45"),
            TimeSlot(6, "14:50", "15:35"),
            TimeSlot(7, "15:45", "16:30"),
            TimeSlot(8, "16:35", "17:20"),
            TimeSlot(9, "19:00", "19:45")
        )

        /** v1 的旧默认值,仅用于识别"用户从未自定义过",以便平滑升级 */
        val LEGACY_SECTION_TIMES: List<TimeSlot> = listOf(
            TimeSlot(1, "08:00", "08:45"),
            TimeSlot(2, "08:55", "09:40"),
            TimeSlot(3, "10:00", "10:45"),
            TimeSlot(4, "10:55", "11:40"),
            TimeSlot(5, "14:00", "14:45"),
            TimeSlot(6, "14:55", "15:40"),
            TimeSlot(7, "16:00", "16:45"),
            TimeSlot(8, "16:55", "17:40"),
            TimeSlot(9, "19:00", "19:45"),
            TimeSlot(10, "19:55", "20:40"),
            TimeSlot(11, "20:50", "21:35"),
            TimeSlot(12, "21:45", "22:30")
        )

        /** 备选预设:两小节合成一档、一天 6 档的通用作息 */
        val PRESET_SIX_BLOCKS: List<TimeSlot> = LEGACY_SECTION_TIMES

        /** 全部可选预设,供设置页一键套用 */
        val PRESETS: List<Pair<String, List<TimeSlot>>> = listOf(
            "教务系统 9 节(08:15 起)" to DEFAULT_SECTION_TIMES,
            "两小节一档 · 12 节" to PRESET_SIX_BLOCKS
        )

        fun encode(times: List<TimeSlot>): String =
            times.joinToString(";") { "${it.start}-${it.end}" }

        fun decode(raw: String, fallback: List<TimeSlot> = DEFAULT_SECTION_TIMES): List<TimeSlot> {
            if (raw.isBlank()) return fallback
            return raw.split(";").mapIndexedNotNull { i, part ->
                val kv = part.split("-")
                if (kv.size == 2 && kv[0].isNotBlank() && kv[1].isNotBlank()) {
                    TimeSlot(i + 1, kv[0].trim(), kv[1].trim())
                } else null
            }.ifEmpty { fallback }
        }
    }

    val sectionTimes: Flow<List<TimeSlot>> = context.dataStore.data.map { prefs ->
        val raw = prefs[Keys.SECTION_TIMES] ?: ""
        val rev = prefs[Keys.SECTION_TIMES_REV] ?: 0
        if (rev >= SECTION_TIMES_REV) {
            decode(raw)
        } else {
            // 旧版本:空值或恰好等于旧默认(即用户从未改过)=> 升级为新默认
            val stored = decode(raw, LEGACY_SECTION_TIMES)
            when {
                raw.isBlank() -> DEFAULT_SECTION_TIMES
                stored == LEGACY_SECTION_TIMES -> DEFAULT_SECTION_TIMES
                else -> stored
            }
        }
    }

    suspend fun setSectionTimes(times: List<TimeSlot>) {
        context.dataStore.edit {
            it[Keys.SECTION_TIMES] = encode(times)
            it[Keys.SECTION_TIMES_REV] = SECTION_TIMES_REV
        }
    }

    val remindBeforeMin: Flow<Int> = context.dataStore.data.map {
        it[Keys.REMIND_BEFORE] ?: DEFAULT_REMIND_BEFORE
    }

    suspend fun setRemindBeforeMin(min: Int) {
        context.dataStore.edit { it[Keys.REMIND_BEFORE] = min }
    }

    val dndEnabled: Flow<Boolean> = context.dataStore.data.map { it[Keys.DND_ENABLED] ?: true }
    suspend fun setDndEnabled(v: Boolean) { context.dataStore.edit { it[Keys.DND_ENABLED] = v } }

    val dndStartHour: Flow<Int> = context.dataStore.data.map { it[Keys.DND_START] ?: 23 }
    suspend fun setDndStartHour(v: Int) { context.dataStore.edit { it[Keys.DND_START] = v } }

    val dndEndHour: Flow<Int> = context.dataStore.data.map { it[Keys.DND_END] ?: 7 }
    suspend fun setDndEndHour(v: Int) { context.dataStore.edit { it[Keys.DND_END] = v } }

    val showWeekend: Flow<Boolean> = context.dataStore.data.map { it[Keys.SHOW_WEEKEND] ?: true }
    suspend fun setShowWeekend(v: Boolean) { context.dataStore.edit { it[Keys.SHOW_WEEKEND] = v } }

    /** 卡片默认只显示「课名 + 地点 + 周次」,与教务系统/主流课表 App 的观感一致;需要时可在设置里打开 */
    val showTeacher: Flow<Boolean> = context.dataStore.data.map { it[Keys.SHOW_TEACHER] ?: false }
    suspend fun setShowTeacher(v: Boolean) { context.dataStore.edit { it[Keys.SHOW_TEACHER] = v } }

    val dimNonCurrentWeek: Flow<Boolean> =
        context.dataStore.data.map { it[Keys.DIM_NON_CURRENT_WEEK] ?: false }
    suspend fun setDimNonCurrentWeek(v: Boolean) {
        context.dataStore.edit { it[Keys.DIM_NON_CURRENT_WEEK] = v }
    }

    val llmEnabled: Flow<Boolean> = context.dataStore.data.map { it[Keys.LLM_ENABLED] ?: false }
    suspend fun setLlmEnabled(v: Boolean) { context.dataStore.edit { it[Keys.LLM_ENABLED] = v } }

    val llmBaseUrl: Flow<String> =
        context.dataStore.data.map { it[Keys.LLM_BASE_URL] ?: "https://api.deepseek.com" }
    suspend fun setLlmBaseUrl(v: String) { context.dataStore.edit { it[Keys.LLM_BASE_URL] = v } }

    val llmApiKey: Flow<String> = context.dataStore.data.map { it[Keys.LLM_API_KEY] ?: "" }
    suspend fun setLlmApiKey(v: String) { context.dataStore.edit { it[Keys.LLM_API_KEY] = v } }

    val llmModel: Flow<String> =
        context.dataStore.data.map { it[Keys.LLM_MODEL] ?: "deepseek-chat" }
    suspend fun setLlmModel(v: String) { context.dataStore.edit { it[Keys.LLM_MODEL] = v } }
}
