package com.ink.chat

import android.app.Application
import com.ink.chat.data.backup.BackupManager
import com.ink.chat.di.appModule
import com.ink.chat.util.CrashLogger
import org.koin.android.ext.koin.androidContext
import org.koin.core.context.startKoin

/**
 * 应用入口。
 * M1：装配 Koin 容器（与 novel-agent 同模式）。
 * M5.7：启动时先完成「备份恢复」收尾（在 Room 初始化之前替换数据库 / 设置 / 字体）。
 * 0.9.4：先装崩溃留痕；恢复收尾失败只记录不崩溃（恢复损坏的备份不该让 App 打不开）。
 */
class App : Application() {
    override fun onCreate() {
        super.onCreate()
        // 崩溃留痕：必须在 Koin / Room 之前装好，否则启动期异常拿不到堆栈（M6.1）
        CrashLogger.install(this)
        // 待恢复收尾必须在任何 Room 使用之前执行（幂等；无暂存时直接返回）
        // 失败兜底：坏备份 / 磁盘满 / 文件占用都可能抛异常——记录后继续启动，用户仍能进 App
        runCatching { BackupManager.applyPendingRestore(this) }
            .onFailure { CrashLogger.recordNonFatal(this, it, "启动：备份恢复收尾") }
        runCatching {
            startKoin {
                androidContext(this@App)
                modules(appModule)
            }
        }.onFailure {
            // 容器装配失败时后续所有页面都会崩，先留痕再抛（宁可一次崩溃留证据，也别静默假死）
            CrashLogger.recordNonFatal(this, it, "启动：Koin 装配")
            throw it
        }
    }
}
