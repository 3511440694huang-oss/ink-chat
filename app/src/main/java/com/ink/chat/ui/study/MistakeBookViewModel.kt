package com.ink.chat.ui.study

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.ink.chat.data.repo.ChatRepository
import com.ink.chat.data.repo.SettingsRepository
import com.ink.chat.data.repo.StudyRepository
import com.ink.chat.domain.model.StudyQuestion
import com.ink.chat.domain.model.StudyReason
import com.ink.chat.domain.model.StudyRecord
import com.ink.chat.domain.model.StudySummary
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 错题本 ViewModel（M6.0；0.9.4 补「筛选 / 批量 / 导出 / 复盘留档」）。
 *
 * 数据全部来自本地 Room：列表 / 筛选 / 统计即时可用，离线也能整理。
 * 「整理总结」是唯一联网动作：把错题清单交给模型生成复盘计划；结果自动留档，可回看。
 */
@OptIn(ExperimentalCoroutinesApi::class)
class MistakeBookViewModel(
    private val studyRepo: StudyRepository,
    private val chatRepo: ChatRepository,
    private val settingsRepo: SettingsRepository,
) : ViewModel() {

    enum class StatusFilter(val label: String) {
        ALL("全部"),
        ACTIVE("待复习"),
        MASTERED("已掌握"),
    }

    /**
     * 筛选条件。四维可叠加：学科 / 掌握状态 / 最近错因 / 时间范围。
     * 空值表示不限；[describe] 用于列表抬头与导出抬头，保证「看到的」和「导出的」一致。
     */
    data class Filter(
        val subject: String? = null,
        val status: StatusFilter = StatusFilter.ALL,
        val reason: String? = null,
        val sinceDays: Int? = null,
    ) {
        val isDefault: Boolean
            get() = subject == null && status == StatusFilter.ALL && reason == null && sinceDays == null

        fun describe(): String {
            if (isDefault) return "全部错题"
            val parts = mutableListOf<String>()
            subject?.let { parts += "学科 $it" }
            if (status != StatusFilter.ALL) parts += status.label
            reason?.let { parts += "错因 $it" }
            sinceDays?.let { parts += "近 $it 天" }
            return parts.joinToString(" · ")
        }
    }

    /** 复盘正文（内存展示用）；[archivedId] 非空表示来自留档 */
    data class ReviewText(val text: String, val title: String, val archivedId: String? = null)

    private val _filter = MutableStateFlow(Filter())
    val filter: StateFlow<Filter> = _filter.asStateFlow()

    /** Room 的原始全量错题（筛选在内存做，切换条件零查询） */
    private val allQuestions: StateFlow<List<StudyQuestion>> = studyRepo.questions()
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    /** 错题流水（按题分组）——错因筛选与导出都用它；列表变动后刷新 */
    private val recordsByQuestion = MutableStateFlow<Map<Long, List<StudyRecord>>>(emptyMap())

    val questions: StateFlow<List<StudyQuestion>> =
        combine(allQuestions, _filter, recordsByQuestion) { list, f, records ->
            applyFilter(list, f, records)
        }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    /** 三个状态各有多少（chips 上的计数，跟随当前其它筛选条件） */
    val statusCounts: StateFlow<Map<StatusFilter, Int>> =
        combine(allQuestions, _filter, recordsByQuestion) { list, f, records ->
            val base = applyFilter(list, f.copy(status = StatusFilter.ALL), records)
            mapOf(
                StatusFilter.ALL to base.size,
                StatusFilter.ACTIVE to base.count { !it.mastered },
                StatusFilter.MASTERED to base.count { it.mastered },
            )
        }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyMap())

    private val _subjects = MutableStateFlow<List<String>>(emptyList())
    val subjects: StateFlow<List<String>> = _subjects.asStateFlow()

    private val _summary = MutableStateFlow(StudySummary())
    val summary: StateFlow<StudySummary> = _summary.asStateFlow()

    private val _detail = MutableStateFlow<StudyQuestion?>(null)
    val detail: StateFlow<StudyQuestion?> = _detail.asStateFlow()

    private val _records = MutableStateFlow<List<StudyRecord>>(emptyList())
    val records: StateFlow<List<StudyRecord>> = _records.asStateFlow()

    private val _review = MutableStateFlow<ReviewText?>(null)
    val review: StateFlow<ReviewText?> = _review.asStateFlow()

    private val _generating = MutableStateFlow(false)
    val generating: StateFlow<Boolean> = _generating

    private val _notice = MutableStateFlow<String?>(null)
    val notice: StateFlow<String?> = _notice.asStateFlow()

    // —— 批量管理 ——
    private val _manage = MutableStateFlow(false)
    val manage: StateFlow<Boolean> = _manage.asStateFlow()

    private val _selected = MutableStateFlow<Set<Long>>(emptySet())
    val selected: StateFlow<Set<Long>> = _selected.asStateFlow()

    private val _exporting = MutableStateFlow(false)
    val exporting: StateFlow<Boolean> = _exporting

    // —— 复盘留档 ——
    private val _archive = MutableStateFlow<List<ReviewArchive.Entry>>(emptyList())
    val archive: StateFlow<List<ReviewArchive.Entry>> = _archive.asStateFlow()

    /** 复盘历史列表是否展开（false = 正常错题列表） */
    private val _archiveOpen = MutableStateFlow(false)
    val archiveOpen: StateFlow<Boolean> = _archiveOpen.asStateFlow()

    private var recordJob: Job? = null

    init {
        refreshSummary()
        refreshSubjects()
        refreshRecords()
        viewModelScope.launch {
            // 列表变动（收藏 / 删除 / 掌握）后同步统计、学科清单与流水
            allQuestions.collect {
                refreshSummary()
                refreshSubjects()
                refreshRecords()
                // 已删除的题目从选择集里剔除，避免「已选 N 项」与实际不符
                val alive = it.map { q -> q.id }.toSet()
                if (_selected.value.any { id -> id !in alive }) {
                    _selected.value = _selected.value.filter { id -> id in alive }.toSet()
                }
            }
        }
        _archive.value = ReviewArchive.list()
    }

    // —— 筛选 ——

    fun setSubject(subject: String?) {
        _filter.value = _filter.value.copy(subject = subject)
    }

    fun setStatus(status: StatusFilter) {
        _filter.value = _filter.value.copy(status = status)
    }

    fun setReason(reason: String?) {
        _filter.value = _filter.value.copy(reason = reason)
    }

    fun setSinceDays(days: Int?) {
        _filter.value = _filter.value.copy(sinceDays = days)
    }

    fun clearFilter() {
        _filter.value = Filter()
    }

    private fun applyFilter(
        list: List<StudyQuestion>,
        f: Filter,
        records: Map<Long, List<StudyRecord>>,
    ): List<StudyQuestion> {
        if (f.isDefault) return list
        val since = f.sinceDays?.let {
            System.currentTimeMillis() - it * 24L * 60 * 60 * 1000
        }
        return list.filter { q ->
            (f.subject == null || q.subject == f.subject) &&
                when (f.status) {
                    StatusFilter.ALL -> true
                    StatusFilter.ACTIVE -> !q.mastered
                    StatusFilter.MASTERED -> q.mastered
                } &&
                (since == null || (q.lastWrongAt ?: 0L) >= since) &&
                (f.reason == null || latestReasonOf(q, records) == f.reason)
        }
    }

    /** 最近一次做错的错因（没有流水时看题干标签兜底为空） */
    private fun latestReasonOf(q: StudyQuestion, records: Map<Long, List<StudyRecord>>): String? =
        records[q.id]?.firstOrNull()?.reason

    private fun refreshSubjects() {
        viewModelScope.launch {
            _subjects.value = runCatching { studyRepo.subjects() }.getOrDefault(emptyList())
        }
    }

    private fun refreshSummary() {
        viewModelScope.launch {
            _summary.value = runCatching { studyRepo.summary() }.getOrElse { StudySummary() }
        }
    }

    private fun refreshRecords() {
        viewModelScope.launch {
            recordsByQuestion.value = runCatching { studyRepo.recordsByQuestion() }
                .getOrDefault(emptyMap())
        }
    }

    // —— 详情 ——

    fun open(question: StudyQuestion) {
        _detail.value = question
        recordJob?.cancel()
        recordJob = viewModelScope.launch {
            studyRepo.recordsOf(question.id).collect { _records.value = it }
        }
    }

    fun closeDetail() {
        recordJob?.cancel()
        recordJob = null
        _detail.value = null
        _records.value = emptyList()
    }

    fun setMastered(question: StudyQuestion, mastered: Boolean) {
        viewModelScope.launch {
            studyRepo.setMastered(question.id, mastered)
            _detail.value = question.copy(mastered = mastered)
            refreshSummary()
            _notice.value = if (mastered) "已标记为掌握。" else "已重新放回待复习。"
        }
    }

    fun delete(question: StudyQuestion) {
        viewModelScope.launch {
            studyRepo.delete(question.id)
            closeDetail()
            refreshSummary()
            refreshSubjects()
            _notice.value = "已删除。"
        }
    }

    /** 补记某次做错的错因（详情页点错因标签） */
    fun annotate(questionId: Long, reason: String) {
        viewModelScope.launch {
            studyRepo.annotateReasonById(questionId, reason)
            refreshRecords()
            _notice.value = "错因已记录：$reason"
        }
    }

    // —— 批量管理 ——

    fun enterManage() {
        _selected.value = emptySet()
        _manage.value = true
    }

    fun exitManage() {
        _manage.value = false
        _selected.value = emptySet()
    }

    fun toggleSelect(id: Long) {
        _selected.value = if (id in _selected.value) _selected.value - id else _selected.value + id
    }

    /** 全选 / 清空（作用于当前筛选后的列表） */
    fun toggleSelectAll(list: List<StudyQuestion>) {
        val ids = list.map { it.id }.toSet()
        _selected.value = if (ids.isNotEmpty() && _selected.value.containsAll(ids)) emptySet() else ids
    }

    fun deleteSelected() {
        val ids = _selected.value
        if (ids.isEmpty()) return
        viewModelScope.launch {
            val n = studyRepo.deleteMany(ids)
            _selected.value = emptySet()
            _manage.value = false
            refreshSummary()
            refreshSubjects()
            refreshRecords()
            _notice.value = "已删除 $n 道错题。"
        }
    }

    /** 标记所选为已掌握（批量） */
    fun masterSelected() {
        val ids = _selected.value
        if (ids.isEmpty()) return
        viewModelScope.launch {
            ids.forEach { runCatching { studyRepo.setMastered(it, true) } }
            _selected.value = emptySet()
            _manage.value = false
            refreshSummary()
            _notice.value = "已标记 ${ids.size} 题为掌握。"
        }
    }

    // —— 导出 ——

    /**
     * 导出当前筛选结果到系统「下载」目录。
     * 成功提示带落点（下载/ink-chat/…），失败给原因（空间不足 / 写入被拒绝）。
     */
    fun export(context: Context, format: StudyExporter.Format) {
        if (_exporting.value) return
        viewModelScope.launch {
            _exporting.value = true
            try {
                val list = questions.value
                if (list.isEmpty()) {
                    _notice.value = "当前没有可导出的错题。"
                    return@launch
                }
                val records = runCatching { studyRepo.recordsByQuestion() }.getOrDefault(emptyMap())
                val desc = _filter.value.describe()
                val content = when (format) {
                    StudyExporter.Format.MARKDOWN -> StudyExporter.buildMarkdown(list, records, desc)
                    StudyExporter.Format.JSON -> StudyExporter.buildJson(list, records, desc)
                }
                val fileName = StudyExporter.fileName(format)
                val r = withContext(Dispatchers.IO) {
                    StudyExporter.save(context.applicationContext, format, content, fileName)
                }
                _notice.value = when (r) {
                    is StudyExporter.Saved.Ok -> "已导出 ${list.size} 题：" + r.location + "。"
                    is StudyExporter.Saved.Failed -> "导出失败：" + r.reason
                }
            } finally {
                _exporting.value = false
            }
        }
    }

    /** 导出所选（管理模式下） */
    fun exportSelected(context: Context, format: StudyExporter.Format) {
        val ids = _selected.value
        if (ids.isEmpty()) {
            _notice.value = "先勾选要导出的错题。"
            return
        }
        if (_exporting.value) return
        viewModelScope.launch {
            _exporting.value = true
            try {
                val list = questions.value.filter { it.id in ids }
                val records = runCatching { studyRepo.recordsByQuestion() }.getOrDefault(emptyMap())
                val desc = "所选 ${list.size} 题"
                val content = when (format) {
                    StudyExporter.Format.MARKDOWN -> StudyExporter.buildMarkdown(list, records, desc)
                    StudyExporter.Format.JSON -> StudyExporter.buildJson(list, records, desc)
                }
                val r = withContext(Dispatchers.IO) {
                    StudyExporter.save(context.applicationContext, format, content, StudyExporter.fileName(format))
                }
                _notice.value = when (r) {
                    is StudyExporter.Saved.Ok -> "已导出 ${list.size} 题：" + r.location + "。"
                    is StudyExporter.Saved.Failed -> "导出失败：" + r.reason
                }
            } finally {
                _exporting.value = false
            }
        }
    }

    // —— 复盘 & 留档 ——

    /** 生成复盘：本地统计 + 模型总结（唯一联网动作）；成功后自动留档 */
    fun generateReview() {
        if (_generating.value) return
        if (allQuestions.value.isEmpty()) {
            _notice.value = "错题本还是空的，先做几道题吧。"
            return
        }
        viewModelScope.launch {
            _generating.value = true
            try {
                val digest = studyRepo.buildReviewDigest()
                if (digest.isBlank()) {
                    _notice.value = "待复习的错题是空的，先做几道题吧。"
                    return@launch
                }
                val text = chatRepo.generateStudyReview(digest)
                if (text == null) {
                    _notice.value = "复盘生成失败（检查网络或 API Key）。"
                } else {
                    val entry = ReviewArchive.save(text)
                    _review.value = ReviewText(
                        text = text,
                        title = entry?.title ?: "复盘总结",
                        archivedId = entry?.id,
                    )
                    refreshArchive()
                    settingsRepo.markReviewed()
                    _notice.value = if (entry != null) "复盘已生成，并留档到本地。" else "复盘已生成（留档失败）。"
                }
            } finally {
                _generating.value = false
            }
        }
    }

    fun closeReview() {
        _review.value = null
    }

    /** 打开历史复盘 */
    fun openArchived(entry: ReviewArchive.Entry) {
        val text = ReviewArchive.read(entry.id)
        if (text == null) {
            _notice.value = "这条复盘读不出来了（文件可能已删除）。"
            refreshArchive()
            return
        }
        _review.value = ReviewText(text = text, title = entry.title, archivedId = entry.id)
    }

    fun deleteArchived(entry: ReviewArchive.Entry) {
        val ok = ReviewArchive.delete(entry.id)
        refreshArchive()
        _notice.value = if (ok) "已删除这条复盘。" else "删除失败。"
    }

    fun refreshArchive() {
        _archive.value = ReviewArchive.list()
    }

    fun openArchiveList() {
        refreshArchive()
        _archiveOpen.value = true
    }

    fun closeArchiveList() {
        _archiveOpen.value = false
    }

    /** 需要提示时调用（如导出前没选、读档失败） */
    fun dismissNotice() {
        _notice.value = null
    }

    /** 错因候选（筛选面板与详情页共用） */
    fun reasons(): List<String> = StudyReason.all
}
