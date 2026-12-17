package com.hetao.schedule.ui.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.hetao.schedule.data.model.Course
import com.hetao.schedule.data.model.Term
import com.hetao.schedule.data.model.TimeSlot
import com.hetao.schedule.data.repository.ScheduleRepository
import com.hetao.schedule.data.repository.SettingsRepository
import com.hetao.schedule.util.WeekCalculator
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.LocalDate

class ScheduleViewModel(
    private val repo: ScheduleRepository,
    private val settings: SettingsRepository
) : ViewModel() {

    private val _currentTerm = MutableStateFlow<Term?>(null)
    val currentTerm: StateFlow<Term?> = _currentTerm.asStateFlow()

    private val _courses = MutableStateFlow<List<Course>>(emptyList())
    val courses: StateFlow<List<Course>> = _courses.asStateFlow()

    private val _sectionTimes = MutableStateFlow(SettingsRepository.DEFAULT_SECTION_TIMES)
    val sectionTimes: StateFlow<List<TimeSlot>> = _sectionTimes.asStateFlow()

    private val _showWeekend = MutableStateFlow(true)
    val showWeekend: StateFlow<Boolean> = _showWeekend.asStateFlow()

    private val _showTeacher = MutableStateFlow(false)
    val showTeacher: StateFlow<Boolean> = _showTeacher.asStateFlow()

    private val _dimNonCurrentWeek = MutableStateFlow(false)
    val dimNonCurrentWeek: StateFlow<Boolean> = _dimNonCurrentWeek.asStateFlow()

    private val _todayWeek = MutableStateFlow(1)
    val todayWeek: StateFlow<Int> = _todayWeek.asStateFlow()

    private val _isReady = MutableStateFlow(false)
    val isReady: StateFlow<Boolean> = _isReady.asStateFlow()

    init {
        viewModelScope.launch {
            // 设置项
            launch {
                settings.sectionTimes.collect { _sectionTimes.value = it }
            }
            launch {
                settings.showWeekend.collect { _showWeekend.value = it }
            }
            launch {
                settings.showTeacher.collect { _showTeacher.value = it }
            }
            launch {
                settings.dimNonCurrentWeek.collect { _dimNonCurrentWeek.value = it }
            }

            // 学期:不存在则创建默认学期
            var term = repo.getCurrentTerm()
            if (term == null) {
                val existing = repo.getTerms()
                term = if (existing.isEmpty()) {
                    val id = repo.insertTerm(
                        Term(
                            name = defaultTermName(),
                            // 用「推测的开学日」而不是本周周一,否则首次打开时当前周总被算成第 1 周
                            startDate = WeekCalculator.defaultTermStart(),
                            totalWeeks = 20,
                            isCurrent = true
                        )
                    )
                    repo.getTerm(id)
                } else {
                    existing.first().also { repo.switchTerm(it.id) }
                }
            }
            _currentTerm.value = term
            term?.let { _todayWeek.value = WeekCalculator.currentWeekClamped(it) }

            // 课程
            if (term != null) {
                launch {
                    repo.observeCourses(term.id).collect { _courses.value = it }
                }
            }
            _isReady.value = true
        }
    }

    fun refreshTerm() {
        viewModelScope.launch {
            val term = repo.getCurrentTerm()
            _currentTerm.value = term
            term?.let { _todayWeek.value = WeekCalculator.currentWeekClamped(it) }
        }
    }

    fun deleteCourse(course: Course) {
        viewModelScope.launch { repo.deleteCourse(course.id) }
    }

    fun currentWeekOf(term: Term?): Int =
        term?.let { WeekCalculator.currentWeekClamped(it) } ?: 1

    private fun defaultTermName(): String {
        val now = LocalDate.now()
        val year = now.year
        val month = now.monthValue
        return if (month >= 9 || month <= 1) {
            "$year-${year + 1}学年 第一学期"
        } else {
            "${year - 1}-$year 学年 第二学期"
        }
    }

    companion object {
        fun factory(
            repo: ScheduleRepository,
            settings: SettingsRepository
        ): ViewModelProvider.Factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : androidx.lifecycle.ViewModel> create(modelClass: Class<T>): T {
                return ScheduleViewModel(repo, settings) as T
            }
        }
    }
}

/** 星期显示名 */
val WEEKDAY_LABELS = listOf("周一", "周二", "周三", "周四", "周五", "周六", "周日")
