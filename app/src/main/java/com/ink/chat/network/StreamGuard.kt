package com.ink.chat.network

import java.io.IOException

/**
 * 流式生成的硬性时间预算（M6.2）。
 *
 * 旧实现只有 OkHttp 的 90s readTimeout：服务端只要偶尔吐一个 SSE 心跳/注释行，
 * socket 就一直不超时，界面就会无限「正在思考…」——而实际上模型什么都没返回（用户实测）。
 * 所以改成三道闸：
 * 1) 首包：[FIRST_SIGNAL_MS] 内没有任何字节 → 判「连不上模型」；
 * 2) 静默：[SILENCE_MS] 内没有新字节 → 判「模型长时间无响应」；
 * 3) 整轮：[TOTAL_MS] 总时长上限（含重试）→ 判「本轮超时」。
 */
object StreamTimeouts {

    /** 等待首个字节（连接 + 首包）上限 */
    const val FIRST_SIGNAL_MS: Long = 45_000L

    /** 两次数据之间的静默上限（心跳会续命，但只有心跳没有内容也会被这条兜住） */
    const val SILENCE_MS: Long = 45_000L

    /** 单轮生成总预算 */
    const val TOTAL_MS: Long = 10 * 60_000L

    /** 看门狗巡检间隔 */
    const val TICK_MS: Long = 1_000L

    /** 流式连接开始前的「连接中」提示阈值（超过该时长仍无响应，文案会带上「已等待」） */
    const val SLOW_HINT_MS: Long = 20_000L
}

/** 超时类型（决定用户文案，见 ApiErrorMapper） */
enum class TimeoutKind {
    /** 首包超时：连不上模型 / 网络不可达 */
    FIRST_PACKET,

    /** 静默超时：连上了但长时间没有新数据 */
    SILENCE,

    /** 整轮超时 */
    TOTAL,
}

/** 看门狗判定为超时后抛出（由 call.cancel() 打断阻塞 IO 后构造） */
class StreamTimeoutException(val kind: TimeoutKind) : IOException(
    when (kind) {
        TimeoutKind.FIRST_PACKET -> "首包超时（${StreamTimeouts.FIRST_SIGNAL_MS / 1000}s 无任何数据）"
        TimeoutKind.SILENCE -> "静默超时（${StreamTimeouts.SILENCE_MS / 1000}s 无新数据）"
        TimeoutKind.TOTAL -> "整轮超时（${StreamTimeouts.TOTAL_MS / 60_000}min）"
    }
)

/**
 * 流式活动的共享时钟（网络线程写、看门狗线程读，字段均 volatile）。
 * 心跳/注释行也算「活动」，但只有解析出内容才把阶段推到 STREAMING。
 */
class StreamClock(startedAt: Long) {

    @Volatile var lastSignalAt: Long = startedAt
        private set

    @Volatile var firstSignalAt: Long? = null
        private set

    /** 看门狗判定出的超时类型（非空 = 这次失败是超时导致） */
    @Volatile var timeoutKind: TimeoutKind? = null

    @Volatile var phase: StreamPhase = StreamPhase.CONNECTING
        private set

    fun touch() {
        val now = System.currentTimeMillis()
        lastSignalAt = now
        if (firstSignalAt == null) firstSignalAt = now
    }

    fun markStreaming() {
        if (phase != StreamPhase.STREAMING) phase = StreamPhase.STREAMING
    }
}

/** 看门狗纯函数判定（无副作用，可单测） */
object StreamWatchdog {

    /**
     * @param now 当前时间
     * @param startedAt 本次尝试开始时间
     * @param firstSignalAt 首个字节时间（null = 还没收到任何数据）
     * @param lastSignalAt 最近一次字节时间
     * @param deadlineAt 整轮截止时间
     * @return 应触发的超时类型；null = 继续等待
     */
    fun verdict(
        now: Long,
        startedAt: Long,
        firstSignalAt: Long?,
        lastSignalAt: Long,
        deadlineAt: Long,
    ): TimeoutKind? {
        if (now >= deadlineAt) return TimeoutKind.TOTAL
        if (firstSignalAt == null && now - startedAt >= StreamTimeouts.FIRST_SIGNAL_MS) {
            return TimeoutKind.FIRST_PACKET
        }
        if (now - lastSignalAt >= StreamTimeouts.SILENCE_MS) return TimeoutKind.SILENCE
        return null
    }
}

/** 统一判断「这次 IO 异常是否属于超时」（重试策略与文案共用） */
fun Throwable.isTimeoutIo(): Boolean =
    this is StreamTimeoutException || this is java.net.SocketTimeoutException
