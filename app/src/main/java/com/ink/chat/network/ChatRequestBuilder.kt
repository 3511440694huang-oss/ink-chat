package com.ink.chat.network

import com.google.gson.JsonArray
import com.google.gson.JsonObject

/**
 * `/chat/completions` 请求体装配（0.9.7 抽成纯函数，便于 JVM 单测；不依赖 Android）。
 *
 * 字段顺序固定：model → messages → stream → stream_options? → thinking? → reasoning_effort?。
 * 思考参数按供应商能力分支（契约 §4 表格）：
 * - 官方（[officialThinking] = true）：始终带 `thinking`；开启且 effort 非空时带 `reasoning_effort`；
 * - 自定义（[officialThinking] = false）且 [supportsReasoning] = true：只有开启且 effort 非空时带 `reasoning_effort`；
 * - 自定义不支持思考参数：两者都不传（服务端不认识会被拒）。
 *
 * 思考模式不传 temperature 系参数（A.2 红线）。
 */
object ChatRequestBuilder {

    /** UI 四档口径（ThinkLevel.effort）：非白名单值一律回落 low，避免服务端 400 */
    private val EFFORTS = setOf("low", "high", "max")

    fun build(
        model: String,
        messages: List<JsonObject>,
        stream: Boolean,
        thinkingEnabled: Boolean,
        effort: String?,
        officialThinking: Boolean,
        supportsReasoning: Boolean,
    ): JsonObject = JsonObject().apply {
        addProperty("model", model)
        add("messages", JsonArray().apply { messages.forEach { add(it) } })
        addProperty("stream", stream)
        if (stream) {
            // 流式：显式要求末段携带 usage（含缓存命中/未命中；OpenAI 兼容字段）
            add("stream_options", JsonObject().apply { addProperty("include_usage", true) })
        }
        if (officialThinking) {
            add(
                "thinking",
                JsonObject().apply {
                    addProperty("type", if (thinkingEnabled) "enabled" else "disabled")
                }
            )
            if (thinkingEnabled) addEffort(effort)
        } else if (supportsReasoning && thinkingEnabled) {
            addEffort(effort)
        }
    }

    private fun JsonObject.addEffort(effort: String?) {
        val value = effort?.trim()?.lowercase().orEmpty()
        if (value.isEmpty()) return
        // 白名单：只有 low / high / max 直传；历史脏值（"medium"、空串之外的任意串）回落 low
        addProperty("reasoning_effort", if (value in EFFORTS) value else "low")
    }
}
