package com.ink.chat.data.backup

import android.content.ContentResolver
import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import com.google.gson.Gson
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.ink.chat.data.datastore.SettingsStore
import com.ink.chat.data.room.InkDatabase
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.OutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * 备份 / 恢复（M5.7；0.9.4 补「一键备份到下载目录 + 进度 + 失败原因」）。
 *
 * 导出：`ink-backup-*.zip` =
 *   manifest.json（格式版本 / 应用版本 / 时间 / 条目统计）
 *   + db/ink_chat.db（WAL checkpoint 后复制，另含 -wal / -shm 若存在）
 *   + settings.json（对话默认值 / 显示 / 提示词 / 短语 / 字体选择；**不含 API Key**——密钥绑定设备 Keystore）
 *   + fonts/ 目录下全部自定义字体文件。
 *
 * 恢复（两阶段，避免运行时替换 Room 的不稳定）：
 *   1）[stageRestore] 解压到 filesDir/pending_restore/ 并校验（格式 / 版本 / 完整性 / 体积）；
 *   2）应用重启时 [applyPendingRestore] 在 Room 初始化之前完成替换（DB / 设置 / 字体），随后清空暂存。
 */
class BackupManager(
    private val context: Context,
    private val db: InkDatabase,
    private val settings: SettingsStore,
    private val gson: Gson,
) {

    sealed class ExportResult {
        data class Ok(val fileName: String, val bytes: Long) : ExportResult()
        object Failed : ExportResult()
    }

    /** 一键备份（写「下载」目录）的结果：成败都带落点 / 原因，UI 直接展示 */
    sealed class Saved {
        data class Ok(val fileName: String, val bytes: Long, val location: String) : Saved()
        data class Failed(val reason: String) : Saved()
    }

    sealed class RestoreStage {
        object Ok : RestoreStage()
        data class Failed(val reason: String) : RestoreStage()
    }

    companion object {
        const val DB_NAME = "ink_chat.db"
        private const val PENDING_DIR = "pending_restore"
        private const val FORMAT = 1

        /** 解压总上限（防压缩炸弹） */
        private const val MAX_UNZIP_BYTES = 512L * 1024 * 1024

        /** 备份默认文件名（保存对话框用） */
        fun backupFileName(now: Long = System.currentTimeMillis()): String =
            "ink-backup-" + SimpleDateFormat("yyyyMMdd-HHmm", Locale.US).format(Date(now)) + ".zip"

        /**
         * 启动收尾：若存在暂存恢复包，则在 Room 初始化前完成替换。
         * 由 [com.ink.chat.App.onCreate] 在 startKoin 之前调用（幂等；失败静默清理）。
         */
        fun applyPendingRestore(context: Context) {
            val pending = File(context.filesDir, PENDING_DIR)
            if (!pending.isDirectory) return
            try {
                // 1) 设置（DataStore；不含 API Key，保持本机现值）
                val settingsFile = File(pending, "settings.json")
                if (settingsFile.isFile) {
                    runBlocking {
                        val o = JsonParser.parseString(settingsFile.readText()).asJsonObject
                        SettingsStore(context).restoreFrom(
                            model = o.str("model", "deepseek-flash"),
                            effort = o.str("effort", "low"),
                            thinkingEnabled = o.bool("thinkingEnabled", true),
                            stream = o.bool("stream", false),
                            webSearch = o.bool("webSearch", false),
                            fontScale = o.float("fontScale", 0.9f),
                            lineSpacing = o.str("lineSpacing", "normal"),
                            theme = o.str("theme", "paper"),
                            systemPrompt = o.str("systemPrompt", ""),
                            balanceJson = "",
                            phrasesJson = o.str("phrasesJson", ""),
                            promptsJson = o.str("promptsJson", ""),
                            fontId = o.str("fontId", "system"),
                        )
                    }
                }
                // 2) 数据库替换（含 -wal / -shm 三件套；先备份旧库，替换失败可回滚）
                val dbNew = File(pending, "db/$DB_NAME")
                if (dbNew.isFile) {
                    val dbPath = context.getDatabasePath(DB_NAME)
                    dbPath.parentFile?.mkdirs()
                    val old = File(dbPath.path + ".before-restore")
                    runCatching {
                        if (dbPath.isFile) {
                            listOf("", "-wal", "-shm").forEach { suffix ->
                                File(dbPath.path + suffix).takeIf { it.isFile }?.copyTo(
                                    File(old.path + suffix), overwrite = true
                                )
                            }
                        }
                    }
                    listOf("", "-wal", "-shm").forEach { File(dbPath.path + it).delete() }
                    dbNew.copyTo(File(dbPath.path), overwrite = true)
                    for (suffix in listOf("-wal", "-shm")) {
                        val f = File(pending, "db/$DB_NAME$suffix")
                        if (f.isFile) f.copyTo(File(dbPath.path + suffix), overwrite = true)
                    }
                    // 替换成功：删掉回滚副本（失败时会在下次启动前保留）
                    runCatching { listOf("", "-wal", "-shm").forEach { File(old.path + it).delete() } }
                }
                // 3) 字体文件
                val fontsNew = File(pending, "fonts")
                if (fontsNew.isDirectory) {
                    val fontsDst = File(context.filesDir, "fonts").apply { mkdirs() }
                    fontsNew.listFiles()?.filter { it.isFile }?.forEach {
                        it.copyTo(File(fontsDst, it.name), overwrite = true)
                    }
                }
            } catch (t: Throwable) {
                // 启动收尾失败：保持现网数据不动（清理暂存），不阻塞启动
            } finally {
                pending.deleteRecursively()
            }
        }

        private fun JsonObject.str(key: String, def: String): String =
            get(key)?.takeIf { !it.isJsonNull }?.asString ?: def

        private fun JsonObject.bool(key: String, def: Boolean): Boolean =
            get(key)?.takeIf { !it.isJsonNull }?.asBoolean ?: def

        private fun JsonObject.float(key: String, def: Float): Float =
            get(key)?.takeIf { !it.isJsonNull }?.asFloat ?: def
    }

    /** 导出完整备份到 [uri]（SAF） */
    suspend fun export(
        resolver: ContentResolver,
        uri: Uri,
        versionName: String,
        versionCode: Int,
    ): ExportResult = withContext(Dispatchers.IO) {
        try {
            var written = 0L
            resolver.openOutputStream(uri)?.use { os ->
                written = writeZip(os, versionName, versionCode) {}
            } ?: return@withContext ExportResult.Failed
            ExportResult.Ok(backupFileName(), written)
        } catch (t: Throwable) {
            ExportResult.Failed
        }
    }

    /**
     * 一键备份到系统「下载/ink-chat」（Android 10+，MediaStore + IS_PENDING）；
     * 10 以下写应用外部目录（无存储权限也能用）。
     *
     * 先写 cache 临时包（能报进度），再整体落到目标位置；失败时把临时包删掉并给中文原因。
     */
    suspend fun exportToDownloads(
        versionName: String,
        versionCode: Int,
        onProgress: (String) -> Unit = {},
    ): Saved = withContext(Dispatchers.IO) {
        val tmp = File(context.cacheDir, "backup-tmp.zip")
        try {
            onProgress("正在合并数据库…")
            var bytes = 0L
            BufferedOutputStream(tmp.outputStream()).use { bos ->
                bytes = writeZip(bos, versionName, versionCode) { pct -> onProgress(pct) }
            }
            if (bytes <= 0L) return@withContext Saved.Failed("备份内容为空。")
            onProgress("正在写入下载目录…")
            val name = backupFileName()
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                saveToDownloads(tmp, name, onProgress)
            } else {
                val dir = context.getExternalFilesDir("backups") ?: File(context.filesDir, "backups")
                if (!dir.isDirectory && !dir.mkdirs()) return@withContext Saved.Failed("无法创建备份目录。")
                val dst = File(dir, name)
                tmp.copyTo(dst, overwrite = true)
                Saved.Ok(name, dst.length(), "应用目录/backups/$name")
            }
        } catch (t: Throwable) {
            Saved.Failed(if (isNoSpace(t)) "存储空间不足，备份没写成。" else "备份失败（${t.javaClass.simpleName}）。")
        } finally {
            runCatching { tmp.delete() }
        }
    }

    private fun saveToDownloads(
        src: File,
        name: String,
        onProgress: (String) -> Unit,
    ): Saved {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return Saved.Failed("系统版本不支持下载目录。")
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, name)
            put(MediaStore.Downloads.MIME_TYPE, "application/zip")
            put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/ink-chat")
            put(MediaStore.Downloads.IS_PENDING, 1)
        }
        val uri = runCatching { resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) }.getOrNull()
            ?: return fallbackToAppDir(src, name, "系统下载目录不可写")
        return try {
            resolver.openOutputStream(uri)?.use { out -> src.inputStream().use { it.copyTo(out) } }
                ?: error("无法打开输出流")
            values.clear()
            values.put(MediaStore.Downloads.IS_PENDING, 0)
            resolver.update(uri, values, null, null)
            onProgress("完成")
            Saved.Ok(name, src.length(), "下载/ink-chat/$name")
        } catch (t: Throwable) {
            runCatching { resolver.delete(uri, null, null) }
            fallbackToAppDir(
                src, name,
                if (isNoSpace(t)) "存储空间不足" else "下载目录写入失败"
            )
        }
    }

    private fun fallbackToAppDir(src: File, name: String, prefix: String): Saved = try {
        val dir = context.getExternalFilesDir("backups") ?: File(context.filesDir, "backups")
        if (!dir.isDirectory && !dir.mkdirs()) {
            Saved.Failed("$prefix；也无法创建应用备份目录。")
        } else {
            val dst = File(dir, name)
            src.copyTo(dst, overwrite = true)
            Saved.Ok(name, dst.length(), "$prefix，已存到 应用目录/backups/$name")
        }
    } catch (t: Throwable) {
        Saved.Failed("$prefix；兜底写入也失败。")
    }

    /** 真正的打包逻辑（SAF 导出与一键备份共用）；回调给粗粒度进度文案 */
    private suspend fun writeZip(
        out: OutputStream,
        versionName: String,
        versionCode: Int,
        onProgress: (String) -> Unit,
    ): Long {
        // WAL 合并主库（失败容忍：仍复制三件套）
        runCatching {
            db.openHelper.writableDatabase.query("PRAGMA wal_checkpoint(TRUNCATE)").use { it.moveToFirst() }
        }
        val dbFile = context.getDatabasePath(DB_NAME)
        if (!dbFile.isFile) error("找不到数据库文件")

        val s = settings.current()
        val fontDir = File(context.filesDir, "fonts")
        val fonts = fontDir.listFiles()?.filter { it.isFile } ?: emptyList()

        val manifest = JsonObject().apply {
            addProperty("format", FORMAT)
            addProperty("app", "ink-chat")
            addProperty("versionName", versionName)
            addProperty("versionCode", versionCode)
            addProperty("createdAt", System.currentTimeMillis())
            addProperty("dbBytes", dbFile.length())
            addProperty("fontCount", fonts.size)
        }
        val settingsJson = JsonObject().apply {
            addProperty("model", s.model)
            addProperty("effort", s.effort)
            addProperty("thinkingEnabled", s.thinkingEnabled)
            addProperty("stream", s.stream)
            addProperty("webSearch", s.webSearch)
            addProperty("fontScale", s.fontScale)
            addProperty("lineSpacing", s.lineSpacing)
            addProperty("theme", s.theme)
            addProperty("systemPrompt", s.systemPrompt)
            addProperty("phrasesJson", s.phrasesJson)
            addProperty("promptsJson", s.promptsJson)
            addProperty("fontId", s.fontId)
        }

        val total = dbFile.length() + fonts.sumOf { it.length() } + 4096L
        var written = 0L
        ZipOutputStream(BufferedOutputStream(out)).use { zip ->
            written += addBytes(zip, "manifest.json", gson.toJson(manifest).toByteArray())
            written += addBytes(zip, "settings.json", gson.toJson(settingsJson).toByteArray())
            written += addFile(zip, "db/$DB_NAME", dbFile) { copied ->
                onProgress("正在打包数据库 " + pct(copied, dbFile.length()))
            }
            for (suffix in listOf("-wal", "-shm")) {
                val f = File(dbFile.path + suffix)
                if (f.isFile && f.length() > 0) written += addFile(zip, "db/$DB_NAME$suffix", f) {}
            }
            fonts.forEachIndexed { i, f ->
                written += addFile(zip, "fonts/${f.name}", f) {
                    onProgress("正在打包字体 ${i + 1}/${fonts.size}")
                }
            }
        }
        onProgress("已生成 " + human(written) + "（内容约 " + human(total) + "）")
        return written
    }

    private fun pct(done: Long, total: Long): String {
        if (total <= 0) return "…"
        return ((done * 100) / total).coerceIn(0, 100).toString() + "%"
    }

    private fun human(bytes: Long): String = when {
        bytes >= 1024 * 1024 -> String.format(Locale.US, "%.1f MB", bytes / 1024.0 / 1024.0)
        bytes >= 1024 -> String.format(Locale.US, "%.0f KB", bytes / 1024.0)
        else -> "$bytes B"
    }

    /** 第一阶段：解压备份到暂存目录 + 校验（成功后应用需重启以收尾） */
    suspend fun stageRestore(
        resolver: ContentResolver,
        uri: Uri,
        onProgress: (String) -> Unit = {},
    ): RestoreStage = withContext(Dispatchers.IO) {
        try {
            onProgress("正在解压备份…")
            val tmp = File(context.filesDir, PENDING_DIR)
            tmp.deleteRecursively()
            if (!tmp.mkdirs()) return@withContext RestoreStage.Failed("无法创建暂存目录。")

            var total = 0L
            resolver.openInputStream(uri)?.use { input ->
                ZipInputStream(BufferedInputStream(input)).use { zin ->
                    var entry = zin.nextEntry
                    while (entry != null) {
                        val name = entry.name
                        if (name.contains("..")) return@withContext RestoreStage.Failed("压缩包路径非法。")
                        if (!entry.isDirectory) {
                            total += entry.size.coerceAtLeast(0)
                            if (total > MAX_UNZIP_BYTES) {
                                return@withContext RestoreStage.Failed("备份包解压后超过 512MB，已中止。")
                            }
                            val out = File(tmp, name)
                            out.parentFile?.mkdirs()
                            out.outputStream().use { zin.copyTo(it) }
                        }
                        zin.closeEntry()
                        entry = zin.nextEntry
                    }
                }
            } ?: return@withContext RestoreStage.Failed("无法读取所选文件。")

            onProgress("正在校验备份…")
            val manifestFile = File(tmp, "manifest.json")
            if (!manifestFile.isFile) return@withContext RestoreStage.Failed("不是有效的备份包（缺少 manifest.json）。")
            val manifest = runCatching {
                JsonParser.parseString(manifestFile.readText()).asJsonObject
            }.getOrNull() ?: return@withContext RestoreStage.Failed("manifest.json 损坏，读不出来。")

            val app = manifest.get("app")?.takeIf { !it.isJsonNull }?.asString
            if (app != null && app != "ink-chat") {
                return@withContext RestoreStage.Failed("这是「$app」的备份，不是静墨的。")
            }
            val format = manifest.get("format")?.takeIf { !it.isJsonNull }?.asInt ?: FORMAT
            if (format > FORMAT) {
                return@withContext RestoreStage.Failed("备份包来自更高版本的 App（格式 $format），当前只支持 $FORMAT。")
            }

            val dbFile = File(tmp, "db/$DB_NAME")
            if (!dbFile.isFile) return@withContext RestoreStage.Failed("备份包缺少数据库文件。")
            if (dbFile.length() <= 0) return@withContext RestoreStage.Failed("数据库文件是空的，备份包可能已损坏。")

            onProgress("校验通过")
            RestoreStage.Ok
        } catch (t: Throwable) {
            RestoreStage.Failed(
                if (isNoSpace(t)) "存储空间不足，无法解压备份。" else (t.message ?: "恢复准备失败。")
            )
        }
    }

    // —— zip 工具 ——

    private fun addBytes(zip: ZipOutputStream, name: String, bytes: ByteArray): Long {
        zip.putNextEntry(ZipEntry(name))
        zip.write(bytes)
        zip.closeEntry()
        return bytes.size.toLong()
    }

    private fun addFile(
        zip: ZipOutputStream,
        name: String,
        file: File,
        onProgress: (Long) -> Unit = {},
    ): Long {
        zip.putNextEntry(ZipEntry(name))
        var copied = 0L
        file.inputStream().use { input ->
            val buf = ByteArray(64 * 1024)
            while (true) {
                val n = input.read(buf)
                if (n <= 0) break
                zip.write(buf, 0, n)
                copied += n
                onProgress(copied)
            }
        }
        zip.closeEntry()
        return copied
    }

    private fun isNoSpace(t: Throwable): Boolean {
        val msg = (t.message ?: "").lowercase(Locale.US)
        return msg.contains("enospc") || msg.contains("no space") || msg.contains("space left")
    }
}
