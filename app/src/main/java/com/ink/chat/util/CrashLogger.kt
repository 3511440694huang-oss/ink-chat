package com.ink.chat.util

import android.app.Application
import android.content.ContentValues
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.util.Log
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 崩溃留痕（M6.1）。
 *
 * 墨屏设备上没有 adb，闪退后拿不到堆栈——所以在未捕获异常处把堆栈落盘：
 * - Android 10+：写进系统「下载」目录（MediaStore，免存储权限），文件名 `ink-crash-*.txt`；
 * - 更低版本：写进应用外部目录 files/crash/。
 *
 * 只保留最近 3 份，避免长期占空间。
 */
object CrashLogger {

    private const val TAG = "CrashLogger"
    private const val PREFIX = "ink-crash-"

    fun install(app: Application) {
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            runCatching { save(app, error) }
            previous?.uncaughtException(thread, error)
        }
    }

    private fun save(app: Application, error: Throwable) {
        val stamp = SimpleDateFormat("MMdd-HHmmss", Locale.US).format(Date())
        val text = buildString {
            append("time: ").append(Date()).append('\n')
            append("device: ").append(Build.MANUFACTURER).append(' ').append(Build.MODEL)
            append(" / Android ").append(Build.VERSION.RELEASE)
            append(" (SDK ").append(Build.VERSION.SDK_INT).append(")\n")
            append("app: ").append(app.packageName).append('\n')
            append("----\n")
            append(Log.getStackTraceString(error))
        }
        // 1) 应用外部目录（总能写）
        runCatching {
            val dir = File(app.getExternalFilesDir(null), "crash")
            dir.mkdirs()
            File(dir, "$PREFIX$stamp.txt").writeText(text)
            dir.listFiles()?.sortedByDescending { it.lastModified() }?.drop(3)?.forEach { it.delete() }
        }
        // 2) 系统下载目录（用户 / 电脑都能直接看到）
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val values = ContentValues().apply {
                    put(MediaStore.Downloads.DISPLAY_NAME, "$PREFIX$stamp.txt")
                    put(MediaStore.Downloads.MIME_TYPE, "text/plain")
                    put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
                }
                val uri = app.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                uri?.let { u ->
                    app.contentResolver.openOutputStream(u)?.use { it.write(text.toByteArray()) }
                }
            }
        }
        Log.e(TAG, "crash saved: $stamp")
    }
}
