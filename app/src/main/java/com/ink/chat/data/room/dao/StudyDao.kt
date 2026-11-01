package com.ink.chat.data.room.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Update
import com.ink.chat.data.room.entity.StudyQuestionEntity
import com.ink.chat.data.room.entity.StudyRecordEntity
import kotlinx.coroutines.flow.Flow

/** 错题本 DAO（M6.0「学堂」） */
@Dao
interface StudyDao {

    // —— 题目 ——

    @Insert
    suspend fun insertQuestion(entity: StudyQuestionEntity): Long

    @Update
    suspend fun updateQuestion(entity: StudyQuestionEntity)

    @Query("SELECT * FROM study_questions WHERE id = :id")
    suspend fun questionById(id: Long): StudyQuestionEntity?

    @Query("SELECT * FROM study_questions WHERE fingerprint = :fp LIMIT 1")
    suspend fun questionByFingerprint(fp: String): StudyQuestionEntity?

    /** 全部错题（未掌握在前，错得多的在前，最近错的在前） */
    @Query(
        "SELECT * FROM study_questions " +
            "ORDER BY mastered ASC, wrong_count DESC, last_wrong_at DESC, created_at DESC"
    )
    fun allQuestions(): Flow<List<StudyQuestionEntity>>

    /** 按学科筛选 */
    @Query(
        "SELECT * FROM study_questions WHERE subject = :subject " +
            "ORDER BY mastered ASC, wrong_count DESC, last_wrong_at DESC, created_at DESC"
    )
    fun questionsOfSubject(subject: String): Flow<List<StudyQuestionEntity>>

    /** 只看到期该复习的（未掌握） */
    @Query(
        "SELECT * FROM study_questions WHERE mastered = 0 " +
            "ORDER BY wrong_count DESC, last_wrong_at DESC"
    )
    fun activeQuestions(): Flow<List<StudyQuestionEntity>>

    /** 题目列表快照（统计聚合用，非 Flow） */
    @Query("SELECT * FROM study_questions ORDER BY mastered ASC, last_wrong_at DESC")
    suspend fun snapshotQuestions(): List<StudyQuestionEntity>

    @Query("SELECT DISTINCT subject FROM study_questions ORDER BY subject ASC")
    suspend fun subjects(): List<String>

    @Query("UPDATE study_questions SET mastered = :mastered, updated_at = :now WHERE id = :id")
    suspend fun setMastered(id: Long, mastered: Int, now: Long)

    @Query(
        "UPDATE study_questions SET wrong_count = wrong_count + 1, " +
            "last_wrong_at = :ts, updated_at = :ts, mastered = 0 WHERE id = :id"
    )
    suspend fun markWrong(id: Long, ts: Long)

    @Query("DELETE FROM study_questions WHERE id = :id")
    suspend fun deleteQuestion(id: Long)

    @Query("DELETE FROM study_records WHERE question_id = :questionId")
    suspend fun deleteRecordsOf(questionId: Long)

    @Query("SELECT COUNT(*) FROM study_questions")
    suspend fun count(): Int

    @Query("SELECT COUNT(*) FROM study_questions WHERE mastered = 0")
    suspend fun activeCount(): Int

    @Query("SELECT COUNT(*) FROM study_questions WHERE last_wrong_at >= :since")
    suspend fun countWrongSince(since: Long): Int

    // —— 错题流水 ——

    @Insert
    suspend fun insertRecord(entity: StudyRecordEntity): Long

    @Query("SELECT * FROM study_records WHERE question_id = :questionId ORDER BY created_at DESC, id DESC")
    fun recordsOf(questionId: Long): Flow<List<StudyRecordEntity>>

    /** 补充最近一次做错的错因（题卡里点「错在哪一步」时调用，不新增流水） */
    @Query(
        "UPDATE study_records SET reason = :reason WHERE id = " +
            "(SELECT id FROM study_records WHERE question_id = :questionId ORDER BY id DESC LIMIT 1)"
    )
    suspend fun updateLatestReason(questionId: Long, reason: String)

    @Query("SELECT * FROM study_records ORDER BY created_at DESC, id DESC LIMIT :limit")
    fun recentRecords(limit: Int = 200): Flow<List<StudyRecordEntity>>

    @Query("SELECT * FROM study_records WHERE created_at >= :since ORDER BY created_at DESC")
    suspend fun recordsSince(since: Long): List<StudyRecordEntity>

    @Query("SELECT COUNT(*) FROM study_records WHERE created_at >= :since")
    suspend fun recordCountSince(since: Long): Int
}
