package com.ink.chat.network

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 服务端 400 错误体透出（0.9.8；OpenCode 网关排查用） */
class ApiErrorMapperTest {

    @Test
    fun `缺 x-opencode-session 时给明确提示`() {
        val e = ApiErrorMapper.fromHttp(
            400,
            """{"error":{"type":"MissingSessionID","message":"Request is missing x-opencode-session and cannot be routed efficiently."}}""",
        )
        assertTrue(e.text.contains("x-opencode-session"))
        assertTrue(e.text.contains("0.9.8"))
    }

    @Test
    fun `普通 400 透出服务端 message`() {
        val e = ApiErrorMapper.fromHttp(
            400,
            """{"error":{"message":"invalid request body: unknown field"}}""",
        )
        assertTrue(e.text.contains("invalid request body: unknown field"))
        assertFalse(e.text.contains("请求格式错误。"))
    }

    @Test
    fun `非 JSON 错误体也截断透出`() {
        val e = ApiErrorMapper.fromHttp(422, "upstream rejected the payload")
        assertTrue(e.text.contains("upstream rejected the payload"))
    }

    @Test
    fun `错误体过长时截断到 160 字`() {
        val long = "x".repeat(500)
        val e = ApiErrorMapper.fromHttp(400, long)
        assertTrue(e.text.length < 180)
    }
}
