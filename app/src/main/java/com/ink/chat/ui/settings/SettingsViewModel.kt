package com.ink.chat.ui.settings

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.ink.chat.BuildConfig
import com.ink.chat.data.backup.BackupManager
import com.ink.chat.data.datastore.AppSettings
import com.ink.chat.data.datastore.CryptoManager
import com.ink.chat.data.fonts.FontManager
import com.ink.chat.data.repo.ChatRepository
import com.ink.chat.data.repo.SettingsRepository
import com.ink.chat.data.transfer.TransferCodec
import com.ink.chat.domain.model.BalanceSnapshot
import com.ink.chat.domain.model.ModelProvider
import com.ink.chat.domain.model.ThinkLevel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

/** 设置页 ViewModel（M1：账户与对话默认值；M3：数据区块；M5.7：提示词 / 字体 / 备份恢复） */
class SettingsViewModel(
    private val repo: SettingsRepository,
    private val chatRepo: ChatRepository,
    private val backupManager: BackupManager,
    private val fontManager: FontManager,
) : ViewModel() {

    val settings: StateFlow<AppSettings> = repo.settings
        .stateIn(viewModelScope, SharingStarted.Eagerly, AppSettings())

    private val _notice = MutableStateFlow<String?>(null)
    val notice: StateFlow<String?> = _notice

    private val _keyHint = MutableStateFlow("—")
    val keyHint: StateFlow<String> = _keyHint

    /** 余额文案：从缓存流派生（任一页面刷新后自动更新；null → "—"） */
    val balanceText: StateFlow<String> = repo.balanceFlow()
        .map { it?.let { b -> formatBalance(b) } ?: "—" }
        .stateIn(viewModelScope, SharingStarted.Eagerly, "—")

    /** 模型列表（= 当前供应商的模型；缓存优先，启动 / 切供应商后静默刷新） */
    private val _models = MutableStateFlow(DEFAULT_MODELS)
    val models: StateFlow<List<String>> = _models

    // —— 模型供应商（0.9.7，契约 §6-C）——

    /** 全部供应商：内置 DeepSeek 在首位 + 自定义（数据源 = SettingsRepository） */
    val providers: StateFlow<List<ModelProvider>> = repo.providersFlow()
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    /** 当前供应商 id（DataStore 派生；id 失效由 repo 回退内置，这里只做展示） */
    val activeProviderId: StateFlow<String> = settings
        .map { it.activeProviderId }
        .stateIn(viewModelScope, SharingStarted.Eagerly, ModelProvider.BUILTIN_ID)

    /** 当前供应商对象：列表未加载时为 null（UI 侧按官方兜底），id 失效时回退内置 */
    val activeProvider: StateFlow<ModelProvider?> =
        combine(providers, activeProviderId) { list, id ->
            list.firstOrNull { it.id == id }
                ?: list.firstOrNull { it.isBuiltin }
                ?: list.firstOrNull()
        }.stateIn(viewModelScope, SharingStarted.Eagerly, null)

    /** 供应商密钥提示：id →「已保存（末四位 xxxx）」/「未填 Key」（内存里只留末四位） */
    private val _providerKeyHints = MutableStateFlow<Map<String, String>>(emptyMap())
    val providerKeyHints: StateFlow<Map<String, String>> = _providerKeyHints

    /** 供应商操作进度文案（null = 空闲；对话框行内展示「正在拉取模型…」等） */
    private val _providerBusy = MutableStateFlow<String?>(null)
    val providerBusy: StateFlow<String?> = _providerBusy

    init {
        viewModelScope.launch {
            refreshKeyHint()
            refreshProviderHints()
            reloadModels(refresh = true)
        }
    }

    companion object {
        /** 内置兜底模型（首次联网前 / 接口失败时；V4.1 起 Flash 正式名为 deepseek-flash） */
        val DEFAULT_MODELS = listOf(
            "deepseek-flash",
            "deepseek-v4-pro",
        )
    }

    fun thinkLevelOf(s: AppSettings): ThinkLevel = repo.thinkLevelOf(s)

    fun saveApiKey(key: String) {
        viewModelScope.launch {
            repo.setApiKey(key)
            refreshKeyHint()
            _notice.value = "API Key 已保存。"
        }
    }

    fun setModel(m: String) {
        viewModelScope.launch { repo.setModel(m) }
    }

    fun setThinkLevel(l: ThinkLevel) {
        viewModelScope.launch { repo.setThinkLevel(l) }
    }

    fun setStream(v: Boolean) {
        viewModelScope.launch { repo.setStream(v) }
    }

    /** 联网搜索默认值（§2.1 D5；输入区 chip 与之共用同一设置） */
    fun setWebSearch(v: Boolean) {
        viewModelScope.launch { repo.setWebSearch(v) }
    }

    // —— 模型供应商（0.9.7，契约 §6-C）——
    // 说明：所有结果都转成 _notice 文案，UI 不抛异常；
    // 内置官方供应商的 Key 仍只由 saveApiKey 修改。

    /** 切换当前供应商；成功后自动刷新该供应商的模型（失败保持缓存） */
    fun selectProvider(id: String) {
        viewModelScope.launch {
            if (_providerBusy.value != null) return@launch
            _providerBusy.value = "正在切换供应商…"
            val ok = runCatching { repo.selectProvider(id) }.getOrDefault(false)
            if (!ok) {
                _providerBusy.value = null
                _notice.value = "！切换供应商失败。"
                return@launch
            }
            val name = runCatching { repo.providerById(id)?.name }.getOrNull()
            _providerBusy.value = null
            afterProviderChanged("已切换供应商：" + (name ?: id))
        }
    }

    /**
     * 新增（id = null）或编辑自定义供应商。
     * plainKey：null = 保留原密钥、"" = 清空、非空 = 替换；
     * [selectAfterCreate] = 新建成功后立即切换过去（「添加供应商」流程用）。
     */
    fun saveProvider(
        id: String?,
        name: String,
        baseUrl: String,
        plainKey: String?,
        supportsReasoning: Boolean,
        selectAfterCreate: Boolean = false,
    ) {
        val trimmedName = name.trim()
        if (trimmedName.isEmpty()) {
            _notice.value = "！供应商名称不能为空。"
            return
        }
        if (ModelProvider.normalizeBaseUrl(baseUrl) == null) {
            _notice.value = "！Base URL 无效：需为 http(s) 地址，例如 https://api.example.com/v1"
            return
        }
        viewModelScope.launch {
            if (_providerBusy.value != null) return@launch
            _providerBusy.value = "正在保存供应商…"
            val result = runCatching {
                repo.saveProvider(id, trimmedName, baseUrl.trim(), plainKey, supportsReasoning)
            }
            _providerBusy.value = null
            val saved = result.getOrNull()
            if (saved == null) {
                _notice.value = "！" + (result.exceptionOrNull()?.message ?: "供应商保存失败。")
                return@launch
            }
            refreshProviderHints()
            val currentId = activeId()
            when {
                id == null && selectAfterCreate -> {
                    runCatching { repo.selectProvider(saved.id) }
                    afterProviderChanged("已添加并切换到供应商：" + saved.name)
                }
                saved.id == currentId -> afterProviderChanged("供应商已保存：" + saved.name)
                else -> {
                    reloadModels(refresh = false)
                    _notice.value = "供应商已保存：" + saved.name
                }
            }
        }
    }

    /** 删除自定义供应商（内置返回 false → 提示不可删；删当前项时 repo 自动回官方） */
    fun deleteProvider(id: String) {
        viewModelScope.launch {
            if (_providerBusy.value != null) return@launch
            _providerBusy.value = "正在删除供应商…"
            val result = runCatching { repo.deleteProvider(id) }
            _providerBusy.value = null
            if (!result.getOrDefault(false)) {
                _notice.value = "！" + (result.exceptionOrNull()?.message ?: "内置供应商不可删除。")
                return@launch
            }
            refreshProviderHints()
            afterProviderChanged("已删除供应商。")
        }
    }

    /** 拉取指定供应商（null = 当前）的模型列表；失败 / 空列表都转文案 */
    fun refreshModelsFor(id: String? = null) {
        viewModelScope.launch {
            if (_providerBusy.value != null) return@launch
            _providerBusy.value = "正在拉取模型…"
            val list = runCatching { repo.refreshModels(id) }.getOrNull()
            _providerBusy.value = null
            when {
                list == null -> _notice.value = "！拉取失败：请检查 Base URL、API Key 与网络。"
                list.isEmpty() -> _notice.value = "！该供应商没有返回可用模型。"
                else -> {
                    _notice.value = "已拉取 " + list.size + " 个模型。"
                    if (id == null || id == activeId()) _models.value = list
                }
            }
        }
    }

    /** 当前供应商 id（以 repo 为准，避免 StateFlow 尚未回流时的错判） */
    private suspend fun activeId(): String =
        runCatching { repo.activeProvider().id }.getOrDefault(ModelProvider.BUILTIN_ID)

    /** 按当前供应商重载模型：先读缓存；[refresh] 时再静默联网刷新（失败保持缓存） */
    private suspend fun reloadModels(refresh: Boolean) {
        val provider = runCatching { repo.activeProvider() }.getOrNull()
        val cached = runCatching { repo.cachedModels() }.getOrDefault(emptyList())
        _models.value = when {
            cached.isNotEmpty() -> cached
            provider == null || provider.isBuiltin -> DEFAULT_MODELS
            else -> emptyList() // 自定义供应商无缓存 → 空列表（UI 提示先拉取模型）
        }
        if (!refresh) return
        if (provider == null || !provider.hasKey) return
        _providerBusy.value = "正在刷新模型…"
        val fetched = runCatching { repo.refreshModels() }.getOrNull()
        if (!fetched.isNullOrEmpty()) _models.value = fetched
        _providerBusy.value = null
    }

    /** 供应商变更后的统一收尾：先出缓存 → 一条 InkNotice → 静默刷新模型 */
    private suspend fun afterProviderChanged(notice: String?) {
        reloadModels(refresh = false)
        if (notice != null) _notice.value = notice
        reloadModels(refresh = true)
    }

    /** 供应商密钥提示重算（末四位；解密失败只报「已保存」，不下发明文） */
    private suspend fun refreshProviderHints() {
        val map = runCatching {
            repo.providers().associate { p -> p.id to keyHintOf(p) }
        }.getOrDefault(emptyMap())
        _providerKeyHints.value = map
    }

    private fun keyHintOf(p: ModelProvider): String {
        if (!p.hasKey) return "未填 Key"
        val plain = runCatching { CryptoManager.decrypt(p.apiKeyEnc) }.getOrNull()
        return if (!plain.isNullOrEmpty() && plain.length >= 4) {
            "已保存（末四位 " + plain.takeLast(4) + "）"
        } else {
            "已保存"
        }
    }

    // —— 显示设置（M4 §2.1 D6）——
    fun setFontScale(v: Float) {
        viewModelScope.launch { repo.setFontScale(v) }
    }

    fun setLineSpacing(v: String) {
        viewModelScope.launch { repo.setLineSpacing(v) }
    }

    fun setTheme(v: String) {
        viewModelScope.launch { repo.setTheme(v) }
    }

    fun notify(text: String) {
        _notice.value = text
    }

    fun dismissNotice() {
        _notice.value = null
    }

    // —— 系统提示词与模板（M5.7）——

    /** 提示词模板库 */
    val prompts: StateFlow<List<String>> = repo.promptsFlow()
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    fun setSystemPrompt(text: String) {
        viewModelScope.launch { repo.setSystemPrompt(text) }
    }

    fun applyPrompt(text: String) {
        viewModelScope.launch {
            repo.applyPrompt(text)
            _notice.value = "已应用模板为系统提示词。"
        }
    }

    fun addPrompt(text: String) {
        viewModelScope.launch { repo.addPrompt(text) }
    }

    fun removePrompt(index: Int) {
        viewModelScope.launch { repo.removePrompt(index) }
    }

    // —— 自定义字体（M5.7）——

    private val _fonts = MutableStateFlow<List<FontManager.FontItem>>(emptyList())
    val fonts: StateFlow<List<FontManager.FontItem>> = _fonts

    init {
        viewModelScope.launch { _fonts.value = fontManager.list() }
    }

    fun refreshFonts() {
        _fonts.value = fontManager.list()
    }

    /** 导入字体并立即应用（成功时） */
    fun importFont(context: Context, uri: Uri) {
        viewModelScope.launch {
            _notice.value = "正在导入字体…"
            when (val r = fontManager.import(context.contentResolver, uri)) {
                is FontManager.ImportResult.Ok -> {
                    repo.setFontId(r.fileName)
                    refreshFonts()
                    _notice.value = "字体已导入并应用：${r.fileName}"
                }
                FontManager.ImportResult.Unsupported ->
                    _notice.value = "！不支持的文件格式（仅 ttf / otf / ttc）。"
                FontManager.ImportResult.Failed ->
                    _notice.value = "！字体导入失败，请重试。"
            }
        }
    }

    /** 删除字体；若删除的是当前选中项则回退系统默认 */
    fun deleteFont(fileName: String) {
        viewModelScope.launch {
            if (fontManager.delete(fileName)) {
                if (repo.current().fontId == fileName) repo.setFontId(FontManager.SYSTEM)
                refreshFonts()
            } else {
                _notice.value = "！字体删除失败。"
            }
        }
    }

    fun setFontId(id: String) {
        viewModelScope.launch { repo.setFontId(id) }
    }

    // —— 数据区块（M3，§2.1 B9/B10）——

    private val _storageText = MutableStateFlow("—")
    val storageText: StateFlow<String> = _storageText

    /** 存储占用：DB 文件（含 WAL）+ 消息条数 */
    fun refreshStorage(context: Context) {
        viewModelScope.launch {
            val size = listOf("", "-wal", "-shm").sumOf { suffix ->
                val f = context.getDatabasePath("ink_chat.db$suffix")
                if (f != null && f.exists()) f.length() else 0L
            }
            val (_, msgs) = chatRepo.stats()
            _storageText.value = fmtSize(size) + "（${msgs}条消息）"
        }
    }

    /** 导出全部（§2.1 B9；SAF 由 UI 发起，回调传入 uri） */
    fun exportAll(resolver: ContentResolver, uri: Uri) {
        viewModelScope.launch {
            _notice.value = "正在导出…"
            val result = runCatching {
                withContext(Dispatchers.IO) {
                    val payload = chatRepo.buildExport(null)
                    resolver.openOutputStream(uri)?.use { TransferCodec.write(payload, it) }
                        ?: error("无法写入所选位置")
                    payload.conversations.size
                }
            }
            _notice.value = result.fold(
                onSuccess = { n -> "已导出 $n 个会话。" },
                onFailure = { "！导出失败，请重试。" },
            )
        }
    }

    /** 导入对话（§2.1 B10；事务写入，冲突追加；完成后刷新存储占用） */
    fun importFile(context: Context, resolver: ContentResolver, uri: Uri) {
        viewModelScope.launch {
            _notice.value = "正在导入…"
            val result = runCatching {
                withContext(Dispatchers.IO) {
                    val payload = resolver.openInputStream(uri)?.use { TransferCodec.read(it) }
                        ?: error("无法读取所选文件。")
                    chatRepo.importPayload(payload)
                }
            }
            _notice.value = result.fold(
                onSuccess = { (c, m) -> "已导入 $c 个会话，共 $m 条消息。" },
                onFailure = { t -> "！" + (t.message ?: "导入失败。") },
            )
            refreshStorage(context)
        }
    }

    // —— 备份 / 恢复（M5.7；0.9.4 一键备份到下载）——

    /** 数据操作进度文案（null = 空闲）。只按「阶段」更新，避免墨屏频繁重绘 */
    private val _dataProgress = MutableStateFlow<String?>(null)
    val dataProgress: StateFlow<String?> = _dataProgress

    private var lastProgressStage: String? = null

    /** 进度节流：同一阶段内的百分比变化不刷新界面（墨屏残影） */
    private fun publishProgress(message: String) {
        val stage = message.filter { c -> c.isLetter() || c == '…' || c == '（' || c == '）' }
        if (stage == lastProgressStage) return
        lastProgressStage = stage
        _dataProgress.value = message
    }

    private fun clearProgress() {
        lastProgressStage = null
        _dataProgress.value = null
    }

    /**
     * 一键备份到系统「下载」目录（Android 10+ 走 MediaStore，免存储权限）。
     * 结果与落点都用 notice 告知；失败带原因。
     */
    fun backupToDownloads() {
        if (_dataProgress.value != null) return
        viewModelScope.launch {
            _dataProgress.value = "准备备份…"
            val result = backupManager.exportToDownloads(
                versionName = BuildConfig.VERSION_NAME,
                versionCode = BuildConfig.VERSION_CODE,
                onProgress = { p -> publishProgress(p) },
            )
            clearProgress()
            when (result) {
                is BackupManager.Saved.Ok ->
                    _notice.value = "已备份（" + fmtSize(result.bytes) + "）：" + result.location
                is BackupManager.Saved.Failed ->
                    _notice.value = "！" + result.reason
            }
        }
    }

    /** 恢复暂存完成信号：UI 观察后自动重启应用完成收尾 */
    private val _rebootNeeded = MutableStateFlow(false)
    val rebootNeeded: StateFlow<Boolean> = _rebootNeeded

    /** 导出完整备份（数据库 + 设置 + 字体；不含 API Key） */
    fun exportBackup(resolver: ContentResolver, uri: Uri) {
        viewModelScope.launch {
            _notice.value = "正在备份…"
            when (val r = backupManager.export(resolver, uri, BuildConfig.VERSION_NAME, BuildConfig.VERSION_CODE)) {
                is BackupManager.ExportResult.Ok ->
                    _notice.value = "已备份（${fmtSize(r.bytes)}）：${r.fileName}"
                BackupManager.ExportResult.Failed ->
                    _notice.value = "！备份失败，请重试。"
            }
        }
    }

    /** 从备份恢复：解压暂存 + 校验；成功后由 UI 触发重启以完成替换 */
    fun stageRestore(resolver: ContentResolver, uri: Uri) {
        viewModelScope.launch {
            _dataProgress.value = "准备恢复…"
            val r = backupManager.stageRestore(resolver, uri) { p -> publishProgress(p) }
            clearProgress()
            when (r) {
                BackupManager.RestoreStage.Ok -> {
                    _notice.value = "恢复已就绪，应用将自动重启完成收尾。"
                    _rebootNeeded.value = true
                }
                is BackupManager.RestoreStage.Failed ->
                    _notice.value = "！" + r.reason
            }
        }
    }

    private fun fmtSize(bytes: Long): String = if (bytes >= 1024 * 1024) {
        String.format(Locale.US, "%.1fMB", bytes / 1048576.0)
    } else {
        String.format(Locale.US, "%.0fKB", bytes / 1024.0)
    }

    private suspend fun refreshKeyHint() {
        val enc = repo.current().apiKeyEnc
        if (enc.isBlank()) {
            _keyHint.value = "未设置"
            return
        }
        val plain = repo.plainApiKey()
        _keyHint.value = if (!plain.isNullOrEmpty() && plain.length >= 4) {
            "已设置 ····" + plain.takeLast(4)
        } else {
            "已设置"
        }
    }

    private fun formatBalance(b: BalanceSnapshot): String =
        (if (b.currency == "CNY") "¥" else b.currency + " ") + b.totalBalance
}