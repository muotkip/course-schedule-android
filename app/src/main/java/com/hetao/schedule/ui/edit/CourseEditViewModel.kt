package com.hetao.schedule.ui.edit

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.hetao.schedule.ScheduleApp
import com.hetao.schedule.data.model.Course
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class CourseEditState(
    val id: Long = 0L,
    val name: String = "",
    val teacher: String = "",
    val location: String = "",
    val dayOfWeek: Int = 1,
    val startSection: Int = 1,
    val endSection: Int = 1,
    val startWeek: Int = 1,
    val endWeek: Int = 20,
    val weekType: Int = 0,
    /** 规范化周次表达式,非空时优先于上面的范围/单双周 */
    val weekPattern: String = "",
    val colorIndex: Int = 0,
    val credit: String = "",
    val note: String = "",
    val remindEnabled: Boolean = true,
    val loaded: Boolean = false,
    val error: String? = null
)

class CourseEditViewModel(private val app: ScheduleApp) : ViewModel() {

    private val _state = MutableStateFlow(CourseEditState())
    val state: StateFlow<CourseEditState> = _state

    fun load(courseId: Long, defaultDay: Int = 1) {
        viewModelScope.launch {
            if (courseId <= 0L) {
                _state.update {
                    it.copy(loaded = true, dayOfWeek = defaultDay)
                }
                return@launch
            }
            val c = app.repository.getCourse(courseId)
            if (c == null) {
                _state.update { it.copy(loaded = true, error = "课程不存在") }
                return@launch
            }
            _state.update {
                CourseEditState(
                    id = c.id,
                    name = c.name,
                    teacher = c.teacher,
                    location = c.location,
                    dayOfWeek = c.dayOfWeek,
                    startSection = c.startSection,
                    endSection = c.endSection,
                    startWeek = c.startWeek,
                    endWeek = c.endWeek,
                    weekType = c.weekType,
                    weekPattern = c.weekPattern,
                    colorIndex = c.colorIndex,
                    credit = if (c.credit > 0f) c.credit.toString() else "",
                    note = c.note,
                    remindEnabled = c.remindEnabled,
                    loaded = true
                )
            }
        }
    }

    fun update(transform: (CourseEditState) -> CourseEditState) {
        _state.update(transform)
    }

    suspend fun save(): Boolean {
        val s = _state.value
        if (s.name.isBlank()) {
            _state.update { it.copy(error = "请填写课程名") }
            return false
        }
        val term = app.repository.getCurrentTerm() ?: return false
        val entity = Course(
            id = s.id,
            termId = term.id,
            name = s.name.trim(),
            teacher = s.teacher.trim(),
            location = s.location.trim(),
            dayOfWeek = s.dayOfWeek.coerceIn(1, 7),
            startSection = s.startSection.coerceAtLeast(1),
            endSection = s.endSection.coerceAtLeast(s.startSection),
            startWeek = s.startWeek.coerceAtLeast(1),
            endWeek = s.endWeek.coerceAtLeast(s.startWeek),
            weekType = s.weekType,
            weekPattern = s.weekPattern.trim(),
            colorIndex = s.colorIndex,
            credit = s.credit.toFloatOrNull() ?: 0f,
            note = s.note.trim(),
            remindEnabled = s.remindEnabled
        )
        if (s.id > 0L) app.repository.updateCourse(entity)
        else app.repository.insertCourse(entity)
        return true
    }

    suspend fun delete(): Boolean {
        val s = _state.value
        if (s.id <= 0L) return false
        app.repository.deleteCourse(s.id)
        return true
    }

    companion object {
        fun factory(app: ScheduleApp): ViewModelProvider.Factory =
            object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T {
                    return CourseEditViewModel(app) as T
                }
            }
    }
}
