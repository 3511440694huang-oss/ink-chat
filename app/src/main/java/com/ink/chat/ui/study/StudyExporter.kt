package com.ink.chat.ui.study

import android.content.ContentValues
import android.content.Context
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import com.ink.chat.domain.model.StudyOption
import com.ink.chat.domain.model.StudyQuestion
import com.ink.chat.domain.model.StudyRecord
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 错题本导出（0.9.4）。
 *
 * 两件事分开做，便于单测：
 * 1. [buildMarkdown] / [buildJson]：纯函数，把题目 + 流水拼成文本，不碰 Android API；
 * 2. [save]：写系统「下载」目录——Android 10+ 走 MediaStore（先 IS_PENDING 再提交），
 *    10 以下没有存储权限，写应用外部目录 `Android/data/<pkg>/files/exports/`。
 *
 * 文件名统一 `ink-wrongbook-YYYYMMDD-HHmm.md/json`，多次导出不会互相覆盖。
 */
object StudyExporter {

    /** 一次导出的结果（成败都给得出原因，UI 直接展示） */
    sealed class Saved {
        data class Ok(val displayName: String, val location: String, val bytes: Long) : Saved()
        data class Failed(val reason: String) : Saved()
    }

    /** 导出格式 */
    enum class Format(val label: String, val ext: String, val mime: String) {
        MARKDOWN("Markdown", "md", "text/markdown"),
        JSON("JSON", "json", "application/json"),
    }

    private const val PREFIX = "ink-wrongbook-"

    fun fileName(format: Format, now: Long = System.currentTimeMillis()): String =
        PREFIX + SimpleDateFormat("yyyyMMdd-HHmm", Locale.US).format(Date(now)) + "." + format.ext

    /** 学科 / 状态 / 错因 / 时间范围的筛选描述（写进导出的抬头） */
    fun filterLine(summary: String): String = summary.ifBlank { "全部错题" }

    // —— 纯函数：Markdown ——

    fun buildMarkdown(
        questions: List<StudyQuestion>,
        recordsByQuestion: Map<Long, List<StudyRecord>>,
        filterSummary: String = "",
        now: Long = System.currentTimeMillis(),
    ): String = buildString {
        append("# 错题本\n\n")
        append("- 导出时间：").append(SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()).format(Date(now))).append('\n')
        append("- 范围：").append(filterLine(filterSummary)).append('\n')
        append("- 题数：").append(questions.size).append("（待复习 ")
            .append(questions.count { !it.mastered }).append(" / 已掌握 ")
            .append(questions.count { it.mastered }).append("）\n\n")
        if (questions.isEmpty()) {
            append("> 这个筛选条件下没有错题。\n")
            return@buildString
        }
        questions.forEachIndexed { i, q ->
            append("## ").append(i + 1).append(". ").append(q.subject)
            if (q.mastered) append("（已掌握）")
            append("\n\n")
            q.passage?.takeIf { it.isNotBlank() }?.let { p ->
                append("**原文**\n\n> ").append(p.replace("\n", "\n> ")).append("\n\n")
            }
            append("**题干**  ").append(oneLine(q.stem)).append("\n\n")
            if (q.options.isNotEmpty()) {
                q.options.forEach { o -> append("- ").append(o.label).append(". ").append(oneLine(o.text)).append('\n') }
                append('\n')
            }
            q.answer?.let { append("**答案** ").append(it).append("\n\n") }
            q.explanation?.takeIf { it.isNotBlank() }?.let {
                append("**解析**  ").append(oneLine(it)).append("\n\n")
            }
            append("**知识点** ").append(q.tags.joinToString(" · ").ifEmpty { "未标注" })
            q.difficulty?.let { append("　**难度** ").append(it) }
            append("\n\n")
            append("**错题次数** ").append(q.wrongCount)
            q.lastWrongAt?.let { append("　**最近** ").append(dayOf(it)) }
            append('\n')
            val records = recordsByQuestion[q.id].orEmpty()
            if (records.isNotEmpty()) {
                append("\n| 时间 | 我选 | 正确 | 错因 |\n|---|---|---|---|\n")
                records.forEach { r ->
                    append("| ").append(stampOf(r.createdAt)).append(" | ")
                        .append(r.chosen ?: "—").append(" | ")
                        .append(r.correct ?: "—").append(" | ")
                        .append(r.reason ?: "—").append(" |\n")
                }
            }
            append("\n")
        }
    }

    // —— 纯函数：JSON ——

    fun buildJson(
        questions: List<StudyQuestion>,
        recordsByQuestion: Map<Long, List<StudyRecord>>,
        filterSummary: String = "",
        now: Long = System.currentTimeMillis(),
    ): String = buildString {
        append("{\n")
        append("  \"app\": \"ink-chat\",\n")
        append("  \"kind\": \"wrongbook\",\n")
        append("  \"exportedAt\": ").append(now).append(",\n")
        append("  \"filter\": ").append(quote(filterSummary)).append(",\n")
        append("  \"questions\": [\n")
        questions.forEachIndexed { i, q ->
            append("    {\n")
            append("      \"id\": ").append(q.id).append(",\n")
            append("      \"subject\": ").append(quote(q.subject)).append(",\n")
            append("      \"mastered\": ").append(q.mastered).append(",\n")
            append("      \"stem\": ").append(quote(q.stem)).append(",\n")
            append("      \"passage\": ").append(q.passage?.let { quote(it) } ?: "null").append(",\n")
            append("      \"options\": [")
            append(
                q.options.joinToString(", ") { o ->
                    "{${quote("label")}: ${quote(o.label)}, ${quote("text")}: ${quote(o.text)}}"
                }
            )
            append("],\n")
            append("      \"answer\": ").append(q.answer?.let { quote(it) } ?: "null").append(",\n")
            append("      \"explanation\": ").append(q.explanation?.let { quote(it) } ?: "null").append(",\n")
            append("      \"tags\": ").append(q.tags.joinToString(", ", "[", "]") { quote(it) }).append(",\n")
            append("      \"difficulty\": ").append(q.difficulty?.let { quote(it) } ?: "null").append(",\n")
            append("      \"wrongCount\": ").append(q.wrongCount).append(",\n")
            append("      \"lastWrongAt\": ").append(q.lastWrongAt ?: 0L).append(",\n")
            append("      \"records\": [")
            append(
                recordsByQuestion[q.id].orEmpty().joinToString(", ") { r ->
                    "{${quote("chosen")}: ${r.chosen?.let { quote(it) } ?: "null"}, "
                        .plus("${quote("correct")}: ${r.correct?.let { quote(it) } ?: "null"}, ")
                        .plus("${quote("reason")}: ${r.reason?.let { quote(it) } ?: "null"}, ")
                        .plus("${quote("at")}: ${r.createdAt}}")
                }
            )
            append("]\n")
            append("    }").append(if (i < questions.size - 1) ",\n" else "\n")
        }
        append("  ]\n")
        append("}\n")
    }

    // —— 落盘 ——

    /**
     * 写入「下载」目录（Android 10+）或应用外部目录（10 以下）。
     * 失败给中文原因：空间不足 / 无可用目录 / 写入被拒绝。
     */
    fun save(
        context: Context,
        format: Format,
        content: String,
        fileName: String = fileName(format),
    ): Saved {
        val bytes = content.toByteArray()
        if (bytes.isEmpty()) return Saved.Failed("没有可导出的内容。")
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            saveToMediaStore(context, format, fileName, bytes)
        } else {
            saveToAppDir(context, fileName, bytes)
        }
    }

    private fun saveToMediaStore(
        context: Context,
        format: Format,
        fileName: String,
        bytes: ByteArray,
    ): Saved {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return Saved.Failed("系统版本不支持。")
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, fileName)
            put(MediaStore.Downloads.MIME_TYPE, format.mime)
            put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/ink-chat")
            put(MediaStore.Downloads.IS_PENDING, 1)
        }
        val uri = try {
            resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
        } catch (t: Throwable) {
            null
        } ?: return fallback(context, format, fileName, bytes, "系统下载目录不可写")
        try {
            resolver.openOutputStream(uri)?.use { it.write(bytes) }
                ?: throw IllegalStateException("无法打开输出流")
            values.clear()
            values.put(MediaStore.Downloads.IS_PENDING, 0)
            resolver.update(uri, values, null, null)
            return Saved.Ok(fileName, "下载/ink-chat/$fileName", bytes.size.toLong())
        } catch (t: Throwable) {
            runCatching { resolver.delete(uri, null, null) }
            val reason = if (isNoSpace(t)) "存储空间不足。" else "写入失败（${t.javaClass.simpleName}）。"
            return fallback(context, format, fileName, bytes, reason.trimEnd('。'))
        }
    }

    private fun saveToAppDir(context: Context, fileName: String, bytes: ByteArray): Saved {
        val dir = context.getExternalFilesDir("exports") ?: File(context.filesDir, "exports")
        return write(dir, fileName, bytes, "")
    }

    /** MediaStore 失败时的兜底：写应用外部目录，并说明原因 */
    private fun fallback(
        context: Context,
        format: Format,
        fileName: String,
        bytes: ByteArray,
        reason: String,
    ): Saved {
        val dir = context.getExternalFilesDir("exports") ?: File(context.filesDir, "exports")
        return when (val r = write(dir, fileName, bytes, reason)) {
            is Saved.Ok -> r
            is Saved.Failed -> Saved.Failed(reason + "；兜底目录也写入失败。")
        }
    }

    private fun write(dir: File, fileName: String, bytes: ByteArray, prefix: String): Saved {
        return try {
            if (!dir.isDirectory && !dir.mkdirs()) {
                return Saved.Failed(if (prefix.isEmpty()) "无法创建导出目录。" else "$prefix；也无法创建导出目录。")
            }
            val f = File(dir, fileName)
            f.writeBytes(bytes)
            val where = if (prefix.isEmpty()) {
                "应用目录/exports/$fileName"
            } else {
                "$prefix，已存到 应用目录/exports/$fileName"
            }
            Saved.Ok(fileName, where, bytes.size.toLong())
        } catch (t: Throwable) {
            val main = if (isNoSpace(t)) "空间不足" else "写入失败"
            Saved.Failed(if (prefix.isEmpty()) "$main。" else "$main（$prefix）。")
        }
    }

    private fun isNoSpace(t: Throwable): Boolean {
        val msg = (t.message ?: "").lowercase(Locale.US)
        return t is java.io.IOException && (msg.contains("enospc") || msg.contains("no space"))
    }

    // —— 小工具 ——

    private fun oneLine(s: String): String = s.replace("\r", " ").replace("\n", " ").trim()

    private fun dayOf(ts: Long): String =
        SimpleDateFormat("M月d日", Locale.getDefault()).format(Date(ts))

    private fun stampOf(ts: Long): String =
        SimpleDateFormat("M/d HH:mm", Locale.getDefault()).format(Date(ts))

    /** 极简 JSON 字符串转义（控制字符、引号、反斜杠） */
    private fun quote(s: String): String = buildString {
        append('"')
        s.forEach { c ->
            when (c) {
                '"' -> append("\\\"")
                '\\' -> append("\\\\")
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                '\t' -> append("\\t")
                else -> if (c < ' ') append("\\u").append(String.format("%04x", c.code)) else append(c)
            }
        }
        append('"')
    }
}
