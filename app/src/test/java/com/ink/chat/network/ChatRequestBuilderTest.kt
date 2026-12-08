package com.ink.chat.network

import com.google.gson.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * `/chat/completions` 请求体装配（0.9.7 契约 §4 表格）。
 *
 * 纯 JVM 测试：只碰 Gson，不依赖 Android。断言到完整 JSON 字符串，
 * 锁住字段顺序与「哪些参数不能出现」（thinking / reasoning_effort / temperature 系）。
 */
class ChatRequestBuilderTest {

    private val messages = listOf(
        JsonObject().apply {
            addProperty("role", "user")
            addProperty("content", "你好")
        }
    )

    private fun build(
        stream: Boolean = false,
        thinkingEnabled: Boolean = true,
        effort: String? = "low",
        officialThinking: Boolean = true,
        supportsReasoning: Boolean = false,
        model: String = "deepseek-flash",
    ): JsonObject = ChatRequestBuilder.build(
        model = model,
        messages = messages,
        stream = stream,
        thinkingEnabled = thinkingEnabled,
        effort = effort,
        officialThinking = officialThinking,
        supportsReasoning = supportsReasoning,
    )

    private val prefix =
        """{"model":"deepseek-flash","messages":[{"role":"user","content":"你好"}],"stream":false"""

    /** 场景 1：官方 + 开启 + effort=low/high/max → thinking.enabled + 对应 reasoning_effort */
    @Test
    fun `官方开启时带 thinking 与 reasoning_effort`() {
        listOf("low", "high", "max").forEach { effort ->
            val body = build(effort = effort)
            assertEquals(
                "$prefix,\"thinking\":{\"type\":\"enabled\"},\"reasoning_effort\":\"$effort\"}",
                body.toString(),
            )
        }
        assertEquals(
            "$prefix,\"thinking\":{\"type\":\"enabled\"},\"reasoning_effort\":\"low\"}",
            build(effort = "low").toString(),
        )
    }

    /** 场景 2：官方 + 关闭 → thinking.disabled，且不传 reasoning_effort */
    @Test
    fun `官方关闭时 thinking 为 disabled 且不传 effort`() {
        val body = build(thinkingEnabled = false, effort = "high")
        assertEquals("$prefix,\"thinking\":{\"type\":\"disabled\"}}", body.toString())
        assertFalse(body.has("reasoning_effort"))
    }

    /** 场景 3：自定义 + supportsReasoning=true + 开启 → 不传 thinking，只传 effort */
    @Test
    fun `自定义支持思考开启时只传 reasoning_effort`() {
        val body = build(
            effort = "high",
            officialThinking = false,
            supportsReasoning = true,
        )
        assertEquals("$prefix,\"reasoning_effort\":\"high\"}", body.toString())
        assertFalse(body.has("thinking"))
    }

    /** 场景 4：自定义 + supportsReasoning=true + 关闭 → 两者都不传 */
    @Test
    fun `自定义支持思考关闭时两者都不传`() {
        val body = build(
            thinkingEnabled = false,
            effort = "high",
            officialThinking = false,
            supportsReasoning = true,
        )
        assertEquals("$prefix}", body.toString())
        assertFalse(body.has("thinking"))
        assertFalse(body.has("reasoning_effort"))
    }

    /** 场景 5：自定义 + supportsReasoning=false → 无论开关都不传思考参数 */
    @Test
    fun `自定义不支持思考时两者都不传`() {
        listOf(true, false).forEach { on ->
            val body = build(
                thinkingEnabled = on,
                effort = "max",
                officialThinking = false,
                supportsReasoning = false,
            )
            assertEquals("$prefix}", body.toString())
            assertFalse(body.has("thinking"))
            assertFalse(body.has("reasoning_effort"))
        }
    }

    /** 流式：stream=true 且带 stream_options.include_usage=true（顺序在 thinking 之前） */
    @Test
    fun `流式带 include_usage`() {
        val body = build(stream = true)
        assertEquals(
            """{"model":"deepseek-flash","messages":[{"role":"user","content":"你好"}],"stream":true,"stream_options":{"include_usage":true},"thinking":{"type":"enabled"},"reasoning_effort":"low"}""",
            body.toString(),
        )
        assertEquals(
            true,
            body.getAsJsonObject("stream_options").get("include_usage").asBoolean,
        )
    }

    /** 关闭档 / 摘要等场景：thinkingEnabled=false 时官方也只发 disabled，绝不带 effort */
    @Test
    fun `关闭档不传 effort`() {
        val body = build(thinkingEnabled = false, effort = "max")
        assertEquals("$prefix,\"thinking\":{\"type\":\"disabled\"}}", body.toString())
        assertFalse(body.has("reasoning_effort"))
    }

    /** effort 白名单：只接受 low/high/max，其它历史脏值回落 low（0.9.7 修正 ③） */
    @Test
    fun `effort 非法值回落 low`() {
        assertEquals(
            "$prefix,\"thinking\":{\"type\":\"enabled\"},\"reasoning_effort\":\"low\"}",
            build(effort = "turbo").toString(),
        )
        assertEquals("low", build(effort = "medium").get("reasoning_effort").asString)
        assertEquals("high", build(effort = " HIGH ").get("reasoning_effort").asString)
        assertEquals("max", build(effort = "max").get("reasoning_effort").asString)
        // 空白 effort = 不传（不是回落 low）
        assertFalse(build(effort = "   ").has("reasoning_effort"))
    }

    /** 思考模式不传 temperature 系参数（A.2 红线） */
    @Test
    fun `不传 temperature 系参数`() {
        val forbidden = setOf(
            "temperature", "top_p", "top_k", "presence_penalty", "frequency_penalty",
        )
        listOf(
            build(),
            build(stream = true),
            build(thinkingEnabled = false, officialThinking = false, supportsReasoning = true),
        ).forEach { body ->
            forbidden.forEach { key -> assertFalse("不应出现 $key", body.has(key)) }
        }
    }

    /** 自定义模型的 model 字段原样透传（不写死 deepseek-*） */
    @Test
    fun `model 原样透传`() {
        val body = build(model = "qwen3-max", officialThinking = false)
        assertEquals("qwen3-max", body.get("model").asString)
    }

    /** messages 顺序与内容不被改写 */
    @Test
    fun `messages 原样透传`() {
        val body = build()
        val arr = body.getAsJsonArray("messages")
        assertEquals(1, arr.size())
        val m = arr[0].asJsonObject
        assertEquals("user", m.get("role").asString)
        assertEquals("你好", m.get("content").asString)
        assertTrue(body.get("stream").isJsonPrimitive)
    }
}
