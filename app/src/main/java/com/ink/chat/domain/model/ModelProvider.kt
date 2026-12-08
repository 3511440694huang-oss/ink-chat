package com.ink.chat.domain.model

/**
 * 模型供应商（0.9.7）。
 *
 * - 内置：DeepSeek 官方（[id] = [BUILTIN_ID]，Key 复用 AppSettings.apiKeyEnc，模型缓存取 models_cache）；
 * - 自定义：OpenAI 兼容端点（`GET {baseUrl}/models`、`POST {baseUrl}/chat/completions`），
 *   Key 密文 / 模型列表 / 拉取时间随 providers_json 一起持久化。
 *
 * [apiKeyEnc] 始终是 [com.ink.chat.data.datastore.CryptoManager] 的密文：UI 不得解密，
 * 只有 repo 层在发请求前短暂解密。
 */
data class ModelProvider(
    val id: String,
    val name: String,
    val baseUrl: String,
    val apiKeyEnc: String = "",
    val isBuiltin: Boolean = false,
    val supportsReasoning: Boolean = false,
    val models: List<String> = emptyList(),
    val fetchedAt: Long = 0L,
) {
    /** 是否已保存 Key（只看密文非空，不解密） */
    val hasKey: Boolean get() = apiKeyEnc.isNotBlank()

    /** 是否 OpenCode 网关（opencode.ai / 子域）：需要 x-opencode-session 会话头 */
    val isOpenCode: Boolean get() = isOpenCodeHost(baseUrl)

    /**
     * OpenCode 网关的请求头（0.9.8）：
     * - `x-opencode-session`：每段会话稳定、会话之间不同，缺了会 400 MissingSessionID；
     * - `User-Agent`：OpenCode 要求客户端自报身份，不要用 SDK/HTTP 库的默认值。
     * 非 OpenCode 供应返回空 Map，不会把会话头发给别家。
     */
    fun sessionHeaders(sessionId: String, userAgent: String): Map<String, String> {
        if (!isOpenCode || sessionId.isBlank()) return emptyMap()
        return linkedMapOf<String, String>().apply {
            put("x-opencode-session", sessionId)
            if (userAgent.isNotBlank()) put("User-Agent", userAgent)
        }
    }

    companion object {
        const val BUILTIN_ID = "deepseek"
        const val BUILTIN_NAME = "DeepSeek 官方"
        const val BUILTIN_BASE_URL = "https://api.deepseek.com"

        /** 内置官方供应商（支持 thinking / reasoning_effort 参数） */
        fun builtin(
            apiKeyEnc: String,
            models: List<String> = emptyList(),
            fetchedAt: Long = 0L,
        ): ModelProvider = ModelProvider(
            id = BUILTIN_ID,
            name = BUILTIN_NAME,
            baseUrl = BUILTIN_BASE_URL,
            apiKeyEnc = apiKeyEnc,
            isBuiltin = true,
            supportsReasoning = true,
            models = models,
            fetchedAt = fetchedAt,
        )

        /**
         * 规整 Base URL：去首尾空白、缺 scheme 补 `https://`、去尾部 `/`。
         * 只接受 http / https 且必须有非空 host；其它（ftp、file、空串、带空白、端口非法…）返回 null。
         */
        fun normalizeBaseUrl(raw: String): String? {
            val text = raw.trim()
            if (text.isEmpty() || text.any { it.isWhitespace() }) return null

            // 声明了 scheme 就必须是 http(s)；没声明则默认 https
            val sep = text.indexOf("://")
            val declaredScheme = if (sep > 0) text.substring(0, sep).lowercase() else null
            if (declaredScheme != null && declaredScheme != "http" && declaredScheme != "https") return null
            val withScheme = if (declaredScheme == null) "https://$text" else text

            val normalized = withScheme.trimEnd('/')
            val schemeEnd = normalized.indexOf("://")
            if (schemeEnd <= 0) return null
            val scheme = normalized.substring(0, schemeEnd).lowercase()
            val rest = normalized.substring(schemeEnd + 3)
            if (rest.isEmpty()) return null

            val authority = rest.substringBefore('/')
            if (!isValidAuthority(authority)) return null
            // scheme 统一小写；host/path 原样保留（用户可能填内网域名大小写敏感路径）
            return normalizeOpenCodeBase("$scheme://$rest")
        }

        /** 是否 OpenCode 网关主机（只认官方域名，避免把会话头发给任意中转） */
        private fun isOpenCodeHost(url: String): Boolean {
            val host = runCatching { java.net.URI(url).host?.lowercase() }.getOrNull() ?: return false
            return host == "opencode.ai" || host.endsWith(".opencode.ai")
        }

        /**
         * OpenCode 的 Base URL 修复（0.9.8）：
         * 官方有两套路径布局，用户常只填到根（/zen/go、/inference/go）。这里把常见根补全，
         * 已带完整 /v1 或 /openai/v1 的原样保留；顺手去掉误粘贴的 /chat/completions 后缀。
         * 例：
         * - https://opencode.ai/zen/go        → https://opencode.ai/zen/go/v1
         * - https://opencode.ai/inference/go  → https://opencode.ai/inference/go/openai/v1
         * - https://opencode.ai/zen/v1/chat/completions → .../zen/v1
         */
        private fun normalizeOpenCodeBase(url: String): String {
            val uri = runCatching { java.net.URI(url) }.getOrNull() ?: return url
            val host = uri.host?.lowercase() ?: return url
            if (host != "opencode.ai" && !host.endsWith(".opencode.ai")) return url
            var path = uri.path.orEmpty().trimEnd('/')
            if (path.endsWith("/chat/completions")) path = path.removeSuffix("/chat/completions")
            path = when (path) {
                "/zen", "/zen/go" -> "$path/v1"
                "/inference" -> "/inference/openai/v1"
                "/inference/go" -> "/inference/go/openai/v1"
                else -> path
            }
            val port = if (uri.port > 0) ":${uri.port}" else ""
            return "${uri.scheme.lowercase()}://$host$port$path"
        }

        /** authority（host 或 host:port 或 [IPv6]:port）合法性 */
        private fun isValidAuthority(authority: String): Boolean {
            if (authority.isEmpty() || authority.contains('@')) return false
            // IPv6 字面量 [::1]:8080
            if (authority.startsWith("[")) {
                val end = authority.indexOf(']')
                if (end <= 1) return false
                if (!authority.substring(1, end).all { isHostChar(it) || it == ':' }) return false
                val tail = authority.substring(end + 1)
                return tail.isEmpty() || (tail.startsWith(":") && isValidPort(tail.substring(1)))
            }
            val colon = authority.lastIndexOf(':')
            val host: String
            if (colon >= 0) {
                if (!isValidPort(authority.substring(colon + 1))) return false
                host = authority.substring(0, colon)
            } else {
                host = authority
            }
            return host.isNotEmpty() && host.all { isHostChar(it) }
        }

        private fun isHostChar(c: Char): Boolean =
            c.isLetterOrDigit() || c == '.' || c == '-' || c == '_'

        private fun isValidPort(port: String): Boolean {
            if (port.isEmpty() || port.length > 5 || port.any { !it.isDigit() }) return false
            return port.toIntOrNull()?.let { it in 1..65535 } == true
        }
    }
}
