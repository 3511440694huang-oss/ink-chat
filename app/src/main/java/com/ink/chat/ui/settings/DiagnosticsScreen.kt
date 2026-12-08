package com.ink.chat.ui.settings

import android.app.Application
import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.ink.chat.BuildConfig
import com.ink.chat.ui.components.InkNotice
import com.ink.chat.ui.components.InkTopBar
import com.ink.chat.ui.components.inkClickable
import com.ink.chat.ui.theme.Ink
import com.ink.chat.ui.theme.InkType
import com.ink.chat.ui.theme.inkLh
import com.ink.chat.util.CrashLogger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 诊断页（0.9.4 新增）。
 *
 * 面向的场景：墨屏设备上没有 adb，用户报「闪退 / 某个功能不生效」时，需要**应用内**就能看到
 * 崩溃堆栈、上次是否异常退出、设备与版本信息，并能一键复制成文本发出来。
 *
 * 数据源：[CrashLogger]（应用外部目录 crash 下的 txt 文件）+ 数据库文件大小；不申请任何存储权限。
 * 交互：列表 → 详情 → 复制/删除；全部无动画、无彩色，行高 ≥ 54dp。
 */
@Composable
fun DiagnosticsScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val app = context.applicationContext as Application
    val clipboard = LocalClipboardManager.current
    val scope = rememberCoroutineScope()

    var info by remember { mutableStateOf(Info.empty()) }
    var reports by remember { mutableStateOf<List<CrashLogger.Report>>(emptyList()) }
    var nonFatal by remember { mutableStateOf("") }
    var showNonFatal by remember { mutableStateOf(false) }
    /** 详情页当前打开的报告（null = 列表页） */
    var detailName by remember { mutableStateOf<String?>(null) }
    var detailText by remember { mutableStateOf("") }
    var notice by remember { mutableStateOf<String?>(null) }

    val reload: () -> Unit = {
        scope.launch {
            val loaded = withContext(Dispatchers.IO) {
                Info(
                    version = BuildConfig.VERSION_NAME + "（" + BuildConfig.VERSION_CODE + "）",
                    device = Build.MANUFACTURER + " " + Build.MODEL,
                    android = Build.VERSION.RELEASE + "（SDK " + Build.VERSION.SDK_INT + "）",
                    lastExit = if (CrashLogger.sessionState(app)) "异常退出（崩溃或被系统终止）" else "正常",
                    dbSize = dbSizeText(app),
                    crashCount = CrashLogger.list(app).size,
                ) to CrashLogger.list(app)
            }
            info = loaded.first
            reports = loaded.second
        }
    }
    LaunchedEffect(Unit) { reload() }

    if (detailName != null) {
        // —— 详情页 ——
        Column(Modifier.fillMaxSize().background(Ink.Paper)) {
            InkTopBar(
                title = "崩溃详情",
                leftIcon = Icons.AutoMirrored.Outlined.ArrowBack,
                onLeft = {
                    detailName = null
                    detailText = ""
                },
                rightTextActions = listOf(
                    "复制" to {
                        clipboard.setText(AnnotatedString(detailText))
                        notice = "已复制到剪贴板。"
                    },
                    "删除" to {
                        val name = detailName
                        detailName = null
                        detailText = ""
                        if (name != null) {
                            scope.launch {
                                val ok = withContext(Dispatchers.IO) { CrashLogger.delete(app, name) }
                                notice = if (ok) "已删除。" else "删除失败。"
                                reload()
                            }
                        }
                    },
                )
            )
            Column(
                Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = Ink.PadPage, vertical = Ink.PadTight)
            ) {
                Text(
                    text = detailText,
                    fontSize = InkType.Mono,
                    lineHeight = inkLh(22f),
                    color = Ink.InkDeep,
                )
                Spacer(Modifier.height(Ink.PadBlock))
            }
        }
        notice?.let { InkNotice(it, onDismiss = { notice = null }) }
        return
    }

    // —— 列表页 ——
    Column(Modifier.fillMaxSize().background(Ink.Paper)) {
        InkTopBar(
            title = "诊断",
            leftIcon = Icons.AutoMirrored.Outlined.ArrowBack,
            onLeft = onBack,
            rightTextActions = listOf(
                "复制报告" to {
                    scope.launch {
                        val text = withContext(Dispatchers.IO) { CrashLogger.exportText(app) }
                        clipboard.setText(AnnotatedString(text))
                        notice = "诊断报告已复制。"
                    }
                },
                "刷新" to { reload() },
            )
        )
        Column(
            Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = Ink.PadPage, vertical = Ink.PadTight)
        ) {
            SectionTitle("运行环境")
            InfoRow("版本", info.version)
            InfoRow("设备", info.device)
            InfoRow("系统", info.android)
            InfoRow("上次退出", info.lastExit)
            InfoRow("数据库", info.dbSize)

            SectionTitle("崩溃记录")
            if (reports.isEmpty()) {
                Text(
                    text = "暂无崩溃记录。",
                    modifier = Modifier.padding(vertical = 14.dp),
                    fontSize = InkType.Alt,
                    color = Ink.InkMid,
                )
            } else {
                reports.forEach { r ->
                    InfoRow(
                        label = formatTime(r.timeMs),
                        value = sizeText(r.sizeBytes),
                    ) {
                        scope.launch {
                            val text = withContext(Dispatchers.IO) { CrashLogger.read(app, r.name) }
                            detailName = r.name
                            detailText = text ?: "（读取失败：文件已被系统清理）"
                        }
                    }
                }
            }

            SectionTitle("非致命异常")
            InfoRow(
                "被兜底吞掉的错误",
                if (showNonFatal) "收起" else "展开",
            ) {
                if (!showNonFatal) {
                    scope.launch {
                        nonFatal = withContext(Dispatchers.IO) { CrashLogger.nonFatalText(app) }
                        showNonFatal = true
                        if (nonFatal.isBlank()) notice = "暂无记录。"
                    }
                } else {
                    showNonFatal = false
                }
            }
            if (showNonFatal && nonFatal.isNotBlank()) {
                Text(
                    text = nonFatal,
                    modifier = Modifier.padding(vertical = 8.dp),
                    fontSize = InkType.Alt,
                    lineHeight = inkLh(24f),
                    color = Ink.InkMid,
                )
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    ActionText("复制") {
                        clipboard.setText(AnnotatedString(nonFatal))
                        notice = "已复制到剪贴板。"
                    }
                }
            }
            Text(
                text = "日志只保留最近 5 份，保存在应用外部目录（crash/），同时在系统「下载」留一份。" +
                    "内容不含 API Key 与聊天正文。",
                modifier = Modifier.padding(vertical = 12.dp),
                fontSize = InkType.Caption,
                lineHeight = inkLh(20f),
                color = Ink.InkMid,
            )
            Spacer(Modifier.height(Ink.PadBlock))
        }
    }
    notice?.let { InkNotice(it, onDismiss = { notice = null }) }
}

// —— 数据 ——

private data class Info(
    val version: String,
    val device: String,
    val android: String,
    val lastExit: String,
    val dbSize: String,
    val crashCount: Int,
) {
    companion object {
        fun empty() = Info("—", "—", "—", "—", "—", 0)
    }
}

private fun dbSizeText(app: Application): String = runCatching {
    val f = File(app.getDatabasePath("ink_chat.db").path)
    if (!f.exists()) "空" else sizeText(f.length())
}.getOrDefault("—")

private fun sizeText(bytes: Long): String = when {
    bytes >= 1024 * 1024 -> String.format(Locale.US, "%.1f MB", bytes / 1024.0 / 1024.0)
    bytes >= 1024 -> String.format(Locale.US, "%.0f KB", bytes / 1024.0)
    else -> "$bytes B"
}

private fun formatTime(ms: Long): String =
    SimpleDateFormat("MM-dd HH:mm:ss", Locale.US).format(Date(ms))

// —— 版式（与设置页同构） ——

@Composable
private fun SectionTitle(text: String) {
    Column(Modifier.fillMaxWidth().padding(top = Ink.PadBlock, bottom = 4.dp)) {
        Text(
            text = text,
            fontSize = InkType.Caption,
            fontWeight = FontWeight.SemiBold,
            color = Ink.InkMid
        )
        Spacer(Modifier.height(6.dp))
        Box(Modifier.fillMaxWidth().height(Ink.Hairline).background(Ink.Line))
    }
}

@Composable
private fun InfoRow(label: String, value: String? = null, onClick: (() -> Unit)? = null) {
    Row(
        Modifier
            .fillMaxWidth()
            .then(if (onClick != null) Modifier.inkClickable(onClick) else Modifier)
            .padding(vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            modifier = Modifier.weight(1f),
            fontSize = InkType.Body,
            color = Ink.Ink
        )
        if (value != null) {
            Text(
                text = value,
                fontSize = InkType.Alt,
                color = Ink.InkMid
            )
        }
    }
}

@Composable
private fun ActionText(label: String, onClick: () -> Unit) {
    Box(
        Modifier
            .height(Ink.Touch)
            .inkClickable(onClick)
            .padding(horizontal = 8.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(label, fontSize = InkType.Alt, color = Ink.Ink, fontWeight = FontWeight.SemiBold)
    }
}
