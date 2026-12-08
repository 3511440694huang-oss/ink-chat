package com.ink.chat.data.repo

import androidx.room.withTransaction
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.ink.chat.BuildConfig
import com.ink.chat.data.datastore.AppSettings
import com.ink.chat.data.datastore.CryptoManager
import com.ink.chat.data.datastore.SettingsStore
import com.ink.chat.data.room.InkDatabase
import com.ink.chat.data.room.dao.ConversationDao
import com.ink.chat.data.room.dao.ConversationRowRaw
import com.ink.chat.data.room.dao.MessageDao
import com.ink.chat.data.room.dao.TokenSum
import com.ink.chat.data.room.dao.UsageDao
import com.ink.chat.data.room.entity.ConversationEntity
import com.ink.chat.data.room.entity.MessageEntity
import com.ink.chat.data.room.entity.UsageEntity
import com.ink.chat.data.room.entity.toDomain
import com.ink.chat.data.transfer.TransferConversation
import com.ink.chat.data.transfer.TransferMessage
import com.ink.chat.data.transfer.TransferPayload
import com.ink.chat.domain.model.Conversation
import com.ink.chat.domain.model.ConversationRow
import com.ink.chat.domain.model.ConversationUsage
import com.ink.chat.domain.model.ErrorAction
import com.ink.chat.domain.model.Message
import com.ink.chat.domain.model.ModelProvider
import com.ink.chat.domain.model.OutgoingAttachment
import com.ink.chat.domain.model.OutgoingTextFile
import com.ink.chat.domain.model.SendOutcome
import com.ink.chat.network.ApiErrorMapper
import com.ink.chat.network.ChatCanceledException
import com.ink.chat.network.DeepSeekApi
import com.ink.chat.network.GenerationTracker
import com.ink.chat.network.StreamTimeouts
import com.ink.chat.util.Pricing
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext

/**
 * 对话数据流（§4.3 repo 层）。
 * 发送流程：用户消息落库 → 助手占位行 → 全量历史装配 → 调用 → 收尾落库。
 */
class ChatRepository(
    private val conversationDao: ConversationDao,
    private val messageDao: MessageDao,
    private val usageDao: UsageDao,
    private val api: DeepSeekApi,
    private val settings: SettingsStore,
    private val db: InkDatabase,
    /** 供应商路由（0.9.7）：发请求前按当前供应商取 Key / baseUrl / 能力位 */
    private val providerRepo: SettingsRepository,
) {

    companion object {
        const val DEFAULT_TITLE = "新对话"

        /**
         * 带图消息的兜底模型（§2.1 D4 / A.5）。
         * 真正用哪个由调用方经 [send] 的 visionModel 参数传入（按 /models 结果挑选），
         * 这里只是拿不到模型列表时的兜底。0.9.7：统一为官方现行正式名 `deepseek-flash`
         *（支持图像理解；旧名 deepseek-v4-flash / vision-exp 仅作历史称呼，不再使用）。
         */
        const val VISION_MODEL = "deepseek-flash"
    }

    /**
     * 当前供应商的解密明文 Key（0.9.7）：
     * 内置复用 [AppSettings.apiKeyEnc]；自定义用 providersJson 里各自的密文。
     * 空 / 解密失败 → null（调用方转「未配置 API Key」）。
     */
    private fun providerKey(provider: ModelProvider, s: AppSettings): String? {
        val enc = if (provider.isBuiltin) s.apiKeyEnc else provider.apiKeyEnc
        return CryptoManager.decrypt(enc)?.takeIf { it.isNotBlank() }
    }

    /**
     * 当前供应商可用的默认模型：
     * - 官方：设置里的 model 优先，空则取 /models 缓存第一个；
     * - 自定义：只认该供应商模型列表里的 ID——没拉取过就返回空，让发送失败并提示
     *   「请先在设置里选择模型」，而不是把 deepseek-flash 发到别家端点（0.9.7）。
     */
    private fun defaultModelOf(s: AppSettings, provider: ModelProvider): String =
        if (provider.isBuiltin) {
            s.model.ifBlank { provider.models.firstOrNull().orEmpty() }
        } else {
            s.model.takeIf { it in provider.models } ?: provider.models.firstOrNull().orEmpty()
        }

    /**
     * OpenCode 网关的会话头（0.9.8）：会话 ID 要「每段会话稳定、会话之间不同」，
     * 这里用 供应商 id + 用途 + conversationId 拼出来；非 OpenCode 供应返回空 Map。
     */
    private fun providerHeaders(provider: ModelProvider, sessionId: String): Map<String, String> =
        provider.sessionHeaders(sessionId, "ink-chat/${BuildConfig.VERSION_NAME}")

    fun messagesOf(conversationId: Long): Flow<List<Message>> =
        messageDao.byConversation(conversationId).map { list -> list.map { it.toDomain() } }

    fun conversations(): Flow<List<Conversation>> =
        conversationDao.all().map { list -> list.map { it.toDomain() } }

    /** 本次会话用量汇总（M5.6：token + 缓存命中率 + 花费估算；无记录 → null） */
    fun usageOf(conversationId: Long): Flow<ConversationUsage?> =
        usageDao.rowsOf(conversationId).map { rows -> if (rows.isEmpty()) null else summarizeUsage(rows) }

    /** 逐轮流水聚合：旧记录无缓存列时整额按未命中估算（保守上限）；花费按行时间计峰谷价 */
    private fun summarizeUsage(rows: List<UsageEntity>): ConversationUsage {
        var input = 0
        var output = 0
        var hit = 0
        var miss = 0
        var cost = 0.0
        var cacheSeen = false
        rows.forEach { r ->
            val i = r.inputTokens ?: 0
            val o = r.outputTokens ?: 0
            val h = r.cacheHitTokens ?: 0
            val m = r.cacheMissTokens ?: r.cacheHitTokens?.let { (i - it).coerceAtLeast(0) } ?: i
            if (r.cacheHitTokens != null || r.cacheMissTokens != null) cacheSeen = true
            input += i
            output += o
            hit += h
            miss += m
            cost += Pricing.costOf(r.model, r.createdAt, h, m, o)
        }
        return ConversationUsage(
            rounds = rows.size,
            inputTokens = input,
            outputTokens = output,
            cacheHitTokens = hit,
            cacheMissTokens = miss,
            costCny = cost,
            cacheDataPresent = cacheSeen,
        )
    }

    /** 区间用量汇总（余额页；since ≤ t < until） */
    suspend fun usageBetween(since: Long, until: Long): TokenSum = usageDao.sumBetween(since, until)

    /** 取最近使用的会话；不存在则新建（M3 多会话入口——不受置顶影响） */
    suspend fun ensureConversation(): Long {
        conversationDao.mostRecent()?.let { return it.id }
        val now = System.currentTimeMillis()
        return conversationDao.insert(ConversationEntity(createdAt = now, updatedAt = now))
    }

    /**
     * 发送一条消息（完整链路；M5：可携带图片附件 → 自动 vision 模型；M5.5：可携带文本文件）。
     * M6.0：extraSystemPrompt = 学习模式提示词（与设置里的系统提示词拼接，后者在后）。
     */
    suspend fun send(
        conversationId: Long,
        userText: String,
        attachments: List<OutgoingAttachment> = emptyList(),
        textFiles: List<OutgoingTextFile> = emptyList(),
        extraSystemPrompt: String? = null,
        visionModel: String? = null,
    ): SendOutcome {
        val s = settings.current()
        val provider = providerRepo.activeProvider()
        val apiKey = providerKey(provider, s) ?: return SendOutcome.NoApiKey

        val now = System.currentTimeMillis()

        // 1) 用户消息落库（带图：正文含 "[图片] 文件名" 占位行；文件：[文件]…[文件结束] 块）
        messageDao.insert(
            MessageEntity(
                conversationId = conversationId,
                role = "user",
                content = buildUserContent(userText, attachments, textFiles),
                attachments = attachments.map { it.fileId }.ifEmpty { null },
                status = "done",
                createdAt = now,
            )
        )

        // 首条消息 → 本地截取自动标题（不耗 token；无文字时取文件名 /「图片」）
        val conv = conversationDao.byId(conversationId)
        if (conv != null && conv.title == DEFAULT_TITLE) {
            conversationDao.rename(conversationId, autoTitle(userText, textFiles))
        }

        // 2) 助手占位行（sending；墨屏可从 DB 单向流式观察）
        val placeholderId = messageDao.insert(
            MessageEntity(
                conversationId = conversationId,
                role = "assistant",
                content = "",
                status = "sending",
                createdAt = now + 1,
            )
        )

        return performGeneration(conversationId, placeholderId, apiKey, s, extraSystemPrompt, visionModel)
    }

    /**
     * 重试 / 重新生成（§2.1 A5/A10，§4.6 Regenerate）：
     * 复用目标消息行、不重复插入 user 消息；历史装配时排除该行自身与 failed 行。
     */
    suspend fun regenerate(
        conversationId: Long,
        assistantMessageId: Long,
        extraSystemPrompt: String? = null,
        visionModel: String? = null,
    ): SendOutcome {
        val s = settings.current()
        val provider = providerRepo.activeProvider()
        val apiKey = providerKey(provider, s) ?: return SendOutcome.NoApiKey

        val row = messageDao.byId(assistantMessageId)
            ?: return SendOutcome.Failure("消息已不存在。", ErrorAction.NONE)
        if (row.role != "assistant") return SendOutcome.Failure("只支持重新生成回答。", ErrorAction.NONE)

        messageDao.resetForRetry(assistantMessageId)
        return performGeneration(conversationId, assistantMessageId, apiKey, s, extraSystemPrompt, visionModel)
    }

    /** 单条删除（§2.1 A8） */
    suspend fun deleteMessage(messageId: Long) {
        messageDao.deleteById(messageId)
    }

    /** 启动清扫：悬挂 sending → canceled（进程被杀等留下的半截） */
    suspend fun cleanupDanglingSending() {
        messageDao.cancelDanglingSending()
    }

    /**
     * 孤儿收敛（M6.2）：数据库里还标着 sending，但进程内没有任何活动任务。
     *
     * 触发场景：进程被系统杀掉、切后台后协程被冻结、网络线程卡死但协程还挂着。
     * 旧行为下这行会一直显示「正在思考」并且「重试」不可用（只能新开会话或重启）。
     * 现在统一收敛成 failed（保留已收半截内容），用户立刻能看到「重试」入口。
     *
     * @param graceMs 宽限期：`insert` 占位行与 `GenerationTracker.begin` 之间有毫秒级空窗，
     *   小于该时长的行一律不动，避免误杀刚发出的消息。
     * @return true = 本次确实收敛了一行
     */
    suspend fun reclaimOrphanSending(assistantId: Long, graceMs: Long = 15_000L): Boolean {
        if (GenerationTracker.isActive(assistantId)) return false
        val row = runCatching { messageDao.byId(assistantId) }.getOrNull() ?: return false
        if (row.role != "assistant" || row.status != "sending") return false
        if (System.currentTimeMillis() - row.createdAt < graceMs) return false
        messageDao.finish(
            assistantId, "failed", ApiErrorMapper.INTERRUPTED,
            row.content, row.reasoningContent, null, null, null,
        )
        conversationDao.touch(row.conversationId, System.currentTimeMillis())
        return true
    }

    // —— 会话管理（M3，§2.1 B1-B10）——

    /** 列表投影流：条目数 + 摘要预览（列表页主数据源） */
    fun conversationRows(): Flow<List<ConversationRow>> =
        conversationDao.rows().map { list -> list.map { it.toRow() } }

    /** 列表搜索：标题 + 消息全文（§2.1 B6） */
    fun searchRows(query: String): Flow<List<ConversationRow>> =
        conversationDao.searchRows(escapeLike(query)).map { list -> list.map { it.toRow() } }

    /** 新建会话：空闲会话复用，否则新建（§2.1 B1，避免空白堆积） */
    suspend fun findBlankOrCreate(): Long {
        conversationDao.blank()?.let { return it.id }
        val now = System.currentTimeMillis()
        return conversationDao.insert(ConversationEntity(createdAt = now, updatedAt = now))
    }

    /** 重命名（§2.1 B3） */
    suspend fun renameConversation(id: Long, title: String) {
        conversationDao.rename(id, title.trim())
    }

    /** 置顶切换（§2.1 B5） */
    suspend fun togglePin(id: Long, pinned: Boolean) {
        conversationDao.setPinned(id, if (pinned) 0 else 1)
    }

    /** 删除会话及全部消息（外键 CASCADE；§2.1 B4） */
    suspend fun deleteConversation(id: Long) {
        conversationDao.delete(id)
    }

    /** 批量删除会话及全部消息（M5.5 批量管理；外键 CASCADE） */
    suspend fun deleteConversations(ids: List<Long>) {
        if (ids.isEmpty()) return
        conversationDao.deleteByIds(ids.distinct())
    }

    /** 会话全部消息（列表页「跳到…」弹窗用） */
    suspend fun listMessages(conversationId: Long): List<Message> =
        messageDao.listByConversation(conversationId).map { it.toDomain() }

    /** 数据统计（设置页「存储占用」；返回 会话数 to 消息数） */
    suspend fun stats(): Pair<Int, Int> = conversationDao.count() to messageDao.count()

    /**
     * 对话总结（§2.1 B8 / §4.6-②）：
     * 全量消息 → /chat/completions（非思考、非流式）→ 摘要追加为 assistant 消息（标注「·摘要」）。
     */
    suspend fun summarize(conversationId: Long): SendOutcome {
        val s = settings.current()
        val provider = providerRepo.activeProvider()
        val apiKey = providerKey(provider, s) ?: return SendOutcome.NoApiKey

        val history = messageDao.listByConversation(conversationId)
            .filter { it.content.isNotBlank() && it.status != "failed" }
        if (history.isEmpty()) return SendOutcome.Failure("这个会话还没有可总结的内容。", ErrorAction.NONE)
        val model = defaultModelOf(s, provider)
        if (model.isBlank()) return SendOutcome.Failure("请先在设置里选择模型。", ErrorAction.NONE)

        val transcript = buildString {
            history.forEach { m ->
                append(if (m.role == "user") "你：" else "AI：")
                append(m.content)
                append("\n\n")
            }
        }
        val prompt = "请把下面这段对话总结为简洁的摘要，保留关键结论、决定与待办事项；" +
            "直接给出摘要正文。\n\n【对话】\n$transcript"
        val messages = listOf(
            JsonObject().apply {
                addProperty("role", "user")
                addProperty("content", prompt)
            }
        )

        val outcome = try {
            api.chatCompletions(
                apiKey = apiKey,
                model = model,
                messages = messages,
                stream = false,
                thinkingEnabled = false,
                effort = null,
                baseUrl = provider.baseUrl,
                // 官方给 {"thinking":{"type":"disabled"}} 真正关闭；自定义 officialThinking=false，
                // 加上 supportsReasoning=false → 完全不传思考参数（0.9.7 修正 ①）
                officialThinking = provider.isBuiltin,
                supportsReasoning = false,
                extraHeaders = providerHeaders(provider, "ink-chat-${provider.id}-summary-$conversationId"),
            )
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            return SendOutcome.Failure("摘要生成失败，请重试。", ErrorAction.RETRY)
        }

        return if (outcome.ok && outcome.content.isNotBlank()) {
            val now = System.currentTimeMillis()
            messageDao.insert(
                MessageEntity(
                    conversationId = conversationId,
                    role = "assistant",
                    content = "·摘要\n\n" + outcome.content.trim(),
                    status = "done",
                    promptTokens = outcome.promptTokens,
                    completionTokens = outcome.completionTokens,
                    createdAt = now,
                )
            )
            usageDao.insert(
                UsageEntity(
                    conversationId = conversationId,
                    model = model,
                    inputTokens = outcome.promptTokens,
                    outputTokens = outcome.completionTokens,
                    cacheHitTokens = outcome.cacheHitTokens,
                    cacheMissTokens = outcome.cacheMissTokens,
                    createdAt = now,
                )
            )
            conversationDao.touch(conversationId, now)
            SendOutcome.Success
        } else {
            SendOutcome.Failure(
                outcome.human?.text ?: "摘要生成失败。",
                outcome.human?.action ?: ErrorAction.RETRY,
            )
        }
    }

    /** 组装导出载荷（§2.1 B9）：conversationId = null 时导出全部（含归档） */
    suspend fun buildExport(conversationId: Long?): TransferPayload {
        val convs = if (conversationId != null) {
            listOfNotNull(conversationDao.byId(conversationId))
        } else {
            conversationDao.allList()
        }
        return payloadOf(convs)
    }

    /** 组装批量导出载荷（M5.5 批量管理：所选会话） */
    suspend fun buildExportSelected(ids: List<Long>): TransferPayload =
        payloadOf(ids.distinct().mapNotNull { conversationDao.byId(it) })

    private suspend fun payloadOf(convs: List<ConversationEntity>): TransferPayload {
        val payload = convs.map { c ->
            TransferConversation(
                title = c.title,
                pinned = c.pinned == 1,
                createdAt = c.createdAt,
                updatedAt = c.updatedAt,
                messages = messageDao.listByConversation(c.id).map { m ->
                    TransferMessage(
                        role = m.role,
                        content = m.content,
                        reasoningContent = m.reasoningContent,
                        status = m.status,
                        error = m.error,
                        promptTokens = m.promptTokens,
                        completionTokens = m.completionTokens,
                        thinkMs = m.thinkMs,
                        createdAt = m.createdAt,
                    )
                },
            )
        }
        return TransferPayload(conversations = payload)
    }

    /**
     * 导入（§2.1 B10）：单事务写入，冲突策略「追加」（全部作为新会话）。
     * 悬挂 sending 状态归一为 done；返回 (会话数, 消息数)。
     */
    suspend fun importPayload(payload: TransferPayload): Pair<Int, Int> {
        var convCount = 0
        var msgCount = 0
        db.withTransaction {
            payload.conversations.forEach { tc ->
                val cid = conversationDao.insert(
                    ConversationEntity(
                        title = tc.title.ifBlank { DEFAULT_TITLE },
                        pinned = if (tc.pinned) 1 else 0,
                        createdAt = tc.createdAt,
                        updatedAt = tc.updatedAt,
                    )
                )
                val msgs = tc.messages.map { m ->
                    MessageEntity(
                        conversationId = cid,
                        role = m.role,
                        content = m.content,
                        reasoningContent = m.reasoningContent,
                        status = if (m.status == "sending") "done" else m.status,
                        error = m.error,
                        promptTokens = m.promptTokens,
                        completionTokens = m.completionTokens,
                        thinkMs = m.thinkMs,
                        createdAt = m.createdAt,
                    )
                }
                if (msgs.isNotEmpty()) messageDao.insertAll(msgs)
                convCount++
                msgCount += msgs.size
            }
        }
        return convCount to msgCount
    }

    private fun ConversationRowRaw.toRow() = ConversationRow(
        id = conv.id,
        title = conv.title,
        pinned = conv.pinned == 1,
        updatedAt = conv.updatedAt,
        messageCount = msgCount,
        preview = (matchContent ?: lastContent)?.replace('\n', ' ')?.trim().orEmpty(),
    )

    /** LIKE 转义：避免用户输入的 % / _ / \ 被当作通配符 */
    private fun escapeLike(s: String): String =
        s.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_")

    // —— 生成主链（send / regenerate 共用）——

    /**
     * 生成主链入口（M6.2）。
     *
     * 职责边界：这里只做「登记 → 执行 → 注销」。登记是 UI 判断「这条 sending 是真的在跑
     * 还是孤儿」的唯一依据；注销放在 finally，保证无论成功/失败/取消都不会留下假活动。
     */
    private suspend fun performGeneration(
        conversationId: Long,
        assistantId: Long,
        apiKey: String,
        s: AppSettings,
        extraSystemPrompt: String? = null,
        visionModel: String? = null,
    ): SendOutcome {
        GenerationTracker.begin(assistantId, conversationId)
        return try {
            performGenerationInner(conversationId, assistantId, apiKey, s, extraSystemPrompt, visionModel)
        } finally {
            GenerationTracker.end(assistantId)
        }
    }

    private suspend fun performGenerationInner(
        conversationId: Long,
        assistantId: Long,
        apiKey: String,
        s: AppSettings,
        extraSystemPrompt: String? = null,
        visionModel: String? = null,
    ): SendOutcome {
        // 整轮预算（含重试）：超时后由网络层看门狗打断，落 failed + 可重试
        val deadlineAt = System.currentTimeMillis() + StreamTimeouts.TOTAL_MS
        var lastContent = ""
        var lastReasoning = ""
        try {
            // 0.9.7：按当前供应商路由（Key 已在 send/regenerate 校验；这里只取端点与能力位）
            val provider = providerRepo.activeProvider()
            // 3) 全量历史装配（排除自身 / failed / 空助手消息；§4.5）
            val history = messageDao.listByConversation(conversationId)
                .filter { it.id != assistantId && it.status != "failed" }
                .filterNot { it.role == "assistant" && it.content.isEmpty() }
            if (history.isEmpty()) {
                messageDao.finish(assistantId, "failed", "没有可用的上下文。", "", null, null, null, null)
                return SendOutcome.Failure("没有可用的上下文。", ErrorAction.NONE)
            }

            // M5：末条带附件消息 → vision 模型 + file 内容块（仅官方）；联网开（且无图）→ Anthropic 兼容端点
            // 0.9.7：自定义供应商一律不发送 DeepSeek file 块、不联网（契约 §5）
            val visionMsgId = history.lastOrNull { it.role == "user" && !it.attachments.isNullOrEmpty() }?.id
            val useVision = visionMsgId != null && provider.isBuiltin
            val selectedModel = defaultModelOf(s, provider)
            if (selectedModel.isBlank()) {
                messageDao.finish(assistantId, "failed", "请先在设置里选择模型。", "", null, null, null, null)
                conversationDao.touch(conversationId, System.currentTimeMillis())
                return SendOutcome.Failure("请先在设置里选择模型。", ErrorAction.NONE)
            }
            val model = if (useVision) (visionModel?.takeIf { it.isNotBlank() } ?: VISION_MODEL) else selectedModel
            val useWeb = s.webSearch && !useVision && provider.isBuiltin
            val apiMessages = buildApiMessages(
                history,
                useTools = useWeb,
                // 关键：自定义供应商时 useVision=false，必须把原始 id 清掉——
                // 否则 buildApiMessages 仍会生成 DeepSeek 专用 file 块，请求会炸（0.9.7 修正）
                visionMsgId = if (useVision) visionMsgId else null,
                systemPrompt = mergeSystemPrompt(extraSystemPrompt, s.systemPrompt),
            )

            // 4) 调用（流式时按段更新占位行——每批一次 DB 写；联网走 Anthropic 兼容端点非流式）
            // M6.2：把阶段与「收到任意字节」回调给 GenerationTracker，UI 据此分相显示
            val outcome = if (useWeb) {
                // 联网走官方 Anthropic 兼容端点：请求体保持 0.9.6 形态（不新增未验证的思考字段；
                // 该分支不带 effort 的事实由 docs/thinking-audit-097.md 记录）
                api.anthropicMessages(
                    apiKey = apiKey,
                    model = model,
                    messages = apiMessages,
                )
            } else {
                api.chatCompletions(
                    apiKey = apiKey,
                    model = model,
                    messages = apiMessages,
                    stream = s.stream,
                    thinkingEnabled = s.thinkingEnabled,
                    effort = s.effort,
                    baseUrl = provider.baseUrl,
                    officialThinking = provider.isBuiltin,
                    supportsReasoning = provider.supportsReasoning,
                    // OpenCode Go 缺 x-opencode-session 会 400 MissingSessionID（0.9.8）
                    extraHeaders = providerHeaders(provider, "ink-chat-${provider.id}-conversation-$conversationId"),
                    onPhase = { phase -> GenerationTracker.phase(assistantId, phase) },
                    onSignal = { GenerationTracker.signal(assistantId) },
                    deadlineAt = deadlineAt,
                    onBatch = { content, reasoning ->
                        lastContent = content
                        lastReasoning = reasoning
                        messageDao.updateStreaming(assistantId, content, reasoning.ifEmpty { null })
                    },
                )
            }

            // 5) 收尾落库
            return if (outcome.ok) {
                messageDao.finish(
                    assistantId, "done", null,
                    outcome.content, outcome.reasoning.ifEmpty { null },
                    outcome.promptTokens, outcome.completionTokens, outcome.thinkMs,
                )
                usageDao.insert(
                    UsageEntity(
                        conversationId = conversationId,
                        model = model,
                        inputTokens = outcome.promptTokens,
                        outputTokens = outcome.completionTokens,
                        cacheHitTokens = outcome.cacheHitTokens,
                        cacheMissTokens = outcome.cacheMissTokens,
                        createdAt = System.currentTimeMillis(),
                    )
                )
                conversationDao.touch(conversationId, System.currentTimeMillis())
                SendOutcome.Success
            } else {
                messageDao.finish(
                    assistantId, "failed", outcome.human?.text, outcome.content,
                    outcome.reasoning.ifEmpty { null },
                    outcome.promptTokens, outcome.completionTokens, outcome.thinkMs,
                )
                conversationDao.touch(conversationId, System.currentTimeMillis())
                SendOutcome.Failure(outcome.human?.text ?: "发送失败。", outcome.human?.action ?: ErrorAction.RETRY)
            }
        } catch (ce: ChatCanceledException) {
            // 用户中止：半截内容落库（NonCancellable —— 取消状态下仍必须写完）
            val c = ce.content.ifEmpty { lastContent }
            val r = if (ce.reasoning.isNotEmpty()) ce.reasoning else lastReasoning
            withContext(NonCancellable) {
                messageDao.finish(assistantId, "canceled", null, c, r.takeIf { it.isNotEmpty() }, null, null, ce.thinkMs)
                conversationDao.touch(conversationId, System.currentTimeMillis())
            }
            return SendOutcome.Canceled
        } catch (ce: CancellationException) {
            // 其它取消（如重试等待中被中断）：同样以「已中止」收尾
            withContext(NonCancellable) {
                messageDao.finish(assistantId, "canceled", null, lastContent, lastReasoning.takeIf { it.isNotEmpty() }, null, null, null)
                conversationDao.touch(conversationId, System.currentTimeMillis())
            }
            return SendOutcome.Canceled
        } catch (t: Throwable) {
            messageDao.finish(assistantId, "failed", "请求异常：${t.message}", lastContent, lastReasoning.takeIf { it.isNotEmpty() }, null, null, null)
            conversationDao.touch(conversationId, System.currentTimeMillis())
            return SendOutcome.Failure("请求异常，请重试。", ErrorAction.RETRY)
        }
    }

    /** 学习模式提示词在前、用户自定义系统提示词在后（两者都空 → null，不注入） */
    private fun mergeSystemPrompt(modePrompt: String?, userPrompt: String?): String? {
        val parts = listOfNotNull(
            modePrompt?.takeIf { it.isNotBlank() },
            userPrompt?.takeIf { it.isNotBlank() },
        )
        return if (parts.isEmpty()) null else parts.joinToString("\n\n")
    }

    /**
     * 错题复盘（M6.0「整理总结」）：把错题清单交给模型，生成薄弱点分析 + 复习计划。
     * 不落库、不改会话——结果直接在错题本页展示。
     */
    suspend fun generateStudyReview(digest: String): String? {
        if (digest.isBlank()) return null
        val s = settings.current()
        val provider = providerRepo.activeProvider()
        val apiKey = providerKey(provider, s) ?: return null
        val model = defaultModelOf(s, provider)
        if (model.isBlank()) return null
        val prompt = buildString {
            append("下面是我的错题清单。请做一次「学习总结」，要求：\n")
            append("1. 用 3–5 条指出我最薄弱的环节（按知识点归类，不要逐题复述）；\n")
            append("2. 给出这周可执行的复习顺序（先补哪个、后补哪个，写清理由）；\n")
            append("3. 针对最薄弱的 2 个知识点，各给 1 道自测题（含【答案】与【解析】）；\n")
            append("4. 全文用中文，公式用 ${'$'}…${'$'} 包裹，控制在 800 字以内。\n\n")
            append(digest)
        }
        val messages = listOf(
            JsonObject().apply {
                addProperty("role", "user")
                addProperty("content", prompt)
            }
        )
        val outcome = try {
            api.chatCompletions(
                apiKey = apiKey,
                model = model,
                messages = messages,
                stream = false,
                thinkingEnabled = false,
                effort = null,
                baseUrl = provider.baseUrl,
                // 官方给 {"thinking":{"type":"disabled"}} 真正关闭；自定义 officialThinking=false，
                // 加上 supportsReasoning=false → 完全不传思考参数（0.9.7 修正 ①）
                officialThinking = provider.isBuiltin,
                supportsReasoning = false,
                extraHeaders = providerHeaders(provider, "ink-chat-${provider.id}-review"),
            )
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            return null
        }
        return if (outcome.ok && outcome.content.isNotBlank()) outcome.content.trim() else null
    }

    private fun autoTitle(text: String, textFiles: List<OutgoingTextFile>): String {
        val t = text.trim().replace(Regex("\\s+"), " ")
        if (t.isNotEmpty()) return if (t.length <= 16) t else t.take(16) + "…"
        textFiles.firstOrNull()?.let { f ->
            val n = f.name.trim().take(16)
            if (n.isNotEmpty()) return n
        }
        return "图片"
    }

    /**
     * 消息正文组装（§2.1 C2 / M5.5）：
     * [文件] name\n<content>\n[文件结束] → [图片] name → 用户文字。
     * 文件内容供模型读取；UI 渲染时折叠显示（InkMessageBlock.parseFileSection）。
     */
    private fun buildUserContent(
        text: String,
        attachments: List<OutgoingAttachment>,
        textFiles: List<OutgoingTextFile> = emptyList(),
    ): String {
        val parts = mutableListOf<String>()
        textFiles.forEach { parts += "[文件] ${it.name}\n${it.content}\n[文件结束]" }
        if (attachments.isNotEmpty()) {
            parts += attachments.joinToString("\n") { "[图片] ${it.fileName}" }
        }
        if (text.isNotBlank()) parts += text
        return parts.joinToString("\n")
    }

    /**
     * 思维链回传规则（§4.5 / A.3）：
     * useTools=true（联网）时拼回历史 reasoning_content；普通对话省略。
     * 注：Anthropic 兼容端点由 doAnthropicMessages 转换装配，当前仅转发文本内容块。
     * M5：visionMsgId 对应消息用 file 内容块引用 file_id（A.5），其余附件消息文本化。
     * M5.7：systemPrompt 非空时置于消息列表最前（Anthropic 端点会提升为顶层 system）。
     */
    private fun buildApiMessages(
        history: List<MessageEntity>,
        useTools: Boolean,
        visionMsgId: Long?,
        systemPrompt: String? = null,
    ): List<JsonObject> {
        val out = ArrayList<JsonObject>(history.size + 1)
        systemPrompt?.takeIf { it.isNotBlank() }?.let { sp ->
            out += JsonObject().apply {
                addProperty("role", "system")
                addProperty("content", sp)
            }
        }
        history.forEach { m ->
            out += JsonObject().apply {
                addProperty("role", m.role)
                if (m.id == visionMsgId && !m.attachments.isNullOrEmpty()) {
                    add(
                        "content",
                        JsonArray().apply {
                            m.attachments.forEach { fid ->
                                // 与官方现行文档（2026-09）对齐：file 块平铺 file_id
                                // （旧嵌套 {"file":{"file_id"}} 为历史实测格式，已弃用）
                                add(
                                    JsonObject().apply {
                                        addProperty("type", "file")
                                        addProperty("file_id", fid)
                                    }
                                )
                            }
                            add(
                                JsonObject().apply {
                                    addProperty("type", "text")
                                    addProperty("text", m.content)
                                }
                            )
                        }
                    )
                } else {
                    addProperty("content", m.content)
                }
                if (useTools && m.role == "assistant" && !m.reasoningContent.isNullOrEmpty()) {
                    addProperty("reasoning_content", m.reasoningContent)
                }
            }
        }
        return out
    }
}