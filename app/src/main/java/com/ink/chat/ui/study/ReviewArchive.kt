package com.ink.chat.ui.study

import android.content.Context
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 复盘留档（0.9.4）。
 *
 * 「整理总结」原来只在内存里放一份，退出就没了。这里把它落成**应用私有文件**
 * （`filesDir/review/review-<时间戳>.md`）——不新增 Room 表（schema 冻结），
 * 也不需要任何存储权限；最多保留 [LIMIT] 份，超出删最旧。
 *
 * 用法：界面首帧调用 [attach]（幂等），之后 ViewModel 直接调 [save] / [list] / [read]。
 */
object ReviewArchive {

    /** 一条留档 */
    data class Entry(
        val id: String,
        val createdAt: Long,
        val title: String,
        val chars: Int,
    )

    private const val DIR = "review"
    private const val LIMIT = 30
    private const val PREFIX = "review-"

    private var base: File? = null

    /** 绑定应用目录（幂等；界面 `LaunchedEffect` 里调用一次即可） */
    fun attach(context: Context) {
        if (base == null) {
            base = File(context.filesDir, DIR).apply { if (!isDirectory) mkdirs() }
        }
    }

    /** 保存一份复盘正文；返回新条目（写盘失败返回 null） */
    fun save(text: String, now: Long = System.currentTimeMillis()): Entry? {
        val body = text.trim()
        if (body.isEmpty()) return null
        val dir = base ?: return null
        return try {
            if (!dir.isDirectory) dir.mkdirs()
            val id = PREFIX + now + ".md"
            File(dir, id).writeText(body)
            prune(dir)
            Entry(id = id, createdAt = now, title = titleOf(body), chars = body.length)
        } catch (t: Throwable) {
            null
        }
    }

    /** 全部留档（新 → 旧） */
    fun list(): List<Entry> {
        val dir = base ?: return emptyList()
        return dir.listFiles()
            ?.filter { it.isFile && it.name.startsWith(PREFIX) && it.name.endsWith(".md") }
            ?.mapNotNull { f ->
                val ts = f.name.removePrefix(PREFIX).removeSuffix(".md").toLongOrNull() ?: return@mapNotNull null
                val text = runCatching { f.readText() }.getOrDefault("")
                Entry(id = f.name, createdAt = ts, title = titleOf(text), chars = text.length)
            }
            ?.sortedByDescending { it.createdAt }
            .orEmpty()
    }

    /** 读取正文（id 非法或文件不存在返回 null） */
    fun read(id: String): String? {
        val f = fileOf(id) ?: return null
        return runCatching { f.readText() }.getOrNull()
    }

    /** 删除一条留档 */
    fun delete(id: String): Boolean {
        val f = fileOf(id) ?: return false
        return runCatching { f.delete() }.getOrDefault(false)
    }

    /** 全部条数（空态文案用） */
    fun count(): Int = list().size

    // —— 内部 ——

    /** 只认 `review-<数字>.md`，杜绝路径穿越 */
    private fun fileOf(id: String): File? {
        val dir = base ?: return null
        if (!id.startsWith(PREFIX) || !id.endsWith(".md")) return null
        if (id.removePrefix(PREFIX).removeSuffix(".md").toLongOrNull() == null) return null
        val f = File(dir, id)
        return if (f.isFile) f else null
    }

    private fun prune(dir: File) {
        val files = dir.listFiles()?.filter { it.isFile && it.name.startsWith(PREFIX) } ?: return
        if (files.size <= LIMIT) return
        files.sortedByDescending { it.name }.drop(LIMIT).forEach { runCatching { it.delete() } }
    }

    /** 标题：首行去掉 Markdown 记号，最多 24 字 */
    private fun titleOf(text: String): String {
        val first = text.lineSequence().firstOrNull { it.isNotBlank() }.orEmpty()
        val clean = first.trim().trimStart('#', '>', '-', '*', ' ').trim()
        if (clean.isEmpty()) return stampOf(System.currentTimeMillis())
        return if (clean.length <= 24) clean else clean.take(24) + "…"
    }

    private fun stampOf(ts: Long): String =
        SimpleDateFormat("M月d日 HH:mm", Locale.getDefault()).format(Date(ts))
}
