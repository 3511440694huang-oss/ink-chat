package com.ink.chat.ui.chat

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.ink.chat.data.datastore.AppSettings
import com.ink.chat.data.repo.ChatRepository
import com.ink.chat.data.repo.ConversationHolder
import com.ink.chat.data.repo.SettingsRepository
import com.ink.chat.data.repo.StudyRepository
import com.ink.chat.data.repo.TextFileManager
import com.ink.chat.data.repo.UploadManager
import com.ink.chat.domain.model.ConversationUsage
import com.ink.chat.domain.model.ErrorAction
import com.ink.chat.domain.model.GenerationStage
import com.ink.chat.domain.model.Message
import com.ink.chat.domain.model.MessageRole
import com.ink.chat.domain.model.MessageStatus
import com.ink.chat.domain.model.OutgoingAttachment
import com.ink.chat.domain.model.OutgoingTextFile
import com.ink.chat.domain.model.SendOutcome
import com.ink.chat.domain.model.StudyCard
import com.ink.chat.domain.model.StudyMode
import com.ink.chat.domain.model.ThinkLevel
import com.ink.chat.network.GenerationTracker
import com.ink.chat.network.StreamPhase
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/**
 * 对话页 ViewModel（M3：多会话——观察共享的 [ConversationHolder] 自动切换数据流）。
 * 消息列表直接观察 Room（单一真相源）；发送结果按 §3.5 文案库转内联提示。
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ChatViewModel(
    private val chatRepo: ChatRepository,
    private val settingsRepo: SettingsRepository,
    private val holder: ConversationHolder,
    private val uploader: UploadManager,
    private val fileReader: TextFileManager,
    private val studyRepo: StudyRepository,
) : ViewModel() {

    /** 当前会话（列表页切换会话 / 新建时由 holder 驱动；null = 尚未挂载） */
    val conversationId: StateFlow<Long?> = holder.current

    /** 待处理的消息跳转（列表页「跳到…」设置；对话页滚动后消费） */
    val pendingJump: StateFlow<Long?> = holder.pendingJump

    val messages: StateFlow<List<Message>> = holder.current
        .flatMapLatest { id ->
            if (id == null) flowOf(emptyList()) else chatRepo.messagesOf(id)
        }
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    /** 本次对话用量汇总（token / 缓存命中率 / 花费；随成功轮次实时刷新） */
    val usage: StateFlow<ConversationUsage?> = holder.current
        .flatMapLatest { id ->
            if (id == null) flowOf(null) else chatRepo.usageOf(id)
        }
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    val settings: StateFlow<AppSettings> = settingsRepo.settings
        .stateIn(viewModelScope, SharingStarted.Eagerly, AppSettings())

    /** 当前学习场景（M6.0；持久化在设置里，跨会话保留） */
    val studyMode: StateFlow<StudyMode> = settingsRepo.settings
        .map { StudyMode.ofId(it.studyMode) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, StudyMode.OFF)

    /** 错题本题目数（对话页 chip 上显示；随收藏动作刷新） */
    private val _wrongBookCount = MutableStateFlow(0)
    val wrongBookCount: StateFlow<Int> = _wrongBookCount

    data class Notice(
        val text: String,
        val isError: Boolean = false,
        val action: ErrorAction = ErrorAction.NONE,
    )

    /** 已就绪的待发图片（M5：file_id + 显示文件名） */
    data class UploadedImage(val fileId: String, val fileName: String)

    private val _sending = MutableStateFlow(false)
    val sending: StateFlow<Boolean> = _sending

    // —— 图片上传（M5 §2.1 C2）——
    private val _uploadingImage = MutableStateFlow(false)
    val uploadingImage: StateFlow<Boolean> = _uploadingImage

    private val _pendingImage = MutableStateFlow<UploadedImage?>(null)
    val pendingImage: StateFlow<UploadedImage?> = _pendingImage

    // —— 文件上传（M5.5：纯文本文件本地解析）——
    /** 已解析的待发文件（truncated = 超过 256KB 被截断） */
    data class AttachedFile(val fileName: String, val content: String, val truncated: Boolean)

    private val _uploadingFile = MutableStateFlow(false)
    val uploadingFile: StateFlow<Boolean> = _uploadingFile

    private val _pendingFile = MutableStateFlow<AttachedFile?>(null)
    val pendingFile: StateFlow<AttachedFile?> = _pendingFile

    // —— 模板短语（M5 §2.1 A13）——
    val phrases: StateFlow<List<String>> = settingsRepo.phrasesFlow()
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    private val _notice = MutableStateFlow<Notice?>(null)
    val notice: StateFlow<Notice?> = _notice

    /** 当前生成任务（发送/重试共用）；点「停止」时取消它（§2.1 A4） */
    private var sendJob: Job? = null

    /** 孤儿收敛中的 id（防重入：reclaim 本身会触发 messages 再发一次） */
    private val reclaiming = mutableSetOf<Long>()

    /**
     * 生成阶段流（按回答 id 索引；M6.2）。
     * UI 用它把「正在思考…」拆成「连接中 / 等待回答 / 接收中」，让用户知道该等还是该停。
     */
    val stages: StateFlow<Map<Long, GenerationStage>> = GenerationTracker.states
        .map { snapshot -> snapshot.mapValues { (_, v) -> v.phase.toStage() } }
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyMap())

    init {
        viewModelScope.launch {
            // 已有槽位（列表页切换/新建过）则沿用；否则取最近会话或新建
            if (holder.current.value == null) {
                holder.current.value = chatRepo.ensureConversation()
            }
            refreshWrongBookCount()
            // 注：旧的「启动清扫」把全库悬挂 sending 一律改成 canceled，文案是「已中止」，
            // 用户看不出是「上次生成被系统打断」。现在改由下面的登记表收敛统一处理为
            // failed +「上次生成中断，可重试。」，语义更准，且不影响其他会话（打开时才收敛）。
        }
        // M6.2 孤儿收敛：列表里出现「sending 但进程内没有活动任务」的行，立刻收敛为 failed，
        // 用户马上能点「重试」——这是「一直显示已思考 N 秒」的根治手段。
        viewModelScope.launch {
            messages.collect { list ->
                list.forEach { m ->
                    if (m.role != MessageRole.ASSISTANT || m.status != MessageStatus.SENDING) return@forEach
                    if (GenerationTracker.isActive(m.id) || m.id in reclaiming) return@forEach
                    reclaiming += m.id
                    try {
                        chatRepo.reclaimOrphanSending(m.id)
                    } catch (t: Throwable) {
                        // 收敛失败不能影响界面：下一轮列表刷新会再试
                    } finally {
                        reclaiming -= m.id
                    }
                }
            }
        }
    }

    private fun StreamPhase.toStage(): GenerationStage = when (this) {
        StreamPhase.CONNECTING -> GenerationStage.CONNECTING
        StreamPhase.WAITING_FIRST -> GenerationStage.WAITING_FIRST
        StreamPhase.STREAMING -> GenerationStage.STREAMING
    }

    /** 对话页完成目标消息跳转后调用（清除待处理标记） */
    fun consumeJump() {
        holder.pendingJump.value = null
    }

    /** 顶栏「新对话」：空闲会话复用，否则新建（与列表页 + 同口径）；已在空会话时给出反馈 */
    fun newConversation() {
        viewModelScope.launch {
            val target = chatRepo.findBlankOrCreate()
            if (holder.current.value == target) {
                _notice.value = Notice("已在新对话中。")
            } else {
                holder.current.value = target
            }
        }
    }

    /** 发送一条消息（M5：可选携带已上传图片；M5.5：可选携带文本文件；空文本 + 附件允许发送） */
    fun send(text: String) {
        val t = text.trim()
        val img = _pendingImage.value
        val file = _pendingFile.value
        if ((t.isEmpty() && img == null && file == null) || _sending.value) return
        if (_uploadingImage.value) {
            _notice.value = Notice("图片正在上传，请稍候。")
            return
        }
        if (_uploadingFile.value) {
            _notice.value = Notice("文件正在读取，请稍候。")
            return
        }
        // 附件随发送动作消费（失败可经「重新生成」重发原图 / 原文）
        _pendingImage.value = null
        _pendingFile.value = null
        startGeneration {
            val id = holder.current.filterNotNull().first()
            val att = img?.let { listOf(OutgoingAttachment(it.fileId, it.fileName)) } ?: emptyList()
            val files = file?.let { listOf(OutgoingTextFile(it.fileName, it.content)) } ?: emptyList()
            chatRepo.send(
                id, t, att, files,
                extraSystemPrompt = studyMode.value.prompt.ifBlank { null },
                visionModel = pickVisionModel(),
            )
        }
    }

    /** 选择图片 → 预校验 → 上传（§2.1 C2）；结果按 §3.5 文案转内联提示 */
    fun attachImage(uri: Uri) {
        if (_uploadingImage.value) return
        viewModelScope.launch {
            _uploadingImage.value = true
            when (val r = uploader.upload(uri)) {
                is UploadManager.Result.Ok -> _pendingImage.value = UploadedImage(r.fileId, r.fileName)
                UploadManager.Result.TooBig ->
                    _notice.value = Notice("图片超过 64MB 上限，未上传。", isError = true)
                UploadManager.Result.Unsupported ->
                    _notice.value = Notice("不支持的图片格式（支持 JPEG / PNG / GIF / WebP）。", isError = true)
                UploadManager.Result.NoApiKey ->
                    _notice.value = Notice("请先在设置里填写 API Key。", action = ErrorAction.GO_SETTINGS)
                UploadManager.Result.Failed ->
                    _notice.value = Notice("图片上传失败，请重试。", isError = true)
            }
            _uploadingImage.value = false
        }
    }

    /** 移除待发送图片（已上传服务端的文件不回收——服务端 30 天自动过期） */
    fun clearPendingImage() {
        _pendingImage.value = null
    }

    /** 选择文件 → 本地解析（纯文本）→ 待发（M5.5）；结果按文案转内联提示 */
    fun attachFile(uri: Uri) {
        if (_uploadingFile.value) return
        viewModelScope.launch {
            _uploadingFile.value = true
            when (val r = fileReader.read(uri)) {
                is TextFileManager.Result.Ok -> {
                    _pendingFile.value = AttachedFile(r.fileName, r.content, r.truncated)
                    if (r.truncated) _notice.value = Notice("文件较大，已截断到 256KB。")
                }
                is TextFileManager.Result.Unsupported ->
                    _notice.value = Notice("暂只支持纯文本文件（txt / md / json / csv / 代码等）。", isError = true)
                TextFileManager.Result.Empty ->
                    _notice.value = Notice("文件是空的。", isError = true)
                TextFileManager.Result.Failed ->
                    _notice.value = Notice("文件读取失败，请重试。", isError = true)
            }
            _uploadingFile.value = false
        }
    }

    /** 移除待发文件 */
    fun clearPendingFile() {
        _pendingFile.value = null
    }

    /** 联网开关（持久设置；输入区 chip 与设置页共用，§2.1 C1/D5） */
    fun toggleWebSearch() {
        viewModelScope.launch {
            settingsRepo.setWebSearch(!settingsRepo.current().webSearch)
        }
    }

    /** 追加 / 删除模板短语（§2.1 A13） */
    fun addPhrase(text: String) {
        viewModelScope.launch { settingsRepo.addPhrase(text) }
    }

    fun removePhrase(index: Int) {
        viewModelScope.launch { settingsRepo.removePhrase(index) }
    }

    /** 停止生成：取消请求；半截内容由 Repository 以 canceled 落库（§2.1 A4） */
    fun stop() {
        // M6.2：任何阶段都能停——取消协程后网络层的 cancelWatcher 立刻打断阻塞 IO
        // （连接中 / 等待首字 / 接收中 / 重试退避都一样），Repository 在 NonCancellable 里落盘半截内容。
        sendJob?.cancel()
        // 兜底：任务已结束但 UI 仍停在「生成中」的极端情况，立即复位，避免发送键再也按不动
        if (sendJob?.isActive != true) _sending.value = false
    }

    /** 重试 / 重新生成（§2.1 A5/A10）：复用目标回答行、原样重发 */
    fun retry(message: Message) {
        if (_sending.value) return
        startGeneration {
            val id = holder.current.filterNotNull().first()
            chatRepo.regenerate(
                id, message.id,
                extraSystemPrompt = studyMode.value.prompt.ifBlank { null },
                visionModel = pickVisionModel(),
            )
        }
    }

    /**
     * 生成任务统一入口（M6.2）：把 `_sending` 与 Job 生命周期绑定。
     *
     * 旧实现只靠 `finally { _sending = false }`：一旦协程被外部因素挂住（连接假死、后台冻结），
     * `finally` 永远不执行，`_sending` 就一直是 true —— 发送键变成「停止」、重试被 return 掉，
     * 只有重启 App 才能恢复（用户实测）。现在额外用 `invokeOnCompletion` 兜住所有结束路径。
     */
    private fun startGeneration(block: suspend () -> SendOutcome) {
        if (_sending.value) return
        _sending.value = true
        val job = viewModelScope.launch {
            try {
                handleOutcome(block())
            } catch (ce: CancellationException) {
                // 用户中止：Repository 已把半截内容落成 canceled，这里不弹错误提示
            } catch (t: Throwable) {
                // 兜底：生成链路以外的异常（数据库、IO 装配等）不能把进程带崩，
                // 统一转成可重试的内联提示（旧版本这里会一路抛到 UncaughtHandler）。
                _notice.value = Notice("请求失败，请重试。", isError = true, action = ErrorAction.RETRY)
            } finally {
                _sending.value = false
            }
        }
        job.invokeOnCompletion {
            _sending.value = false
            if (sendJob === job) sendJob = null
        }
        sendJob = job
    }

    /**
     * 选一个可用的视觉模型（M6.2）。
     * 旧实现写死 `deepseek-flash`，模型改名后带图请求会 400，而界面只提示「请求格式错误」。
     * 现在优先用 /models 缓存里带 vision / vl 的，其次带 flash 的；都没有则返回 null，
     * 由 Repository 走兜底常量（并靠服务端错误详情给出可执行提示）。
     */
    private suspend fun pickVisionModel(): String? = runCatching {
        val models = settingsRepo.cachedModels()
        models.firstOrNull { id ->
            val l = id.lowercase()
            l.contains("vision") || l.contains("-vl") || l.contains("vl-") || l.endsWith("vl")
        } ?: models.firstOrNull { it.contains("flash", ignoreCase = true) }
    }.getOrNull()

    override fun onCleared() {
        // 离开对话页：取消在途生成（Repository 会落成 canceled）并复位发送态，
        // 避免再进来时「停止」按钮点不动或发送被吞。
        sendJob?.cancel()
        _sending.value = false
        super.onCleared()
    }

    /** 单条删除（§2.1 A8） */
    fun deleteMessage(message: Message) {
        viewModelScope.launch { chatRepo.deleteMessage(message.id) }
    }

    private fun handleOutcome(outcome: SendOutcome) {
        when (outcome) {
            SendOutcome.Success, SendOutcome.Canceled -> Unit // 中止无需提示，消息块自带标注
            SendOutcome.NoApiKey -> _notice.value =
                Notice("请先在设置里填写 API Key。", isError = false, action = ErrorAction.GO_SETTINGS)
            is SendOutcome.Failure -> _notice.value =
                Notice(outcome.humanError, isError = true, action = outcome.action)
        }
    }

    fun setThinkLevel(level: ThinkLevel) {
        viewModelScope.launch { settingsRepo.setThinkLevel(level) }
    }

    /** 无 Key 时的引导提示（带「去设置」动作，UI 侧预检调用） */
    fun notifyNoApiKey() {
        _notice.value = Notice("请先在设置里填写 API Key。", isError = false, action = ErrorAction.GO_SETTINGS)
    }

    fun notify(text: String) {
        _notice.value = Notice(text)
    }

    fun dismissNotice() {
        _notice.value = null
    }

    fun thinkLevelOf(s: AppSettings): ThinkLevel = settingsRepo.thinkLevelOf(s)

    // —— 学习模式（M6.0）——

    /** 切换学习场景 */
    fun setStudyMode(mode: StudyMode) {
        viewModelScope.launch { settingsRepo.setStudyMode(mode.id) }
        _notice.value = Notice(
            if (mode == StudyMode.OFF) "已退出学习模式。" else "学习模式：${mode.label} · ${mode.desc}"
        )
    }

    /**
     * 收藏一道题到错题本。
     * @param wrong 是否记为「做错了」（true 会写一条流水 + 错误次数 +1）
     */
    fun saveToWrongBook(
        card: StudyCard,
        wrong: Boolean,
        chosen: String? = null,
        reason: String? = null,
        messageId: Long? = null,
    ) {
        viewModelScope.launch {
            val convId = holder.current.value
            if (wrong && reason != null && chosen != null) {
                // 已经记过一次，这里只补「错在哪一步」，不再新增流水
                studyRepo.annotateReason(card, reason)
            } else if (wrong) {
                studyRepo.recordWrong(card, chosen, reason, null, convId, messageId)
            } else {
                studyRepo.saveCard(card, convId, messageId)
            }
            refreshWrongBookCount()
            _notice.value = Notice(if (wrong) "已记入错题本。" else "已收藏（不计错）。")
        }
    }

    /** 重做错题时再记一次错误 */
    fun saveAgain(questionId: Long, chosen: String?, reason: String?) {
        viewModelScope.launch {
            studyRepo.recordWrongAgain(questionId, chosen, reason)
            refreshWrongBookCount()
            _notice.value = Notice("已更新错题记录。")
        }
    }

    fun refreshWrongBookCount() {
        viewModelScope.launch {
            _wrongBookCount.value = runCatching { studyRepo.activeCount() }.getOrDefault(0)
        }
    }
}