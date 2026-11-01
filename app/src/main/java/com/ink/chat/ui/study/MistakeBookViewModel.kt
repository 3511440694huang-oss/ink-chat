package com.ink.chat.ui.study

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.ink.chat.data.repo.ChatRepository
import com.ink.chat.data.repo.SettingsRepository
import com.ink.chat.data.repo.StudyRepository
import com.ink.chat.domain.model.StudyQuestion
import com.ink.chat.domain.model.StudyRecord
import com.ink.chat.domain.model.StudySummary
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/**
 * 错题本 ViewModel（M6.0）。
 *
 * 数据全部来自本地 Room：列表 / 筛选 / 统计即时可用，离线也能整理。
 * 「整理总结」是唯一联网动作：把错题清单交给模型生成复盘计划。
 */
@OptIn(ExperimentalCoroutinesApi::class)
class MistakeBookViewModel(
    private val studyRepo: StudyRepository,
    private val chatRepo: ChatRepository,
    private val settingsRepo: SettingsRepository,
) : ViewModel() {

    /** null = 全部学科 */
    private val filter = MutableStateFlow<String?>(null)
    val subjectFilter: StateFlow<String?> = filter.asStateFlow()

    private val _subjects = MutableStateFlow<List<String>>(emptyList())
    val subjects: StateFlow<List<String>> = _subjects.asStateFlow()

    val questions: StateFlow<List<StudyQuestion>> = filter
        .flatMapLatest { s ->
            if (s == null) studyRepo.questions() else studyRepo.questionsOfSubject(s)
        }
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    private val _summary = MutableStateFlow(StudySummary())
    val summary: StateFlow<StudySummary> = _summary.asStateFlow()

    private val _detail = MutableStateFlow<StudyQuestion?>(null)
    val detail: StateFlow<StudyQuestion?> = _detail.asStateFlow()

    private val _records = MutableStateFlow<List<StudyRecord>>(emptyList())
    val records: StateFlow<List<StudyRecord>> = _records.asStateFlow()

    private val _review = MutableStateFlow<String?>(null)
    val review: StateFlow<String?> = _review.asStateFlow()

    private val _generating = MutableStateFlow(false)
    val generating: StateFlow<Boolean> = _generating

    private val _notice = MutableStateFlow<String?>(null)
    val notice: StateFlow<String?> = _notice.asStateFlow()

    private var recordJob: Job? = null

    init {
        refreshSummary()
        refreshSubjects()
        viewModelScope.launch {
            // 列表变动（收藏 / 删除 / 掌握）后同步统计与学科清单
            questions.collect {
                refreshSummary()
                refreshSubjects()
            }
        }
    }

    fun setFilter(subject: String?) {
        filter.value = subject
    }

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

    /** 打开详情：题目 + 该题的错题流水 */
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
            _notice.value = "错因已记录：$reason"
        }
    }

    /** 生成复盘：本地统计 + 模型总结（唯一联网动作） */
    fun generateReview() {
        if (_generating.value) return
        viewModelScope.launch {
            _generating.value = true
            try {
                val digest = studyRepo.buildReviewDigest()
                if (digest.isBlank()) {
                    _notice.value = "错题本还是空的，先做几道题吧。"
                    return@launch
                }
                val text = chatRepo.generateStudyReview(digest)
                if (text == null) {
                    _notice.value = "复盘生成失败（检查网络或 API Key）。"
                } else {
                    _review.value = text
                    settingsRepo.markReviewed()
                }
            } finally {
                _generating.value = false
            }
        }
    }

    fun closeReview() {
        _review.value = null
    }

    fun dismissNotice() {
        _notice.value = null
    }
}
