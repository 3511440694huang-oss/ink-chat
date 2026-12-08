package com.ink.chat.network

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 生成任务登记表（M6.2）。
 *
 * 它是「孤儿 sending 收敛」的判据：数据库说在生成、登记表却没有 → 一定被中断了。
 * 因此这里锁住三件事：登记/注销成对、阶段只前进、心跳不会倒退阶段。
 */
class GenerationTrackerTest {

    @After
    fun tearDown() {
        GenerationTracker.clear()
    }

    @Test
    fun `登记与注销成对`() {
        assertFalse(GenerationTracker.isActive(101L))
        GenerationTracker.begin(101L, 9L)
        assertTrue(GenerationTracker.isActive(101L))
        assertEquals(1, GenerationTracker.activeCount())
        assertEquals(setOf(101L), GenerationTracker.activeIds())

        GenerationTracker.end(101L)
        assertFalse(GenerationTracker.isActive(101L))
        assertEquals(0, GenerationTracker.activeCount())
    }

    @Test
    fun `阶段只前进不回退`() {
        GenerationTracker.begin(102L, 9L)
        GenerationTracker.phase(102L, StreamPhase.WAITING_FIRST)
        assertEquals(StreamPhase.WAITING_FIRST, GenerationTracker.entry(102L)?.phase)
        // 重试等场景若回报 CONNECTING，也不能把 UI 从「等待首字」打回「连接中」
        GenerationTracker.phase(102L, StreamPhase.CONNECTING)
        assertEquals(StreamPhase.WAITING_FIRST, GenerationTracker.entry(102L)?.phase)
        GenerationTracker.phase(102L, StreamPhase.STREAMING)
        assertEquals(StreamPhase.STREAMING, GenerationTracker.entry(102L)?.phase)
    }

    @Test
    fun `心跳记录首包时间并推进阶段`() {
        GenerationTracker.begin(103L, 9L)
        assertEquals(null, GenerationTracker.entry(103L)?.firstSignalAt)
        GenerationTracker.signal(103L)
        val first = GenerationTracker.entry(103L)?.firstSignalAt ?: throw AssertionError("首包没记上")
        assertEquals(StreamPhase.WAITING_FIRST, GenerationTracker.entry(103L)?.phase)
        GenerationTracker.signal(103L)
        // 首包时间只记第一次
        assertEquals(first, GenerationTracker.entry(103L)?.firstSignalAt)
    }

    @Test
    fun `对未知 id 的心跳不抛异常`() {
        GenerationTracker.signal(999L)
        GenerationTracker.phase(999L, StreamPhase.STREAMING)
        GenerationTracker.end(999L)
        assertFalse(GenerationTracker.isActive(999L))
    }

    @Test
    fun `快照流可被 UI 观察`() {
        GenerationTracker.begin(104L, 7L)
        val snap = GenerationTracker.states.value[104L] ?: throw AssertionError("快照缺失")
        assertEquals(7L, snap.conversationId)
        assertEquals(StreamPhase.CONNECTING, snap.phase)
    }
}
