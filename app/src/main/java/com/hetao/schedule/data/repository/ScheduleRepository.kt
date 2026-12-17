package com.hetao.schedule.data.repository

import com.hetao.schedule.data.db.CourseDao
import com.hetao.schedule.data.db.TermDao
import com.hetao.schedule.data.model.Course
import com.hetao.schedule.data.model.Term
import kotlinx.coroutines.flow.Flow

/**
 * 课表数据仓库。
 *
 * [onChanged] 在**任何写操作之后**被调用,用来通知桌面小组件重算今日课程。
 * 做成回调而不是让仓库去依赖 Android 组件,是为了让这一层仍然可以在电脑上单测。
 */
class ScheduleRepository(
    private val termDao: TermDao,
    private val courseDao: CourseDao,
    private val onChanged: () -> Unit = {}
) {

    // ---------- 学期 ----------
    fun observeTerms(): Flow<List<Term>> = termDao.observeAll()

    suspend fun getTerms(): List<Term> = termDao.getAll()

    suspend fun getTerm(id: Long): Term? = termDao.getById(id)

    suspend fun getCurrentTerm(): Term? = termDao.getCurrent()

    suspend fun insertTerm(term: Term): Long = termDao.insert(term).also { onChanged() }

    suspend fun updateTerm(term: Term) {
        termDao.update(term)
        onChanged()
    }

    suspend fun deleteTerm(termId: Long) {
        courseDao.deleteByTerm(termId)
        termDao.delete(termId)
        onChanged()
    }

    suspend fun switchTerm(termId: Long) {
        termDao.clearCurrent()
        termDao.setCurrent(termId)
        onChanged()
    }

    // ---------- 课程 ----------
    fun observeCourses(termId: Long): Flow<List<Course>> = courseDao.observeByTerm(termId)

    suspend fun getCourses(termId: Long): List<Course> = courseDao.getByTerm(termId)

    suspend fun getCourse(id: Long): Course? = courseDao.getById(id)

    fun observeCourse(id: Long): Flow<Course?> = courseDao.observeById(id)

    suspend fun insertCourse(course: Course): Long = courseDao.insert(course).also { onChanged() }

    suspend fun insertCourses(courses: List<Course>): List<Long> =
        courseDao.insertAll(courses).also { onChanged() }

    /** 清空某学期的全部课程 */
    suspend fun deleteCoursesByTerm(termId: Long) {
        courseDao.deleteByTerm(termId)
        onChanged()
    }

    /**
     * 用新导入的课表替换掉该学期的旧课程。
     *
     * 必须提供这个操作:导入是"追加"语义,而课表截图本身就是完整的一周课表,
     * 反复导入同一张图会把同一门课存进去 N 份,几张卡片叠在一起,
     * 用户看到的就是"识别错了、一张卡裂成两张"。
     */
    suspend fun replaceCourses(termId: Long, courses: List<Course>): List<Long> {
        courseDao.deleteByTerm(termId)
        val ids = courseDao.insertAll(courses)
        onChanged()
        return ids
    }

    suspend fun updateCourse(course: Course) {
        courseDao.update(course)
        onChanged()
    }

    suspend fun deleteCourse(id: Long) {
        courseDao.delete(id)
        onChanged()
    }

    suspend fun countCourses(termId: Long): Int = courseDao.countByTerm(termId)
}
