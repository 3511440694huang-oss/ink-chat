package com.ink.chat.network

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 重试与错误文案（M6.2 增补）。
 *
 * 重点：看门狗抛出的 [StreamTimeoutException] 必须按「超时类」参与重试判定
 * （最多重试 1 次），而不是被当成普通 IO 错误无限重试——那正是「一直转圈」的旧行为之一。
 */
class RetryPolicyTest {

    @Test
    fun `429 指数退避`() {
        val p1 = RetryPolicy.plan(1, 429)
        assertTrue(p1.shouldRetry)
        assertTrue(p1.delayMs in 500..1500)

        val p4 = RetryPolicy.plan(4, 429)
        assertFalse("第 4 次后不再重试", p4.shouldRetry)
    }

    @Test
    fun `5xx 最多两次`() {
        assertTrue(RetryPolicy.plan(1, 503).shouldRetry)
        assertTrue(RetryPolicy.plan(2, 503).shouldRetry)
        assertFalse(RetryPolicy.plan(3, 503).shouldRetry)
    }

    @Test
    fun `半截内容不重试`() {
        val plan = RetryPolicy.plan(1, 503)
        assertFalse(RetryPolicy.shouldRetry(plan, hasContent = true, isTimeout = false, attempt = 1))
    }

    @Test
    fun `超时最多重试一次`() {
        val plan = RetryPolicy.plan(1, null)
        assertTrue(RetryPolicy.shouldRetry(plan, hasContent = false, isTimeout = true, attempt = 1))
        assertFalse("第二次超时后不再等", RetryPolicy.shouldRetry(plan, hasContent = false, isTimeout = true, attempt = 2))
    }

    @Test
    fun `看门狗超时被识别为超时类`() {
        assertTrue(StreamTimeoutException(TimeoutKind.FIRST_PACKET).isTimeoutIo())
        assertTrue(StreamTimeoutException(TimeoutKind.SILENCE).isTimeoutIo())
        assertFalse(java.io.IOException("socket closed").isTimeoutIo())
    }

    @Test
    fun `超时文案区分三个阶段`() {
        val first = ApiErrorMapper.fromIo(StreamTimeoutException(TimeoutKind.FIRST_PACKET))
        val silence = ApiErrorMapper.fromIo(StreamTimeoutException(TimeoutKind.SILENCE))
        val total = ApiErrorMapper.fromIo(StreamTimeoutException(TimeoutKind.TOTAL))
        assertTrue(first.text.contains("连不上模型"))
        assertTrue(silence.text.contains("无响应"))
        assertTrue(total.text.contains("10 分钟"))
    }

    @Test
    fun `模型不支持图片时给出可执行提示`() {
        val e = ApiErrorMapper.fromHttp(400, """{"error":{"message":"this model does not support image input"}}""")
        assertTrue(e.text.contains("不支持图片"))
        assertEquals(com.ink.chat.domain.model.ErrorAction.GO_SETTINGS, e.action)
    }

    @Test
    fun `模型名失效时指向设置`() {
        val e = ApiErrorMapper.fromHttp(404, """{"error":{"message":"Model Not Exist"}}""")
        assertTrue(e.text.contains("模型不可用"))
        assertEquals(com.ink.chat.domain.model.ErrorAction.GO_SETTINGS, e.action)
    }
}
