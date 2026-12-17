package com.hetao.schedule.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import com.hetao.schedule.data.model.Course
import com.hetao.schedule.data.model.Term
import kotlinx.coroutines.flow.Flow

@Dao
interface TermDao {

    @Query("SELECT * FROM terms ORDER BY startDate DESC")
    fun observeAll(): Flow<List<Term>>

    @Query("SELECT * FROM terms ORDER BY startDate DESC")
    suspend fun getAll(): List<Term>

    @Query("SELECT * FROM terms WHERE id = :id")
    suspend fun getById(id: Long): Term?

    @Query("SELECT * FROM terms WHERE isCurrent = 1 LIMIT 1")
    suspend fun getCurrent(): Term?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(term: Term): Long

    @Update
    suspend fun update(term: Term)

    @Query("UPDATE terms SET isCurrent = 0")
    suspend fun clearCurrent()

    @Query("UPDATE terms SET isCurrent = 1 WHERE id = :id")
    suspend fun setCurrent(id: Long)

    @Query("DELETE FROM terms WHERE id = :id")
    suspend fun delete(id: Long)
}

@Dao
interface CourseDao {

    @Query("SELECT * FROM courses WHERE termId = :termId ORDER BY dayOfWeek, startSection")
    fun observeByTerm(termId: Long): Flow<List<Course>>

    @Query("SELECT * FROM courses WHERE termId = :termId ORDER BY dayOfWeek, startSection")
    suspend fun getByTerm(termId: Long): List<Course>

    @Query("SELECT * FROM courses WHERE id = :id")
    suspend fun getById(id: Long): Course?

    @Query("SELECT * FROM courses WHERE id = :id")
    fun observeById(id: Long): Flow<Course?>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(course: Course): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(courses: List<Course>): List<Long>

    @Update
    suspend fun update(course: Course)

    @Query("DELETE FROM courses WHERE id = :id")
    suspend fun delete(id: Long)

    @Query("DELETE FROM courses WHERE termId = :termId")
    suspend fun deleteByTerm(termId: Long)

    @Query("SELECT COUNT(*) FROM courses WHERE termId = :termId")
    suspend fun countByTerm(termId: Long): Int
}
