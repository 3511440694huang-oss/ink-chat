package com.ink.chat.network

import com.google.gson.JsonParser
import com.ink.chat.domain.model.ErrorAction
import java.io.IOException

/**
 * 状态码 → 文案与动作（§4.5 错误码映射 / §3.5 文案库）。
 * 文案可直接显示在消息块与内联提示条中。
 *
 * M6.2：新增两类可诊断信息——
 * 1) 服务端返回体片段（[fromHttp] 的 detail）：模型名失效 / 不支持图片这类错误，
 *    只靠状态码说不清，直接把服务端说明翻译成可执行提示；
 * 2) 超时分类（[fromIo] 的 [StreamTimeoutException]）：区分「连不上模型」「连上了但没数据」
 *    与「整轮超时」，用户才知道该检查网络还是直接重试。
 */
object ApiErrorMapper {

    data class HumanError(val text: String, val action: ErrorAction)

    /**
     * @param detail 服务端返回体片段（可选；用于把 400/404 的模型、图片类错误说清楚）
     */
    fun fromHttp(code: Int, detail: String? = null): HumanError {
        val hint = detail.orEmpty().lowercase()
        val server = serverMessage(detail)
        if (code in 400..404) {
            // OpenCode 网关的典型 400：缺 x-opencode-session（0.9.8 已自动补发）
            if (hint.contains("x-opencode-session") || hint.contains("missingsessionid")) {
                return HumanError(
                    "OpenCode 要求会话头 x-opencode-session；0.9.8 已自动发送。请确认 Base URL 指向 opencode.ai 后重试。",
                    ErrorAction.GO_SETTINGS,
                )
            }
            if (hint.contains("vision") || hint.contains("image")) {
                return HumanError(
                    "当前模型不支持图片输入，请在设置里换一个支持图片的模型。",
                    ErrorAction.GO_SETTINGS,
                )
            }
            if (hint.contains("model")) {
                return HumanError("模型不可用（$code）：请在设置里重新选择模型。", ErrorAction.GO_SETTINGS)
            }
        }
        return when (code) {
            400 -> HumanError(
                if (server != null) "请求格式错误：$server" else "请求格式错误。",
                ErrorAction.RETRY,
            )
            401 -> HumanError("API Key 无效或已过期。", ErrorAction.GO_SETTINGS)
            402 -> HumanError("余额不足，请充值后再试。", ErrorAction.QUERY_BALANCE)
            422 -> HumanError(
                if (server != null) "参数错误：$server" else "参数错误。",
                ErrorAction.RETRY,
            )
            429 -> HumanError("请求较密集，暂停后重试。", ErrorAction.RETRY)
            500 -> HumanError("服务内部错误。", ErrorAction.RETRY)
            503 -> HumanError("服务暂时不可用（503）。", ErrorAction.RETRY)
            else -> HumanError("请求失败（$code）。", ErrorAction.RETRY)
        }
    }

    fun fromIo(e: IOException): HumanError {
        // 看门狗判定的超时（最可诊断的一种失败，优先）
        if (e is StreamTimeoutException) {
            return when (e.kind) {
                TimeoutKind.FIRST_PACKET -> HumanError(
                    "连不上模型：${StreamTimeouts.FIRST_SIGNAL_MS / 1000} 秒没有任何响应，请检查网络后重试。",
                    ErrorAction.RETRY,
                )
                TimeoutKind.SILENCE -> HumanError(
                    "模型长时间无响应（${StreamTimeouts.SILENCE_MS / 1000} 秒没有新数据），已停止等待。",
                    ErrorAction.RETRY,
                )
                TimeoutKind.TOTAL -> HumanError(
                    "本轮生成超过 ${StreamTimeouts.TOTAL_MS / 60_000} 分钟仍未完成，已停止。",
                    ErrorAction.RETRY,
                )
            }
        }
        return when (e) {
            is java.net.SocketTimeoutException -> {
                // 连接握手超时 vs 读取（响应）超时（M5.9）
                if (e.message?.contains("connect", ignoreCase = true) == true) {
                    HumanError("连接超时：请检查网络后重试。", ErrorAction.RETRY)
                } else {
                    HumanError("响应超时：服务器长时间未返回数据，请重试。", ErrorAction.RETRY)
                }
            }
            is java.net.UnknownHostException ->
                HumanError("网络不可用或域名解析失败，请检查网络。", ErrorAction.RETRY)
            is java.net.ConnectException ->
                HumanError("连接失败：无法连接 api.deepseek.com。", ErrorAction.RETRY)
            else -> HumanError("连接失败：无法访问 api.deepseek.com", ErrorAction.RETRY)
        }
    }

    /** 从服务端错误体里取一句话（error.message / message / detail / 原文），截断防撑爆 UI */
    private fun serverMessage(detail: String?): String? {
        val text = detail?.trim().orEmpty()
        if (text.isEmpty()) return null
        val msg = runCatching {
            val root = JsonParser.parseString(text)
            if (!root.isJsonObject) return@runCatching null
            val obj = root.asJsonObject
            obj.getAsJsonObject("error")?.get("message")?.takeIf { !it.isJsonNull }?.asString
                ?: obj.get("message")?.takeIf { !it.isJsonNull }?.asString
                ?: obj.get("detail")?.takeIf { !it.isJsonNull }?.asString
        }.getOrNull()
        return (msg ?: text).replace(Regex("\\s+"), " ").trim().take(160)
    }

    fun fromParse(): HumanError = HumanError("响应解析失败。", ErrorAction.RETRY)

    fun noApiKey(): HumanError = HumanError("请先在设置里填写 API Key。", ErrorAction.GO_SETTINGS)

    /** 生成被中断（进程被杀 / 后台冻结 / 协程异常退出）时的统一文案 */
    const val INTERRUPTED = "上次生成中断，可重试。"
}
