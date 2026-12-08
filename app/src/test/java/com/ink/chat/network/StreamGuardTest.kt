package com.ink.chat.network

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * 看门狗三道闸（M6.2）：首包 45s / 静默 45s / 整轮 10min。
 *
 * 这三条正是「一直显示已思考 N 秒」的止血点——只要网络层判定超时，消息就会落 failed 并可重试，
 * 不再无限转圈。用纯函数 [StreamWatchdog.verdict] 表达，便于在 JVM 上直接回归。
 */
class StreamGuardTest {

    private val start = 1_000_000L

    @Test
    fun `没有任何数据 45 秒后判首包超时`() {
        assertEquals(
            TimeoutKind.FIRST_PACKET,
            StreamWatchdog.verdict(
                now = start + StreamTimeouts.FIRST_SIGNAL_MS,
                startedAt = start,
                firstSignalAt = null,
                lastSignalAt = start,
                deadlineAt = start + StreamTimeouts.TOTAL_MS,
            ),
        )
    }

    @Test
    fun `44 秒还没到不判超时`() {
        assertNull(
            StreamWatchdog.verdict(
                now = start + StreamTimeouts.FIRST_SIGNAL_MS - 1,
                startedAt = start,
                firstSignalAt = null,
                lastSignalAt = start,
                deadlineAt = start + StreamTimeouts.TOTAL_MS,
            )
        )
    }

    @Test
    fun `心跳续命后静默从最后一次信号算起`() {
        val first = start + 3_000
        val last = start + 40_000
        // 首包已到，距最后一次信号 40s —— 还没到静默上限
        assertNull(
            StreamWatchdog.verdict(
                now = last + 40_000,
                startedAt = start,
                firstSignalAt = first,
                lastSignalAt = last,
                deadlineAt = start + StreamTimeouts.TOTAL_MS,
            )
        )
        // 再等 5s（累计 45s）→ 判静默超时
        assertEquals(
            TimeoutKind.SILENCE,
            StreamWatchdog.verdict(
                now = last + StreamTimeouts.SILENCE_MS,
                startedAt = start,
                firstSignalAt = first,
                lastSignalAt = last,
                deadlineAt = start + StreamTimeouts.TOTAL_MS,
            ),
        )
    }

    @Test
    fun `整轮预算优先于静默判定`() {
        assertEquals(
            TimeoutKind.TOTAL,
            StreamWatchdog.verdict(
                now = start + StreamTimeouts.TOTAL_MS,
                startedAt = start,
                firstSignalAt = start + 10,
                lastSignalAt = start + StreamTimeouts.TOTAL_MS - 10,
                deadlineAt = start + StreamTimeouts.TOTAL_MS,
            ),
        )
    }

    @Test
    fun `超时异常带可诊断类型`() {
        assertEquals(TimeoutKind.FIRST_PACKET, StreamTimeoutException(TimeoutKind.FIRST_PACKET).kind)
        // 是 IOException 子类：重试策略按「超时类」处理（最多重试 1 次）
        assertEquals(true, StreamTimeoutException(TimeoutKind.SILENCE) is java.io.IOException)
    }

    @Test
    fun `时钟收数据后阶段推进且续命`() {
        val clock = StreamClock(start)
        assertNull(clock.firstSignalAt)
        clock.touch()
        val first = clock.firstSignalAt ?: throw AssertionError("首包时间没记上")
        Thread.sleep(5)
        clock.touch()
        assertEquals(first, clock.firstSignalAt)
        assertEquals(true, clock.lastSignalAt > first)
        clock.markStreaming()
        assertEquals(StreamPhase.STREAMING, clock.phase)
    }
}
