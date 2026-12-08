package com.ink.chat.util

import android.app.Application
import android.content.ContentValues
import android.os.Build
import android.os.Environment
import android.os.SystemClock
import android.provider.MediaStore
import android.util.Log
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 崩溃与异常留痕（M6.1；0.9.4 加固）。
 *
 * 墨屏设备上没有 adb，闪退后拿不到堆栈——所以在未捕获异常处把堆栈落盘。
 *
 * 0.9.4 新增：
 * - **上次是否正常退出**：每次启动写 `.session`，正常退出（Activity finishing）写 `.clean`；
 *   下次启动若只有 `.session` 没有 `.clean`，说明上一轮被系统杀掉或崩溃，设置页「诊断」会显示。
 * - **非致命异常留痕**：[recordNonFatal] 记录被 runCatching 吞掉的异常（恢复数据库、加载字体等），
 *   便于「功能莫名其妙不生效」时定位。
 * - 单份日志内容更完整：线程、运行时长、内存、版本、前后可读堆栈；只保留最近 [KEEP] 份。
 * - 落盘位置双份：应用外部目录（诊断页直接读，无需权限）+ 系统「下载」（用户可直接拷走）。
 */
object CrashLogger {

    private const val TAG = "CrashLogger"
    private const val PREFIX = "ink-crash-"

    /** 保留份数 */
    private const val KEEP = 5

    /** 单份日志上限（防御超大堆栈） */
    private const val MAX_BYTES = 512 * 1024

    /** 非致命异常日志上限 */
    private const val NONFATAL_MAX = 128 * 1024

    private const val SESSION = ".session"
    private const val CLEAN = ".clean"
    private const val NONFATAL = "nonfatal.log"

    /** 一份崩溃记录（诊断页列表项） */
    data class Report(
        val name: String,
        val timeMs: Long,
        val sizeBytes: Long,
    )

    /** 进程启动时刻（SystemClock.elapsedRealtime 基准，用于「运行时长」） */
    private var startedAtElapsed = SystemClock.elapsedRealtime()

    /** 上一次是否异常退出（后台判定；null = 还没算出来） */
    @Volatile
    private var abnormalLastExit: Boolean? = null

    /**
     * 装上崩溃捕获。
     * 必须最先调用（在 Koin / Room 之前），否则启动期异常拿不到堆栈。
     */
    fun install(app: Application) {
        startedAtElapsed = SystemClock.elapsedRealtime()
        // 会话标记放后台线程：Application.onCreate 不碰磁盘 IO（冷启动预算 3s）
        Thread({
            runCatching { prepareSession(app) }
        }, "ink-session-marker").apply {
            isDaemon = true
            priority = Thread.MIN_PRIORITY
            start()
        }
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            runCatching { save(app, error, thread) }
            // 交回系统默认处理器：保持系统行为（弹「应用已停止」/ 写 tombstones）
            previous?.uncaughtException(thread, error)
        }
    }

    /** 上次是否异常退出（未调用 [markCleanExit]）；还没算出来时按「正常」显示 */
    fun abnormalLastExit(): Boolean = abnormalLastExit ?: false

    /**
     * 读取（必要时同步计算）上次退出状态。
     * 诊断页在 IO 线程调用；正常情况下启动时的后台线程早已算完。
     */
    fun sessionState(app: Application): Boolean =
        abnormalLastExit ?: runCatching { prepareSession(app) }.getOrDefault(false)

    /** 正常退出标记：MainActivity 真正 finish 时调用（返回键退出 / 任务被清理） */
    fun markCleanExit(app: Application) {
        runCatching { File(dir(app), CLEAN).writeText(stamp()) }
    }

    /** 记录被吞掉的非致命异常（不影响用户操作，但写进诊断） */
    fun recordNonFatal(app: Application, error: Throwable, where: String) {
        Log.w(TAG, "非致命异常 @$where", error)
        runCatching {
            val f = File(dir(app), NONFATAL)
            if (f.exists() && f.length() > NONFATAL_MAX) {
                // 超限：只保留后半段，避免无限增长
                val tail = f.readText().takeLast(NONFATAL_MAX / 2)
                f.writeText(tail)
            }
            f.appendText(
                buildString {
                    append(stamp()).append(" [").append(where).append("] ")
                    append(error.javaClass.simpleName).append(": ").append(error.message).append('\n')
                    append(Log.getStackTraceString(error).take(4000)).append('\n')
                }
            )
        }
    }

    /** 记录一条没有堆栈的诊断备注（数据库预检、降级决策等） */
    fun recordNote(app: Application, where: String, message: String) {
        runCatching {
            val f = File(dir(app), NONFATAL)
            if (f.exists() && f.length() > NONFATAL_MAX) {
                f.writeText(f.readText().takeLast(NONFATAL_MAX / 2))
            }
            f.appendText(
                buildString {
                    append(stamp()).append(" [").append(where).append("] ").append(message).append('\n')
                }
            )
        }
    }

    /** 崩溃日志目录（诊断页数据源；应用外部目录优先，退化为内部 files） */
    fun dir(app: Application): File {
        val base = app.getExternalFilesDir(null) ?: app.filesDir
        return File(base, "crash").apply { if (!exists()) runCatching { mkdirs() } }
    }

    /** 最近崩溃记录（新 → 旧） */
    fun list(app: Application): List<Report> = runCatching {
        dir(app).listFiles()
            ?.filter { it.isFile && it.name.startsWith(PREFIX) && it.name.endsWith(".txt") }
            ?.sortedByDescending { it.lastModified() }
            ?.map { Report(it.name, it.lastModified(), it.length()) }
            ?: emptyList()
    }.getOrDefault(emptyList())

    /** 读取单份崩溃日志（只接受目录内的文件名，防路径穿越） */
    fun read(app: Application, name: String): String? = runCatching {
        if (name.contains('/') || name.contains("..")) return null
        val f = File(dir(app), name)
        if (!f.isFile) return null
        if (f.length() > MAX_BYTES) f.readText().take(MAX_BYTES / 2) else f.readText()
    }.getOrNull()

    /** 删除单份崩溃日志 */
    fun delete(app: Application, name: String): Boolean = runCatching {
        if (name.contains('/') || name.contains("..")) return false
        File(dir(app), name).takeIf { it.isFile }?.delete() ?: false
    }.getOrDefault(false)

    /** 诊断汇总文本（复制 / 排查用）：环境 + 状态 + 最近 3 份堆栈 */
    fun exportText(app: Application): String {
        val reports = list(app)
        val sb = StringBuilder()
        sb.append("静墨 · 诊断报告\n")
        sb.append("时间：").append(readableDate(System.currentTimeMillis())).append('\n')
        sb.append("应用：").append(app.packageName)
            .append(" / ").append(versionName(app)).append('\n')
        sb.append("设备：").append(Build.MANUFACTURER).append(' ').append(Build.MODEL)
            .append(" / Android ").append(Build.VERSION.RELEASE)
            .append("（SDK ").append(Build.VERSION.SDK_INT).append("）\n")
        sb.append("上次退出：").append(if (abnormalLastExit == true) "异常（崩溃或被系统终止）" else "正常").append('\n')
        sb.append("崩溃记录：").append(reports.size).append(" 份\n")
        val nonFatal = File(dir(app), NONFATAL)
        if (nonFatal.isFile && nonFatal.length() > 0) {
            sb.append("非致命异常：").append(nonFatal.length() / 1024).append(" KB\n")
        }
        reports.take(3).forEach { r ->
            sb.append("\n──────── ").append(r.name).append(" ────────\n")
            sb.append(read(app, r.name)?.take(20000) ?: "（读取失败）").append('\n')
        }
        return sb.toString()
    }

    /** 非致命异常日志（诊断页展示） */
    fun nonFatalText(app: Application): String = runCatching {
        val f = File(dir(app), NONFATAL)
        if (f.isFile) f.readText().takeLast(20000) else ""
    }.getOrDefault("")

    // —— 内部 ——

    private fun save(app: Application, error: Throwable, thread: Thread) {
        val now = System.currentTimeMillis()
        val stamp = SimpleDateFormat("MMdd-HHmmss", Locale.US).format(Date(now))
        val text = buildString {
            append("time: ").append(Date(now)).append('\n')
            append("device: ").append(Build.MANUFACTURER).append(' ').append(Build.MODEL)
            append(" / Android ").append(Build.VERSION.RELEASE)
            append(" (SDK ").append(Build.VERSION.SDK_INT).append(")\n")
            append("app: ").append(app.packageName)
            append(" / ").append(versionName(app)).append('\n')
            append("thread: ").append(thread.name)
            append(" (id=").append(thread.id).append(")\n")
            append("uptime: ").append((SystemClock.elapsedRealtime() - startedAtElapsed) / 1000).append("s\n")
            append("memory: max=").append(Runtime.getRuntime().maxMemory() / 1024 / 1024)
                .append("MB used=").append(
                    (Runtime.getRuntime().totalMemory() - Runtime.getRuntime().freeMemory()) / 1024 / 1024
                ).append("MB\n")
            append("lastExit: ").append(if (abnormalLastExit == true) "abnormal" else "clean").append('\n')
            append("----\n")
            append(Log.getStackTraceString(error).take(MAX_BYTES))
        }
        val file = File(dir(app), "$PREFIX$stamp.txt")
        runCatching { file.writeText(text) }
        // 只保留最近 KEEP 份
        runCatching {
            dir(app).listFiles()
                ?.filter { it.isFile && it.name.startsWith(PREFIX) }
                ?.sortedByDescending { it.lastModified() }
                ?.drop(KEEP)
                ?.forEach { it.delete() }
        }
        // 系统「下载」再落一份（用户 / 电脑可直接看到；Android 10+ 走 MediaStore）
        runCatching { saveToDownloads(app, file.name, text) }
        Log.e(TAG, "crash saved: $stamp")
    }

    private fun saveToDownloads(app: Application, name: String, text: String) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, name)
                put(MediaStore.Downloads.MIME_TYPE, "text/plain")
                put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
                // 先占位再提交：避免其他应用读到写了一半的文件（Android 10+ 规范做法）
                put(MediaStore.Downloads.IS_PENDING, 1)
            }
            val uri = app.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) ?: return
            app.contentResolver.openOutputStream(uri)?.use { it.write(text.toByteArray()) }
            values.clear()
            values.put(MediaStore.Downloads.IS_PENDING, 0)
            app.contentResolver.update(uri, values, null, null)
        }
    }

    /** 判定上一轮是否异常退出（有 .session 却没 .clean），并写好本轮标记 */
    private fun prepareSession(app: Application): Boolean {
        val d = dir(app)
        val session = File(d, SESSION)
        val clean = File(d, CLEAN)
        val abnormal = session.isFile && !(clean.isFile && clean.lastModified() >= session.lastModified())
        abnormalLastExit = abnormal
        runCatching {
            session.writeText(stamp())
            clean.delete()
        }
        return abnormal
    }

    private fun versionName(app: Application): String = runCatching {
        app.packageManager.getPackageInfo(app.packageName, 0).versionName ?: "?"
    }.getOrDefault("?")

    private fun stamp(): String = readableDate(System.currentTimeMillis())

    private fun readableDate(ms: Long): String =
        SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date(ms))
}
