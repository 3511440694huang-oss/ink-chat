package com.ink.chat.network

import com.google.gson.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * SSE 解析与心跳容错（M6.2）。
 *
 * 关注点：服务端有时只吐 `: keep-alive` 注释行或空帧，旧实现把它们当「无数据」跳过，
 * 但只要 socket 没断，界面就会一直停「正在思考」。这里锁住两点：
 * 1) 注释/空帧不会被误解析成内容；
 * 2) `[DONE]` 与 usage 末帧仍按原语义解析。
 */
class StreamParserTest {

    @Test
    fun `心跳注释行不算内容`() {
        assertNull(StreamParser.parseSseLine(": keep-alive"))
        assertNull(StreamParser.parseSseLine(""))
        assertNull(StreamParser.parseSseLine("event: message"))
        assertNull(StreamParser.parseSseLine("data:"))
    }

    @Test
    fun `正文增量解析`() {
        val chunk = StreamParser.parseSseLine(
            """data: {"choices":[{"delta":{"content":"你好"},"finish_reason":null}]}"""
        )
        assertEquals("你好", chunk?.content)
        assertNull(chunk?.reasoning)
    }

    @Test
    fun `思维链与正文分开`() {
        val chunk = StreamParser.parseSseLine(
            """data: {"choices":[{"delta":{"reasoning_content":"先想"}}]}"""
        )
        assertEquals("先想", chunk?.reasoning)
        assertNull(chunk?.content)
    }

    @Test
    fun `DONE 帧带 stop`() {
        val chunk = StreamParser.parseSseLine("data: [DONE]")
        assertEquals("stop", chunk?.finishReason)
    }

    @Test
    fun `usage 末帧可解析`() {
        val chunk = StreamParser.parseSseLine(
            """data: {"choices":[],"usage":{"prompt_tokens":10,"completion_tokens":5,"prompt_cache_hit_tokens":8}}"""
        )
        val usage: JsonObject = chunk?.usage ?: throw AssertionError("usage 丢了")
        assertEquals(10, usage.get("prompt_tokens").asInt)
    }

    @Test
    fun `坏帧容错返回 null`() {
        assertNull(StreamParser.parseSseLine("data: {not json"))
        assertNull(StreamParser.parseSseLine("data: {\"choices\":\"oops\"}"))
    }

    @Test
    fun `空字符串内容不算有效信号`() {
        val chunk = StreamParser.parseSseLine("""data: {"choices":[{"delta":{"content":""}}]}""")
        assertNotNull(chunk)
        assertTrue(chunk?.content.isNullOrEmpty())
    }
}
