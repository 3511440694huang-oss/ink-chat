package com.ink.chat.network

import android.os.SystemClock
import android.util.Log
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.ink.chat.domain.model.BalanceSnapshot
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.BufferedReader
import java.io.IOException
import java.net.SocketTimeoutException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.coroutineContext

/**
 * DeepSeek API 客户端（OkHttp 直连 JSON，附录 A 口径）。
 * - 请求装配：thinking / reasoning_effort（A.2-A.9）；思考模式不传 temperature 系参数
 * - 重试：429 / 5xx / IO（§4.5，统一走 RetryPolicy）
 * - 流式：SSE，按段批量回调（≥200 字符或段落边界）——墨水屏不逐字刷新（§4.5）
 * - 速率：客户端 ≤ 2 次/秒（§4.5 并发保护）
 * - 中止：协程取消 → call.cancel() 打断阻塞 IO；半截内容随 [ChatCanceledException] 带出
 */
class DeepSeekApi(
    private val okHttpClient: OkHttpClient,
) {

    companion object {
        const val BASE_URL = "https://api.deepseek.com"
        private val JSON = "application/json; charset=utf-8".toMediaType()

        /** 流式批量提交阈值（墨水屏：按段刷新，§4.5） */
        private const val STREAM_BATCH_CHARS = 200

        /** 流式空闲超时（秒，M5.9）：两次数据到达间隔上限；旧行为 readTimeout(0) 会无限等待 */
        private const val STREAM_IDLE_TIMEOUT_SECONDS = 90L

        /** 流式连接心跳（秒，M6.2）：HTTP/2 半开连接探测，配合看门狗收尾 */
        private const val STREAM_PING_SECONDS = 20L

        /** 联网来源随正文附加上限（M5.7：引用块版式；去重后取前 N 条） */
        private const val MAX_SOURCES = 5
    }

    /** 一次生成的结果（text = 成功；human != null = 失败，text 为可展示文案） */
    data class ApiOutcome(
        val content: String = "",
        val reasoning: String = "",
        val promptTokens: Int? = null,
        val completionTokens: Int? = null,
        /** 缓存命中 / 未命中输入 tokens（M5.6；usage.prompt_cache_*） */
        val cacheHitTokens: Int? = null,
        val cacheMissTokens: Int? = null,
        /** 思考时长（ms）；仅流式可测（首正文抵达 − 请求发出） */
        val thinkMs: Long? = null,
        val human: ApiErrorMapper.HumanError? = null,
    ) {
        val ok: Boolean get() = human == null
    }

    private data class RawResult(
        /** 200 = 成功响应；其它 = HTTP 状态码；null 且 ioError != null = IO 异常 */
        val code: Int? = null,
        val retryAfterMs: Long? = null,
        val content: String = "",
        val reasoning: String = "",
        val promptTokens: Int? = null,
        val completionTokens: Int? = null,
        val cacheHitTokens: Int? = null,
        val cacheMissTokens: Int? = null,
        val thinkMs: Long? = null,
        val parseFailed: Boolean = false,
        /** 服务端返回体片段（M6.2：把「模型不支持图片」这类错误翻译成人话） */
        val detail: String? = null,
        val ioError: IOException? = null,
    )

    // —— 速率限制：≤2 次/秒 ——
    private var lastRequestAt = 0L

    private suspend fun acquireRate() {
        val wait = lastRequestAt + 500 - System.currentTimeMillis()
        if (wait > 0) delay(wait)
        lastRequestAt = System.currentTimeMillis()
    }

    /**
     * 普通对话（§4.5 装配规则）。
     * @param baseUrl 供应商端点（0.9.7；内置 = [BASE_URL]，自定义 = ModelProvider.baseUrl，已去尾斜杠）
     * @param officialThinking 是否发送官方 `thinking` 开关（0.9.7；仅内置供应商）
     * @param supportsReasoning 自定义供应商是否接受 `reasoning_effort`（0.9.7；内置忽略该参数）
     * @param extraHeaders 供应商额外请求头（0.9.8；OpenCode 的 x-opencode-session / User-Agent）
     * @param onBatch 流式批量回调（content 全文, reasoning 全文）——注意在 IO 协程中调用
     * @param onPhase 阶段回调（连接 → 等待首字 → 接收中；M6.2，用于 UI 分相提示）
     * @param onSignal 收到任意数据字节（含 SSE 心跳/注释行）时回调——[GenerationTracker] 续命用
     * @param deadlineAt 整轮截止时间（毫秒时间戳；重试共享同一预算，M6.2）
     */
    suspend fun chatCompletions(
        apiKey: String,
        model: String,
        messages: List<JsonObject>,
        stream: Boolean,
        thinkingEnabled: Boolean,
        effort: String?,
        baseUrl: String = BASE_URL,
        officialThinking: Boolean = true,
        supportsReasoning: Boolean = false,
        extraHeaders: Map<String, String> = emptyMap(),
        onBatch: (suspend (content: String, reasoning: String) -> Unit)? = null,
        onPhase: ((StreamPhase) -> Unit)? = null,
        onSignal: (() -> Unit)? = null,
        deadlineAt: Long = System.currentTimeMillis() + StreamTimeouts.TOTAL_MS,
    ): ApiOutcome = withContext(Dispatchers.IO) {
        acquireRate()
        var attempt = 0
        while (true) {
            attempt++
            onPhase?.invoke(StreamPhase.CONNECTING)
            val raw = try {
                doChat(
                    apiKey, model, messages, stream, thinkingEnabled, effort,
                    baseUrl, officialThinking, supportsReasoning, extraHeaders,
                    onBatch, onPhase, onSignal, deadlineAt,
                )
            } catch (e: IOException) {
                RawResult(ioError = e)
            }
            // 用户中止优先：携带半截内容抛出，绝不进入重试（§2.2 状态机）
            if (!coroutineContext.isActive) {
                throw ChatCanceledException(raw.content, raw.reasoning, raw.thinkMs)
            }
            // M5.9：已有半截内容不重试（避免丢弃已收内容并从头重复生成）；超时类错误最多重试 1 次
            val hasContent = raw.content.isNotEmpty() || raw.reasoning.isNotEmpty()
            val isTimeout = raw.ioError?.isTimeoutIo() == true
            val plan = RetryPolicy.plan(attempt, raw.code, raw.retryAfterMs)
            // M6.2：重试也要吃整轮预算——退避后已超时就别再等了，直接把失败交出去
            val retryFitsBudget = System.currentTimeMillis() + plan.delayMs < deadlineAt
            if (retryFitsBudget && RetryPolicy.shouldRetry(plan, hasContent, isTimeout, attempt)) {
                delay(plan.delayMs)
                continue
            }
            return@withContext toOutcome(raw)
        }
        @Suppress("UNREACHABLE_CODE")
        toOutcome(RawResult())
    }

    /**
     * 联网搜索对话（A.4 实测修订：/responses 的 web_search 已于 2026-09-10 随 V4.1 下线，
     * 改走 Anthropic 兼容端点 POST /anthropic/v1/messages + 服务端 web_search_20250305；非流式）。
     * - 工具声明 {"type":"web_search_20250305","name":"web_search","max_uses":5}，服务端执行；
     * - 回应 content[] 含 text / server_tool_use / web_search_tool_result 块，来源随正文附加；
     * - 请求体与 0.9.6 保持一致（0.9.7 不为联网分支新增未经验证的 thinking / effort 字段）；
     * - 重试 / 中止策略与 chatCompletions 一致。
     */
    suspend fun anthropicMessages(
        apiKey: String,
        model: String,
        messages: List<JsonObject>,
    ): ApiOutcome = withContext(Dispatchers.IO) {
        acquireRate()
        var attempt = 0
        while (true) {
            attempt++
            val raw = try {
                doAnthropicMessages(apiKey, model, messages)
            } catch (e: IOException) {
                RawResult(ioError = e)
            }
            // 用户中止优先（同 chat 路径）
            if (!coroutineContext.isActive) {
                throw ChatCanceledException(raw.content, raw.reasoning, raw.thinkMs)
            }
            // M5.9：同 chat 路径——半截不重试；超时最多重试 1 次
            val hasContent = raw.content.isNotEmpty() || raw.reasoning.isNotEmpty()
            val isTimeout = raw.ioError?.isTimeoutIo() == true
            val plan = RetryPolicy.plan(attempt, raw.code, raw.retryAfterMs)
            if (RetryPolicy.shouldRetry(plan, hasContent, isTimeout, attempt)) {
                delay(plan.delayMs)
                continue
            }
            return@withContext toOutcome(raw)
        }
        @Suppress("UNREACHABLE_CODE")
        toOutcome(RawResult())
    }

    private suspend fun doAnthropicMessages(
        apiKey: String,
        model: String,
        messages: List<JsonObject>,
    ): RawResult {
        // 内部装配（OpenAI 风格）→ Anthropic Messages 格式：
        // system 提升为顶层字段；user / assistant 的 content 转为 [{type:"text"}] 内容块
        var systemPrompt: String? = null
        val anthMessages = JsonArray()
        messages.forEach { m ->
            val role = m.get("role")?.asString ?: return@forEach
            val raw = m.get("content")
            val text = raw?.takeIf { it.isJsonPrimitive }?.asString ?: ""
            if (role == "system") {
                systemPrompt = text
            } else {
                anthMessages.add(JsonObject().apply {
                    addProperty("role", role)
                    add("content", JsonArray().apply {
                        add(JsonObject().apply {
                            addProperty("type", "text")
                            addProperty("text", text)
                        })
                    })
                })
            }
        }
        val body = JsonObject().apply {
            addProperty("model", model)
            addProperty("max_tokens", 4096)
            systemPrompt?.takeIf { it.isNotBlank() }?.let { addProperty("system", it) }
            add("messages", anthMessages)
            // 服务端联网搜索（唯一仍受支持的内置搜索入口；§2.1 C1 / A.4）
            add("tools", JsonArray().apply {
                add(JsonObject().apply {
                    addProperty("type", "web_search_20250305")
                    addProperty("name", "web_search")
                    addProperty("max_uses", 5)
                })
            })
        }
        val req = Request.Builder()
            .url("$BASE_URL/anthropic/v1/messages")
            .header("x-api-key", apiKey)
            .header("Authorization", "Bearer $apiKey")
            .header("anthropic-version", "2023-06-01")
            .header("Content-Type", "application/json")
            .post(body.toString().toRequestBody(JSON))
            .build()

        val call = okHttpClient.newCall(req)
        Log.w("ink-http", "→ POST /anthropic/v1/messages | " + body.toString().take(1200))
        val cancelWatcher = CoroutineScope(coroutineContext).launch(start = CoroutineStart.UNDISPATCHED) {
            try {
                awaitCancellation()
            } finally {
                call.cancel()
            }
        }
        try {
            call.execute().use { resp ->
                if (!resp.isSuccessful) {
                    val detail = resp.body?.string()?.take(2000) ?: ""
                    Log.w("ink-http", "← POST /anthropic/v1/messages ${resp.code} | " + detail)
                    val retryAfterMs = resp.header("Retry-After")?.let { h ->
                        h.toLongOrNull()?.times(1000)
                            ?: h.toDoubleOrNull()?.times(1000)?.toLong()
                    }
                    return RawResult(code = resp.code, retryAfterMs = retryAfterMs, detail = detail)
                }
                val respBody = resp.body?.string() ?: ""
                Log.w("ink-http", "← POST /anthropic/v1/messages 200 | " + respBody.take(4000))
                return parseAnthropic(respBody)
            }
        } finally {
            cancelWatcher.cancel()
        }
    }

    /** 余额查询（A.6；手动/启动刷新触发，不参与重试循环） */
    suspend fun queryBalance(apiKey: String): BalanceSnapshot? = withContext(Dispatchers.IO) {
        try {
            val req = Request.Builder()
                .url("$BASE_URL/user/balance")
                .header("Authorization", "Bearer $apiKey")
                .get()
                .build()
            okHttpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@withContext null
                val obj = JsonParser.parseString(resp.body?.string() ?: return@withContext null).asJsonObject
                val info = obj.getAsJsonArray("balance_infos")?.firstOrNull()?.asJsonObject
                BalanceSnapshot(
                    available = obj.get("is_available")?.asBoolean ?: false,
                    currency = info?.get("currency")?.asString ?: "CNY",
                    totalBalance = info?.get("total_balance")?.asString ?: "0",
                    grantedBalance = info?.get("granted_balance")?.takeIf { !it.isJsonNull }?.asString,
                    toppedUpBalance = info?.get("topped_up_balance")?.takeIf { !it.isJsonNull }?.asString,
                    fetchedAt = System.currentTimeMillis(),
                )
            }
        } catch (t: Throwable) {
            null
        }
    }

    /** 模型列表（A.7；官方 ID 含 deepseek 即纳入，避免 ID 变更导致下拉为空；
     *  自定义供应商 filterDeepSeek=false，原样返回 /models 的 data[].id） */
    suspend fun listModels(
        apiKey: String,
        baseUrl: String = BASE_URL,
        filterDeepSeek: Boolean = true,
    ): List<String>? = withContext(Dispatchers.IO) {
        try {
            val req = Request.Builder()
                .url("${baseUrl.trimEnd('/')}/models")
                .header("Authorization", "Bearer $apiKey")
                .get()
                .build()
            okHttpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@withContext null
                val obj = JsonParser.parseString(resp.body?.string() ?: return@withContext null).asJsonObject
                obj.getAsJsonArray("data")
                    ?.mapNotNull { it.asJsonObject.get("id")?.asString }
                    ?.filter { !filterDeepSeek || it.contains("deepseek", ignoreCase = true) }
                    ?: emptyList()
            }
        } catch (t: Throwable) {
            null
        }
    }
    /**
     * 图片上传（A.5：POST /files，multipart，purpose=user_data）。
     * 成功返回 file_id；失败返回 null（调用方转文案）。
     */
    suspend fun uploadFile(
        apiKey: String,
        fileName: String,
        fileBody: RequestBody,
    ): String? = withContext(Dispatchers.IO) {
        try {
            val multipart = MultipartBody.Builder()
                .setType(MultipartBody.FORM)
                .addFormDataPart("purpose", "user_data")
                .addFormDataPart("file", fileName, fileBody)
                .build()
            val req = Request.Builder()
                .url("$BASE_URL/files")
                .header("Authorization", "Bearer $apiKey")
                .post(multipart)
                .build()
            // 大文件上传放宽写超时（≤64MiB，A.5）；上传可能超过基座 callTimeout → 清零
            val client = okHttpClient.newBuilder()
                .writeTimeout(5, TimeUnit.MINUTES)
                .callTimeout(0, TimeUnit.MILLISECONDS)
                .build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@withContext null
                val obj = JsonParser.parseString(resp.body?.string() ?: return@withContext null).asJsonObject
                obj.get("id")?.takeIf { !it.isJsonNull }?.asString
                    ?: obj.get("file_id")?.takeIf { !it.isJsonNull }?.asString
            }
        } catch (t: Throwable) {
            null
        }
    }

    // —— 内部实现 ——

    private suspend fun doChat(
        apiKey: String,
        model: String,
        messages: List<JsonObject>,
        stream: Boolean,
        thinkingEnabled: Boolean,
        effort: String?,
        baseUrl: String,
        officialThinking: Boolean,
        supportsReasoning: Boolean,
        extraHeaders: Map<String, String>,
        onBatch: (suspend (String, String) -> Unit)?,
        onPhase: ((StreamPhase) -> Unit)?,
        onSignal: (() -> Unit)?,
        deadlineAt: Long,
    ): RawResult {
        // 请求体装配抽为纯函数（0.9.7；见 ChatRequestBuilder——按供应商能力决定 thinking / reasoning_effort）
        val body = ChatRequestBuilder.build(
            model = model,
            messages = messages,
            stream = stream,
            thinkingEnabled = thinkingEnabled,
            effort = effort,
            officialThinking = officialThinking,
            supportsReasoning = supportsReasoning,
        )
        val chatUrl = "${baseUrl.trimEnd('/')}/chat/completions"

        val reqBuilder = Request.Builder()
            .url(chatUrl)
            .header("Authorization", "Bearer $apiKey")
            .header("Content-Type", "application/json")
        // 0.9.8：OpenCode 等网关要求客户端自报 UA + 每会话稳定 x-opencode-session；
        // 非 OpenCode 供应 extraHeaders 为空，不会把会话头发给别家。
        extraHeaders.forEach { (k, v) -> reqBuilder.header(k, v) }
        val req = reqBuilder.post(body.toString().toRequestBody(JSON)).build()

        // M5.9：流式 = 90s 空闲超时（两次数据到达间隔上限），链路假死时主动断开并按策略重试；
        // 旧行为 readTimeout(0) 会无限等待 → 表现为「AI 无响应」。
        // M6.2：再加 20s pingInterval（HTTP/2 半开连接探测）与看门狗三道闸（首包/静默/整轮）——
        // 服务端只吐 SSE 心跳却不给内容时，readTimeout 永远不触发，看门狗负责收尾。
        // 流式总时长可能很长：显式清零 callTimeout（避免继承基座 240s 掐断长回答）。
        val client = if (stream) {
            okHttpClient.newBuilder()
                .readTimeout(STREAM_IDLE_TIMEOUT_SECONDS, TimeUnit.SECONDS)
                .pingInterval(STREAM_PING_SECONDS, TimeUnit.SECONDS)
                .callTimeout(0, TimeUnit.MILLISECONDS)
                .build()
        } else {
            okHttpClient
        }

        val requestStartAt = SystemClock.elapsedRealtime()
        val startedAtMs = System.currentTimeMillis()
        val clock = StreamClock(startedAtMs)
        val call = client.newCall(req)
        // 中止杆：当前协程被取消时立即打断阻塞中的网络 IO。
        // 子协程监听取消信号（awaitCancellation），在 finally 中 call.cancel()；
        // 不用 Job 完成回调——那要等阻塞中的读取结束，会形成死锁。
        val cancelWatcher = CoroutineScope(coroutineContext).launch(start = CoroutineStart.UNDISPATCHED) {
            try {
                awaitCancellation()
            } finally {
                call.cancel()
            }
        }
        // 看门狗（M6.2）：首包 45s / 静默 45s / 整轮 deadlineAt —— 任一触发就打断 IO，
        // 由 parseStream 的 catch 把 StreamTimeoutException 带出来（不再无限转圈）。
        val watchdog = CoroutineScope(coroutineContext).launch(start = CoroutineStart.DEFAULT) {
            while (true) {
                delay(StreamTimeouts.TICK_MS)
                val v = StreamWatchdog.verdict(
                    now = System.currentTimeMillis(),
                    startedAt = startedAtMs,
                    firstSignalAt = clock.firstSignalAt,
                    lastSignalAt = clock.lastSignalAt,
                    deadlineAt = deadlineAt,
                )
                if (v != null) {
                    clock.timeoutKind = v
                    call.cancel()
                    return@launch
                }
            }
        }
        try {
            Log.w("ink-http", "→ POST $chatUrl | " + body.toString().take(1200))
            call.execute().use { resp ->
                if (!resp.isSuccessful) {
                    val detail = resp.body?.string()?.take(2000) ?: ""
                    Log.w("ink-http", "← POST $chatUrl ${resp.code} | $detail")
                    val retryAfterMs = resp.header("Retry-After")?.let { h ->
                        h.toLongOrNull()?.times(1000)
                            ?: h.toDoubleOrNull()?.times(1000)?.toLong()
                    }
                    return RawResult(code = resp.code, retryAfterMs = retryAfterMs, detail = detail)
                }
                // 响应头到达 = 已连上，进入「等待首字」；之后只要没有新字节，静默闸开始计时
                clock.touch()
                onSignal?.invoke()
                onPhase?.invoke(StreamPhase.WAITING_FIRST)
                return if (stream) {
                    val reader = resp.body?.charStream()?.buffered()
                        ?: return RawResult(code = 200, parseFailed = true)
                    parseStream(reader, onBatch, requestStartAt, clock, onPhase, onSignal)
                } else {
                    parseNonStream(resp.body?.string() ?: "")
                }
            }
            @Suppress("UNREACHABLE_CODE")
            return RawResult(code = 200, parseFailed = true)
        } finally {
            cancelWatcher.cancel()
            watchdog.cancel()
        }
    }

    /** chat/completions 非流式解析：choices[0].message */
    private fun parseNonStream(body: String): RawResult {
        return try {
            val obj = JsonParser.parseString(body).asJsonObject
            val msg = obj.getAsJsonArray("choices")?.firstOrNull()?.asJsonObject
                ?.get("message")?.takeIf { !it.isJsonNull }?.asJsonObject
            val usage = obj.get("usage")?.takeIf { !it.isJsonNull }?.asJsonObject
            RawResult(
                code = 200,
                content = msg?.get("content")?.takeIf { !it.isJsonNull }?.asString ?: "",
                reasoning = msg?.get("reasoning_content")?.takeIf { !it.isJsonNull }?.asString ?: "",
                promptTokens = usage.intOrNull("prompt_tokens"),
                completionTokens = usage.intOrNull("completion_tokens"),
                cacheHitTokens = usage.intOrNull("prompt_cache_hit_tokens", "cache_hit_tokens"),
                cacheMissTokens = usage.intOrNull("prompt_cache_miss_tokens", "cache_miss_tokens"),
            )
        } catch (t: Throwable) {
            RawResult(code = 200, parseFailed = true)
        }
    }

    /**
     * Anthropic Messages 非流式解析：
     * content[] 块 → text（正文）/ thinking（思维链）/ web_search_tool_result（来源）。
     * 来源随正文附「引用块」清单（M5.7 版式）：——参考来源—— + [n] 标题 + URL，逐条两行；
     * URL 去重、标题缺省取域名；上限 [MAX_SOURCES] 条（墨水屏阅读友好）。
     */
    private fun parseAnthropic(body: String): RawResult {
        return try {
            val obj = JsonParser.parseString(body).asJsonObject
            val content = StringBuilder()
            val reasoning = StringBuilder()
            /** 来源（标题 to URL；标题缺省已回退为域名） */
            val sources = mutableListOf<Pair<String, String>>()
            val seenUrls = mutableSetOf<String>()
            obj.getAsJsonArray("content")?.forEach { item ->
                val c = item.asJsonObject
                when (c.get("type")?.asString) {
                    "text" -> c.get("text")?.takeIf { !it.isJsonNull }?.asString?.let(content::append)
                    "thinking" -> (c.get("thinking") ?: c.get("reasoning") ?: c.get("text"))
                        ?.takeIf { !it.isJsonNull }?.asString?.let(reasoning::append)
                    "web_search_tool_result" -> {
                        c.getAsJsonArray("content")?.forEach resultLoop@{ r ->
                            if (sources.size >= MAX_SOURCES || r.isJsonNull) return@resultLoop
                            val ro = r.asJsonObject
                            val url = ro.get("url")?.takeIf { !it.isJsonNull }?.asString ?: return@resultLoop
                            if (!seenUrls.add(url)) return@resultLoop // M5.7：同 URL 去重
                            val title = ro.get("title")?.takeIf { !it.isJsonNull }?.asString
                                ?.trim()?.takeIf { it.isNotEmpty() } ?: domainOf(url)
                            sources += title to url
                        }
                    }
                }
            }
            val text = if (sources.isEmpty()) {
                content.toString()
            } else {
                buildString {
                    append(content)
                    append("\n\n> ——参考来源——")
                    sources.forEachIndexed { i, (title, url) ->
                        append("\n> [").append(i + 1).append("] ").append(title)
                        append("\n> ").append(url)
                    }
                }
            }
            val usage = obj.get("usage")?.takeIf { !it.isJsonNull }?.asJsonObject
            val inputTokens = usage.intOrNull("input_tokens", "prompt_tokens")
            val hitTokens = usage.intOrNull("cache_read_input_tokens", "prompt_cache_hit_tokens")
            RawResult(
                code = 200,
                content = text,
                reasoning = reasoning.toString(),
                promptTokens = inputTokens,
                completionTokens = usage.intOrNull("output_tokens", "completion_tokens"),
                cacheHitTokens = hitTokens,
                cacheMissTokens = usage.intOrNull("cache_miss_tokens", "prompt_cache_miss_tokens")
                    ?: inputTokens?.let { p -> hitTokens?.let { h -> (p - h).coerceAtLeast(0) } },
            )
        } catch (t: Throwable) {
            RawResult(code = 200, parseFailed = true)
        }
    }

    private suspend fun parseStream(
        reader: BufferedReader,
        onBatch: (suspend (String, String) -> Unit)?,
        requestStartAt: Long,
        clock: StreamClock,
        onPhase: ((StreamPhase) -> Unit)?,
        onSignal: (() -> Unit)?,
    ): RawResult {
        val content = StringBuilder()
        val reasoning = StringBuilder()
        var promptTokens: Int? = null
        var completionTokens: Int? = null
        var cacheHitTokens: Int? = null
        var cacheMissTokens: Int? = null
        var firstContentAt: Long? = null
        var lastEmit = 0
        try {
            for (line in reader.lineSequence()) {
                // 任意非空行（含 `: keep-alive` 注释、空 data 帧）都算活动：给看门狗续命。
                // 注意：续命不等于有内容——只有解析出正文/思维链才把阶段推到 STREAMING。
                if (line.isNotEmpty()) {
                    clock.touch()
                    onSignal?.invoke()
                }
                val chunk = StreamParser.parseSseLine(line) ?: continue
                if (!chunk.content.isNullOrEmpty() || !chunk.reasoning.isNullOrEmpty()) {
                    clock.markStreaming()
                    onPhase?.invoke(StreamPhase.STREAMING)
                }
                chunk.content?.let {
                    if (it.isNotEmpty() && firstContentAt == null) {
                        firstContentAt = SystemClock.elapsedRealtime()
                    }
                    content.append(it)
                }
                chunk.reasoning?.let(reasoning::append)
                chunk.usage?.let { u ->
                    promptTokens = u.intOrNull("prompt_tokens") ?: promptTokens
                    completionTokens = u.intOrNull("completion_tokens") ?: completionTokens
                    cacheHitTokens = u.intOrNull("prompt_cache_hit_tokens", "cache_hit_tokens") ?: cacheHitTokens
                    cacheMissTokens = u.intOrNull("prompt_cache_miss_tokens", "cache_miss_tokens") ?: cacheMissTokens
                }
                if (onBatch != null) {
                    val total = content.length + reasoning.length
                    val paragraph = content.endsWith("\n\n") || reasoning.endsWith("\n\n")
                    if (total - lastEmit >= STREAM_BATCH_CHARS || paragraph) {
                        lastEmit = total
                        onBatch(content.toString(), reasoning.toString())
                    }
                }
            }
        } catch (e: IOException) {
            // 流中断（含用户中止 / 看门狗打断）：保留已收内容，按失败处理（内容不丢）。
            // 若是看门狗触发，把原因换成可诊断的 StreamTimeoutException（决定用户文案）。
            val timeout = clock.timeoutKind
            return RawResult(
                code = 200,
                content = content.toString(),
                reasoning = reasoning.toString(),
                promptTokens = promptTokens,
                completionTokens = completionTokens,
                cacheHitTokens = cacheHitTokens,
                cacheMissTokens = cacheMissTokens,
                thinkMs = thinkDuration(firstContentAt, reasoning, requestStartAt),
                ioError = if (timeout != null) StreamTimeoutException(timeout) else e,
            )
        }
        onBatch?.invoke(content.toString(), reasoning.toString())
        return RawResult(
            code = 200,
            content = content.toString(),
            reasoning = reasoning.toString(),
            promptTokens = promptTokens,
            completionTokens = completionTokens,
            cacheHitTokens = cacheHitTokens,
            cacheMissTokens = cacheMissTokens,
            thinkMs = thinkDuration(firstContentAt, reasoning, requestStartAt),
        )
    }

    /** 思考时长：确有思维链内容时记录（首正文抵达 − 请求发出）；无信号返回 null */
    private fun thinkDuration(firstContentAt: Long?, reasoning: CharSequence, requestStartAt: Long): Long? =
        if (firstContentAt != null && reasoning.isNotEmpty()) firstContentAt - requestStartAt else null

    private fun toOutcome(raw: RawResult): ApiOutcome = when {
        raw.ioError != null -> ApiOutcome(
            content = raw.content,
            reasoning = raw.reasoning,
            thinkMs = raw.thinkMs,
            human = ApiErrorMapper.fromIo(raw.ioError),
        )
        raw.parseFailed -> ApiOutcome(human = ApiErrorMapper.fromParse())
        raw.code != 200 -> ApiOutcome(human = ApiErrorMapper.fromHttp(raw.code ?: 0, raw.detail))
        else -> {
            // 缓存未命中缺省推导：命中已知而未命中未知时 = 输入 − 命中（兼容端点/旧响应兜底）
            val miss = raw.cacheMissTokens
                ?: raw.promptTokens?.let { p -> raw.cacheHitTokens?.let { h -> (p - h).coerceAtLeast(0) } }
            ApiOutcome(
                content = raw.content,
                reasoning = raw.reasoning,
                promptTokens = raw.promptTokens,
                completionTokens = raw.completionTokens,
                cacheHitTokens = raw.cacheHitTokens,
                cacheMissTokens = miss,
                thinkMs = raw.thinkMs,
            )
        }
    }
}

/**
 * 用户中止（停止按钮）时抛出，携带未完成内容。
 * 是 CancellationException 子类：结构化并发语义不变，但上层可在落库时回收半截内容（§2.2）。
 */
class ChatCanceledException(
    val content: String = "",
    val reasoning: String = "",
    val thinkMs: Long? = null,
) : CancellationException("generation canceled by user")

/** 宽容取整型字段（多候选键、容忍 null 节点）；M5.6 供 usage 解析（缓存命中/未命中） */
private fun JsonObject?.intOrNull(vararg keys: String): Int? {
    if (this == null) return null
    keys.forEach { k ->
        val v = get(k) ?: return@forEach
        if (!v.isJsonNull) return v.asInt
    }
    return null
}

/** 从 URL 提取域名（来源标题缺省回退；M5.7） */
private fun domainOf(url: String): String =
    url.substringAfter("://", url).substringBefore('/').ifEmpty { url }