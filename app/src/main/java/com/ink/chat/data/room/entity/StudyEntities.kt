package com.ink.chat.data.room.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import com.google.gson.Gson
import com.ink.chat.domain.model.StudyOption
import com.ink.chat.domain.model.StudyQuestion
import com.ink.chat.domain.model.StudyRecord

/**
 * 学习模式数据表（M6.0「学堂」）。
 *
 * 两张表的设计取舍：
 * - [StudyQuestionEntity] 存「一道题」的当前状态（错了几次、最近一次错在什么时候、是否已掌握）；
 * - [StudyRecordEntity] 存「每一次做错」的流水（选了什么 / 正确答案 / 错因 / 时间）。
 *   分开的好处：题目可以去重累计，复盘时既能看总榜也能看时间线。
 */

@Entity(
    tableName = "study_questions",
    indices = [
        Index(value = ["subject"], name = "idx_study_subject"),
        Index(value = ["last_wrong_at"], name = "idx_study_last_wrong"),
        Index(value = ["fingerprint"], name = "idx_study_fingerprint", unique = true),
    ],
)
data class StudyQuestionEntity(
    @PrimaryKey(autoGenerate = true) @ColumnInfo(name = "id") val id: Long = 0,
    /** 去重指纹：题干 + 选项的稳定哈希 */
    @ColumnInfo(name = "fingerprint") val fingerprint: String,
    @ColumnInfo(name = "subject") val subject: String = "综合",
    @ColumnInfo(name = "stem") val stem: String,
    @ColumnInfo(name = "passage") val passage: String? = null,
    /** 选项序列化（JSON 数组，元素为 {label,text}） */
    @ColumnInfo(name = "options_json") val optionsJson: String = "[]",
    @ColumnInfo(name = "answer") val answer: String? = null,
    @ColumnInfo(name = "explanation") val explanation: String? = null,
    @ColumnInfo(name = "tags") val tags: List<String>? = null,
    @ColumnInfo(name = "difficulty") val difficulty: String? = null,
    @ColumnInfo(name = "wrong_count") val wrongCount: Int = 0,
    @ColumnInfo(name = "last_wrong_at") val lastWrongAt: Long? = null,
    @ColumnInfo(name = "mastered") val mastered: Int = 0,
    @ColumnInfo(name = "source_conversation_id") val sourceConversationId: Long? = null,
    @ColumnInfo(name = "source_message_id") val sourceMessageId: Long? = null,
    @ColumnInfo(name = "created_at") val createdAt: Long,
    @ColumnInfo(name = "updated_at") val updatedAt: Long,
)

@Entity(
    tableName = "study_records",
    indices = [Index(value = ["question_id", "created_at"], name = "idx_study_rec_time")],
)
data class StudyRecordEntity(
    @PrimaryKey(autoGenerate = true) @ColumnInfo(name = "id") val id: Long = 0,
    @ColumnInfo(name = "question_id") val questionId: Long,
    @ColumnInfo(name = "chosen") val chosen: String? = null,
    @ColumnInfo(name = "correct") val correct: String? = null,
    @ColumnInfo(name = "reason") val reason: String? = null,
    @ColumnInfo(name = "note") val note: String? = null,
    @ColumnInfo(name = "created_at") val createdAt: Long,
)

// —— 实体 ⇄ 域模型 ——

private val STUDY_GSON = Gson()

fun decodeOptions(json: String?): List<StudyOption> {
    if (json.isNullOrBlank()) return emptyList()
    return runCatching {
        STUDY_GSON.fromJson(json, Array<StudyOption>::class.java)?.toList().orEmpty()
    }.getOrElse { emptyList() }
}

fun encodeOptions(options: List<StudyOption>): String =
    if (options.isEmpty()) "[]" else STUDY_GSON.toJson(options)

fun StudyQuestionEntity.toDomain() = StudyQuestion(
    id = id,
    subject = subject,
    stem = stem,
    passage = passage,
    options = decodeOptions(optionsJson),
    answer = answer,
    explanation = explanation,
    tags = tags.orEmpty(),
    difficulty = difficulty,
    wrongCount = wrongCount,
    lastWrongAt = lastWrongAt,
    mastered = mastered == 1,
    createdAt = createdAt,
    updatedAt = updatedAt,
)

fun StudyRecordEntity.toDomain() = StudyRecord(
    id = id,
    questionId = questionId,
    chosen = chosen,
    correct = correct,
    reason = reason,
    note = note,
    createdAt = createdAt,
)
