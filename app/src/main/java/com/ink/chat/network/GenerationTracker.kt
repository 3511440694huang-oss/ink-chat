package com.ink.chat.network

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.ConcurrentHashMap

/** 生成阶段（网络层视角）：连接 → 等待首字 → 接收中 */
enum class StreamPhase { CONNECTING, WAITING_FIRST, STREAMING }

/**
 * 生成任务登记表（进程内单例，M6.2）。
 *
 * 为什么需要它：消息的「正在思考…」只按数据库里 `status = sending` 计时。一旦协程卡死、
 * 半开连接不返回、进程被系统杀掉、或 ViewModel 被重建，数据库里就会留下一条永远 `sending`
 * 的孤儿行——表现为「一直显示已思考 N 秒」，手动重发也无效，只能新开会话或重启（用户实测）。
 *
 * 于是把「数据库说在生成」与「进程内真有任务在跑」对齐：
 * - Repository 在生成开始/结束时 [begin] / [end]；
 * - 网络层回调阶段与活动心跳；
 * - UI 侧把「sending 但不在登记表」的行收敛为 failed，彻底消灭孤儿转圈。
 *
 * 单例状态只存在进程内，进程重启即清空——这正是我们要的语义（重启后所有 sending 都是孤儿）。
 */
object GenerationTracker {

    /** 一条正在生成的回答 */
    class Entry internal constructor(
        val assistantId: Long,
        val conversationId: Long,
        val startedAt: Long,
    ) {
        @Volatile var phase: StreamPhase = StreamPhase.CONNECTING
            internal set

        /** 最近一次收到任意字节（含 SSE 心跳/注释行）的时间 */
        @Volatile var lastSignalAt: Long = startedAt
            internal set

        /** 首个有效信号时间（null = 还没连上） */
        @Volatile var firstSignalAt: Long? = null
            internal set
    }

    /** 对外快照（UI 只读，避免直接暴露可变 Entry） */
    data class Snapshot(
        val assistantId: Long,
        val conversationId: Long,
        val phase: StreamPhase,
        val startedAt: Long,
        val firstSignalAt: Long?,
        val lastSignalAt: Long,
    )

    private val entries = ConcurrentHashMap<Long, Entry>()

    /** 阶段变化才发（心跳不发，避免每行 SSE 都触发重组） */
    private val _states = MutableStateFlow<Map<Long, Snapshot>>(emptyMap())
    val states: StateFlow<Map<Long, Snapshot>> = _states.asStateFlow()

    fun begin(assistantId: Long, conversationId: Long): Entry {
        val now = System.currentTimeMillis()
        val e = Entry(assistantId, conversationId, now)
        entries[assistantId] = e
        publish()
        return e
    }

    fun end(assistantId: Long) {
        if (entries.remove(assistantId) != null) publish()
    }

    fun isActive(assistantId: Long): Boolean = entries.containsKey(assistantId)

    fun activeIds(): Set<Long> = entries.keys.toSet()

    fun activeCount(): Int = entries.size

    fun entry(assistantId: Long): Entry? = entries[assistantId]

    /** 阶段前移（只前进不回退，避免重试时 UI 抖动） */
    fun phase(assistantId: Long, phase: StreamPhase) {
        val e = entries[assistantId] ?: return
        if (phase.ordinal > e.phase.ordinal) {
            e.phase = phase
            publish()
        }
    }

    /** 收到任意数据（含 SSE 心跳注释行）：续命 */
    fun signal(assistantId: Long) {
        val e = entries[assistantId] ?: return
        val now = System.currentTimeMillis()
        e.lastSignalAt = now
        if (e.firstSignalAt == null) {
            e.firstSignalAt = now
            if (e.phase.ordinal < StreamPhase.WAITING_FIRST.ordinal) {
                e.phase = StreamPhase.WAITING_FIRST
                publish()
            }
        }
    }

    /** 测试/异常收尾：清空全部登记 */
    fun clear() {
        if (entries.isNotEmpty()) {
            entries.clear()
            publish()
        }
    }

    private fun publish() {
        _states.value = entries.mapValues { (id, e) ->
            Snapshot(
                assistantId = id,
                conversationId = e.conversationId,
                phase = e.phase,
                startedAt = e.startedAt,
                firstSignalAt = e.firstSignalAt,
                lastSignalAt = e.lastSignalAt,
            )
        }
    }
}
