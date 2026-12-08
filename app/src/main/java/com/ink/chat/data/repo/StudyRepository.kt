package com.ink.chat.data.repo

import com.ink.chat.data.room.dao.StudyDao
import com.ink.chat.data.room.entity.StudyQuestionEntity
import com.ink.chat.data.room.entity.StudyRecordEntity
import com.ink.chat.data.room.entity.encodeOptions
import com.ink.chat.data.room.entity.toDomain
import com.ink.chat.domain.model.StudyCard
import com.ink.chat.domain.model.StudyQuestion
import com.ink.chat.domain.model.StudyRecord
import com.ink.chat.domain.model.StudySummary
import com.ink.chat.ui.study.StudyClassifier
import com.ink.chat.util.SafeRegex
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/**
 * 错题本数据流（M6.0「学堂」）。
 *
 * 核心行为：
 * - [saveCard] 按「题干 + 选项」指纹去重，重复收藏只刷新解析 / 标签，不复制题目；
 * - [recordWrong] 写一条流水 + 题目 wrong_count / last_wrong_at 自增；
 * - [summary] 本地聚合出复盘所需的各项统计（学科、知识点、错因、近 7 天趋势）；
 * - [buildReviewDigest] 拼一份错题清单，交给模型做「整理总结」。
 */
class StudyRepository(private val dao: StudyDao) {

    fun questions(): Flow<List<StudyQuestion>> =
        dao.allQuestions().map { list -> list.map { it.toDomain() } }

    fun questionsOfSubject(subject: String): Flow<List<StudyQuestion>> =
        dao.questionsOfSubject(subject).map { list -> list.map { it.toDomain() } }

    fun activeQuestions(): Flow<List<StudyQuestion>> =
        dao.activeQuestions().map { list -> list.map { it.toDomain() } }

    fun recordsOf(questionId: Long): Flow<List<StudyRecord>> =
        dao.recordsOf(questionId).map { list -> list.map { it.toDomain() } }

    suspend fun subjects(): List<String> = dao.subjects()

    suspend fun question(id: Long): StudyQuestion? = dao.questionById(id)?.toDomain()

    suspend fun activeCount(): Int = dao.activeCount()

    suspend fun count(): Int = dao.count()

    /**
     * 收藏一道题（错题本入口）。
     * @return 题目 id（已存在则返回既有 id）
     */
    suspend fun saveCard(
        card: StudyCard,
        conversationId: Long? = null,
        messageId: Long? = null,
    ): Long {
        val now = System.currentTimeMillis()
        val fp = fingerprintOf(card)
        val existing = dao.questionByFingerprint(fp)
        if (existing != null) {
            // 已存在：补齐解析 / 标签 / 答案（模型重答可能更完整），不动错误计数
            val merged = existing.copy(
                answer = existing.answer ?: card.answer,
                explanation = existing.explanation ?: card.explanation,
                tags = (existing.tags ?: emptyList()).ifEmpty { card.tags }.ifEmpty { StudyClassifier.inferTags(card.stem) },
                difficulty = existing.difficulty ?: card.difficulty,
                passage = existing.passage ?: card.passage,
                updatedAt = now,
            )
            dao.updateQuestion(merged)
            return existing.id
        }
        val tags = card.tags.ifEmpty { StudyClassifier.inferTags(card.stem + " " + card.options.joinToString(" ") { it.text }) }
        return dao.insertQuestion(
            StudyQuestionEntity(
                fingerprint = fp,
                subject = card.subject,
                stem = card.stem,
                passage = card.passage,
                optionsJson = encodeOptions(card.options),
                answer = card.answer,
                explanation = card.explanation,
                tags = tags,
                difficulty = card.difficulty,
                wrongCount = 0,
                lastWrongAt = null,
                mastered = 0,
                sourceConversationId = conversationId,
                sourceMessageId = messageId,
                createdAt = now,
                updatedAt = now,
            )
        )
    }

    /** 记录一次做错（题目不存在则先收藏） */
    suspend fun recordWrong(
        card: StudyCard,
        chosen: String?,
        reason: String? = null,
        note: String? = null,
        conversationId: Long? = null,
        messageId: Long? = null,
    ): Long {
        val qid = saveCard(card, conversationId, messageId)
        val now = System.currentTimeMillis()
        dao.markWrong(qid, now)
        dao.insertRecord(
            StudyRecordEntity(
                questionId = qid,
                chosen = chosen,
                correct = card.answer,
                reason = reason,
                note = note,
                createdAt = now,
            )
        )
        return qid
    }

    /** 对已有题目补记一次做错 */
    suspend fun recordWrongAgain(questionId: Long, chosen: String?, reason: String?, note: String? = null) {
        val now = System.currentTimeMillis()
        dao.markWrong(questionId, now)
        val q = dao.questionById(questionId)
        dao.insertRecord(
            StudyRecordEntity(
                questionId = questionId,
                chosen = chosen,
                correct = q?.answer,
                reason = reason,
                note = note,
                createdAt = now,
            )
        )
    }

    /** 给最近一次做错补充错因（题卡上点错因标签时用，避免重复记一条） */
    suspend fun annotateReason(card: StudyCard, reason: String) {
        val qid = dao.questionByFingerprint(fingerprintOf(card))?.id ?: return
        dao.updateLatestReason(qid, reason)
    }

    suspend fun annotateReasonById(questionId: Long, reason: String) {
        dao.updateLatestReason(questionId, reason)
    }

    /** 掌握状态切换 */
    suspend fun setMastered(id: Long, mastered: Boolean) {
        dao.setMastered(id, if (mastered) 1 else 0, System.currentTimeMillis())
    }

    /** 删除题目及其流水 */
    suspend fun delete(id: Long) {
        dao.deleteRecordsOf(id)
        dao.deleteQuestion(id)
    }

    /** 批量删除（管理模式下「删除所选」；逐条删，流水一并清掉） */
    suspend fun deleteMany(ids: Collection<Long>): Int {
        var n = 0
        ids.distinct().forEach { id ->
            runCatching {
                dao.deleteRecordsOf(id)
                dao.deleteQuestion(id)
            }.onSuccess { n++ }
        }
        return n
    }

    /** 全部错题快照（导出 / 内存筛选用；非 Flow） */
    suspend fun snapshot(): List<StudyQuestion> = dao.snapshotQuestions().map { it.toDomain() }

    /** 全部错题流水（since = 0 即全量），按题目分组供导出与错因筛选 */
    suspend fun allRecords(): List<StudyRecord> =
        dao.recordsSince(0L).map { it.toDomain() }

    /** 错题流水按题分组 */
    suspend fun recordsByQuestion(): Map<Long, List<StudyRecord>> =
        allRecords().groupBy { it.questionId }

    // —— 聚合统计 ——

    /** 整理总结用的本地统计（不含 AI 调用，瞬时完成） */
    suspend fun summary(): StudySummary {
        val all = dao.snapshotQuestions().map { it.toDomain() }
        if (all.isEmpty()) return StudySummary()
        val now = System.currentTimeMillis()
        val dayStart = startOfDay(now)
        val weekStart = dayStart - 6L * DAY_MS

        val bySubject = all.groupingBy { it.subject }.eachCount()
            .entries.sortedByDescending { it.value }.map { it.key to it.value }
        val tagCounts = mutableMapOf<String, Int>()
        all.forEach { q ->
            (q.tags.ifEmpty { StudyClassifier.inferTags(q.stem) }).forEach { t ->
                tagCounts[t] = (tagCounts[t] ?: 0) + 1
            }
        }
        val byTag = tagCounts.entries.sortedByDescending { it.value }.take(8).map { it.key to it.value }

        val recentRecords = runCatching { dao.recordsSince(weekStart) }.getOrDefault(emptyList())
        val byReason = recentRecords.groupingBy { it.reason ?: "未标注" }.eachCount()
            .entries.sortedByDescending { it.value }.map { it.key to it.value }

        // 近 7 天趋势：按天归桶
        val fmt = SimpleDateFormat("M/d", Locale.getDefault())
        val trend = (0..6).map { offset ->
            val dayStartMs = dayStart - (6 - offset) * DAY_MS
            val next = dayStartMs + DAY_MS
            val n = recentRecords.count { it.createdAt in dayStartMs until next }
            fmt.format(Date(dayStartMs)) to n
        }

        val needReview = all.filter { !it.mastered }
            .sortedWith(compareByDescending<StudyQuestion> { it.wrongCount }.thenByDescending { it.lastWrongAt })
            .take(5)

        return StudySummary(
            total = all.size,
            mastered = all.count { it.mastered },
            wrongToday = all.count { (it.lastWrongAt ?: 0) >= dayStart },
            wrongWeek = all.count { (it.lastWrongAt ?: 0) >= weekStart },
            bySubject = bySubject,
            byTag = byTag,
            byReason = byReason,
            trend = trend,
            needReview = needReview,
        )
    }

    /**
     * 复盘清单（交给模型做「整理总结」的输入）。
     * 只带必要信息：学科 / 知识点 / 题干摘要 / 错误次数，控制 token。
     */
    suspend fun buildReviewDigest(limit: Int = 12): String {
        val all = dao.snapshotQuestions().map { it.toDomain() }.filter { !it.mastered }
        if (all.isEmpty()) return ""
        return buildString {
            append("以下是我最近的错题清单（按错误次数排序）：\n\n")
            all.take(limit).forEachIndexed { i, q ->
                append("${i + 1}. [${q.subject}｜${q.tags.joinToString("·").ifEmpty { "未标注" }}] ")
                append(q.stem.replace('\n', ' ').take(120))
                append("（错 ${q.wrongCount} 次")
                q.lastWrongAt?.let { append("，最近 ${SimpleDateFormat("M月d日", Locale.getDefault()).format(Date(it))}") }
                append("）\n")
            }
        }
    }

    companion object {
        private const val DAY_MS = 24L * 60 * 60 * 1000

        fun fingerprintOf(card: StudyCard): String {
            val raw = card.stem.trim().replace(SafeRegex.of("\\s+"), " ") +
                card.options.joinToString("|") { it.label + "." + it.text.trim() }
            return raw.take(900)
        }

        fun startOfDay(ts: Long): Long {
            val c = Calendar.getInstance()
            c.timeInMillis = ts
            c.set(Calendar.HOUR_OF_DAY, 0)
            c.set(Calendar.MINUTE, 0)
            c.set(Calendar.SECOND, 0)
            c.set(Calendar.MILLISECOND, 0)
            return c.timeInMillis
        }
    }
}
