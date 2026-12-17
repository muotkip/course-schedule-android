package com.hetao.schedule.ui.term

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.hetao.schedule.ScheduleApp
import com.hetao.schedule.data.model.Term
import com.hetao.schedule.util.WeekCalculator
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.format.DateTimeParseException

data class TermManageState(
    val terms: List<Term> = emptyList(),
    val counts: Map<Long, Int> = emptyMap(),
    val message: String? = null
)

class TermManageViewModel(private val app: ScheduleApp) : ViewModel() {

    private val _state = MutableStateFlow(TermManageState())
    val state: StateFlow<TermManageState> = _state

    init { refresh() }

    fun refresh() {
        viewModelScope.launch {
            val list = app.repository.getTerms()
            val counts = list.associate { it.id to app.repository.countCourses(it.id) }
            _state.update { it.copy(terms = list, counts = counts) }
        }
    }

    fun save(name: String, dateText: String, weeksText: String, editingId: Long): Boolean {
        val date = try {
            LocalDate.parse(dateText.trim())
        } catch (e: DateTimeParseException) {
            _state.update { it.copy(message = "日期格式应为 YYYY-MM-DD") }
            return false
        }
        val weeks = weeksText.toIntOrNull()?.coerceIn(1, 40) ?: run {
            _state.update { it.copy(message = "周数应为 1-40 的数字") }
            return false
        }
        val finalName = name.trim().ifBlank { "未命名学期" }
        viewModelScope.launch {
            val monday = WeekCalculator.mondayOf(date)
            if (editingId > 0L) {
                val old = app.repository.getTerm(editingId)
                app.repository.updateTerm(
                    old?.copy(name = finalName, startDate = monday, totalWeeks = weeks)
                        ?: Term(name = finalName, startDate = monday, totalWeeks = weeks)
                )
            } else {
                val id = app.repository.insertTerm(
                    Term(
                        name = finalName,
                        startDate = monday,
                        totalWeeks = weeks,
                        isCurrent = _state.value.terms.isEmpty()
                    )
                )
                if (_state.value.terms.isEmpty()) app.repository.switchTerm(id)
            }
            _state.update { it.copy(message = null) }
            refresh()
        }
        return true
    }

    fun switchTo(term: Term) {
        viewModelScope.launch {
            app.repository.switchTerm(term.id)
            refresh()
        }
    }

    fun delete(term: Term) {
        viewModelScope.launch {
            app.repository.deleteTerm(term.id)
            val rest = app.repository.getTerms()
            if (rest.isNotEmpty() && rest.none { it.isCurrent }) {
                app.repository.switchTerm(rest.first().id)
            }
            refresh()
        }
    }

    companion object {
        fun factory(app: ScheduleApp): ViewModelProvider.Factory =
            object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T {
                    return TermManageViewModel(app) as T
                }
            }
    }
}
