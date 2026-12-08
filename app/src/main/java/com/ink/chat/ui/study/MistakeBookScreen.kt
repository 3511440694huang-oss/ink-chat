package com.ink.chat.ui.study

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.ink.chat.domain.model.StudyQuestion
import com.ink.chat.domain.model.StudyRecord
import com.ink.chat.domain.model.StudyReason
import com.ink.chat.domain.model.StudySummary
import com.ink.chat.ui.components.InkChip
import com.ink.chat.ui.components.InkConfirmDialog
import com.ink.chat.ui.components.InkNotice
import com.ink.chat.ui.components.InkSelectDialog
import com.ink.chat.ui.components.InkTopBar
import com.ink.chat.ui.components.inkClickable
import com.ink.chat.ui.components.rememberNoFlingBehavior
import com.ink.chat.ui.markdown.InlineRichText
import com.ink.chat.ui.markdown.InkMarkdown
import com.ink.chat.ui.markdown.MarkdownBody
import com.ink.chat.ui.theme.Ink
import com.ink.chat.ui.theme.InkType
import com.ink.chat.ui.theme.LocalInkFontFamily
import com.ink.chat.ui.theme.inkLh
import org.koin.androidx.compose.koinViewModel
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 错题本（M6.0「学堂」；0.9.4 补完善）。
 *
 * 四个视图共处一屏、无转场：
 * ① 列表：统计条 + 四维筛选（学科 / 状态 / 错因 / 时间）+ 错题行；管理模式可批量掌握 / 删除 / 导出；
 * ② 详情：完整题目 + 正确答案 + 解析 + 错题时间线 + 掌握 / 删除；
 * ③ 复盘：把本地统计交给模型，生成薄弱点分析与复习计划（自动留档）；
 * ④ 复盘记录：本地留档列表，可回看 / 删除。
 *
 * 导出落点：Android 10+ 写系统「下载/ink-chat」，10 以下写应用外部目录（无存储权限也能用）。
 */
@Composable
fun MistakeBookScreen(
    onBack: () -> Unit,
    vm: MistakeBookViewModel = koinViewModel(),
) {
    val questions by vm.questions.collectAsState()
    val summary by vm.summary.collectAsState()
    val subjects by vm.subjects.collectAsState()
    val filter by vm.filter.collectAsState()
    val detail by vm.detail.collectAsState()
    val records by vm.records.collectAsState()
    val review by vm.review.collectAsState()
    val generating by vm.generating.collectAsState()
    val notice by vm.notice.collectAsState()
    val manage by vm.manage.collectAsState()
    val selected by vm.selected.collectAsState()
    val exporting by vm.exporting.collectAsState()
    val archive by vm.archive.collectAsState()
    val archiveOpen by vm.archiveOpen.collectAsState()
    val statusCounts by vm.statusCounts.collectAsState()

    val context = LocalContext.current
    LaunchedEffect(Unit) {
        // 留档目录与应用上下文绑定（幂等）
        ReviewArchive.attach(context)
        vm.refreshArchive()
    }

    var reasonPicker by remember { mutableStateOf(false) }
    var exportPicker by remember { mutableStateOf(false) }
    var exportSelectedPicker by remember { mutableStateOf(false) }
    var confirmBatchDelete by remember { mutableStateOf(false) }
    var pendingDeleteArchive by remember { mutableStateOf<ReviewArchive.Entry?>(null) }

    Column(Modifier.fillMaxSize().background(Ink.Paper)) {
        InkTopBar(
            title = when {
                review != null -> "复盘总结"
                archiveOpen -> "复盘记录"
                detail != null -> "错题详情"
                manage -> "已选 ${selected.size} 题"
                else -> "错题本"
            },
            leftIcon = if (manage) Icons.Outlined.Close else Icons.AutoMirrored.Outlined.ArrowBack,
            onLeft = {
                when {
                    manage -> vm.exitManage()
                    review != null -> vm.closeReview()
                    archiveOpen -> vm.closeArchiveList()
                    detail != null -> vm.closeDetail()
                    else -> onBack()
                }
            },
            rightTextActions = when {
                detail != null || review != null || archiveOpen -> emptyList()
                manage -> {
                    val allSelected = questions.isNotEmpty() && selected.containsAll(questions.map { it.id })
                    listOf((if (allSelected) "清空" else "全选") to { vm.toggleSelectAll(questions) })
                }
                else -> listOf(
                    "导出" to { exportPicker = true },
                    (if (generating) "生成中…" else "复盘") to { vm.generateReview() },
                )
            },
        )

        notice?.let { n ->
            InkNotice(text = n, onDismiss = vm::dismissNotice)
        }

        when {
            review != null -> ReviewView(review!!)
            archiveOpen -> ArchiveView(
                entries = archive,
                onOpen = vm::openArchived,
                onDelete = { pendingDeleteArchive = it },
                onGenerate = { vm.closeArchiveList(); vm.generateReview() },
            )
            detail != null -> DetailView(
                question = detail!!,
                records = records,
                onMastered = { vm.setMastered(detail!!, it) },
                onDelete = { vm.delete(detail!!) },
                onAnnotate = { vm.annotate(detail!!.id, it) },
            )
            else -> ListView(
                questions = questions,
                summary = summary,
                subjects = subjects,
                filter = filter,
                counts = statusCounts,
                archiveCount = archive.size,
                manage = manage,
                selected = selected,
                exporting = exporting,
                onFilterSubject = vm::setSubject,
                onFilterStatus = vm::setStatus,
                onFilterReason = { reasonPicker = true },
                onFilterDays = vm::setSinceDays,
                onClearFilter = vm::clearFilter,
                onOpen = { if (manage) vm.toggleSelect(it.id) else vm.open(it) },
                onOpenArchive = vm::openArchiveList,
                onReview = { vm.generateReview() },
                generating = generating,
                onSelectAll = { vm.toggleSelectAll(questions) },
                onDeleteSelected = { confirmBatchDelete = true },
                onMasterSelected = vm::masterSelected,
                onExportSelected = { exportSelectedPicker = true },
                onExportAll = { exportPicker = true },
            )
        }
    }

    // —— 筛选：错因面板 ——
    if (reasonPicker) {
        val options = listOf("全部错因") + StudyReason.all
        InkSelectDialog(
            title = "按错因筛选",
            options = options,
            selectedIndex = options.indexOf(filter.reason ?: "全部错因").coerceAtLeast(0),
            onSelect = { idx ->
                vm.setReason(if (idx <= 0) null else options[idx])
                reasonPicker = false
            },
            onDismiss = { reasonPicker = false },
        )
    }

    // —— 导出格式选择 ——
    if (exportPicker) {
        InkSelectDialog(
            title = "导出当前 ${questions.size} 题",
            options = listOf("Markdown（便于阅读）", "JSON（便于备份/分析）"),
            selectedIndex = -1,
            onSelect = { idx ->
                vm.export(context, if (idx == 0) StudyExporter.Format.MARKDOWN else StudyExporter.Format.JSON)
                exportPicker = false
            },
            onDismiss = { exportPicker = false },
        )
    }
    if (exportSelectedPicker) {
        InkSelectDialog(
            title = "导出所选 ${selected.size} 题",
            options = listOf("Markdown（便于阅读）", "JSON（便于备份/分析）"),
            selectedIndex = -1,
            onSelect = { idx ->
                vm.exportSelected(context, if (idx == 0) StudyExporter.Format.MARKDOWN else StudyExporter.Format.JSON)
                exportSelectedPicker = false
            },
            onDismiss = { exportSelectedPicker = false },
        )
    }

    if (confirmBatchDelete) {
        InkConfirmDialog(
            title = "删除所选的 ${selected.size} 道错题？",
            message = "题目和它们的做题记录都会一起删除，不可恢复。",
            confirmLabel = "删除",
            onConfirm = {
                vm.deleteSelected()
                confirmBatchDelete = false
            },
            onDismiss = { confirmBatchDelete = false },
        )
    }

    pendingDeleteArchive?.let { entry ->
        InkConfirmDialog(
            title = "删除这条复盘记录？",
            message = "「" + entry.title + "」删除后不可恢复。",
            confirmLabel = "删除",
            onConfirm = {
                vm.deleteArchived(entry)
                pendingDeleteArchive = null
            },
            onDismiss = { pendingDeleteArchive = null },
        )
    }
}

// —— ① 列表 ——

@Composable
private fun ListView(
    questions: List<StudyQuestion>,
    summary: StudySummary,
    subjects: List<String>,
    filter: MistakeBookViewModel.Filter,
    counts: Map<MistakeBookViewModel.StatusFilter, Int>,
    archiveCount: Int,
    manage: Boolean,
    selected: Set<Long>,
    exporting: Boolean,
    onFilterSubject: (String?) -> Unit,
    onFilterStatus: (MistakeBookViewModel.StatusFilter) -> Unit,
    onFilterReason: () -> Unit,
    onFilterDays: (Int?) -> Unit,
    onClearFilter: () -> Unit,
    onOpen: (StudyQuestion) -> Unit,
    onOpenArchive: () -> Unit,
    onReview: () -> Unit,
    generating: Boolean,
    onSelectAll: () -> Unit,
    onDeleteSelected: () -> Unit,
    onMasterSelected: () -> Unit,
    onExportSelected: () -> Unit,
    onExportAll: () -> Unit,
) {
    val listState = rememberLazyListState()
    val noFling = rememberNoFlingBehavior()

    Column(Modifier.fillMaxWidth().padding(horizontal = Ink.PadPage)) {
        Spacer(Modifier.height(10.dp))
        // 统计条（真实数据；错题本为空时只显示一行提示）
        Text(
            text = when {
                summary.total == 0 -> "还没有错题。在学习模式里做题，做错会自动收进来。"
                filter.isDefault ->
                    "共 ${summary.total} 题 · 待复习 ${summary.active} · 今日错 ${summary.wrongToday} · 本周错 ${summary.wrongWeek}"
                else ->
                    "筛选：${questions.size} 题 / 共 ${summary.total} 题 · 待复习 ${summary.active} · 本周错 ${summary.wrongWeek}"
            },
            fontSize = InkType.Alt,
            lineHeight = inkLh(24f),
            color = if (summary.total == 0) Ink.InkMid else Ink.Ink,
        )
        if (summary.byTag.isNotEmpty()) {
            Spacer(Modifier.height(4.dp))
            Text(
                text = "高频知识点：" + summary.byTag.take(4).joinToString(" · ") { "${it.first}(${it.second})" },
                fontSize = InkType.Caption,
                color = Ink.InkMid,
                maxLines = 2,
            )
        }
        if (summary.byReason.isNotEmpty()) {
            Text(
                text = "错因分布：" + summary.byReason.take(4).joinToString(" · ") { "${it.first}(${it.second})" },
                fontSize = InkType.Caption,
                color = Ink.InkMid,
                maxLines = 2,
            )
        }
        // 复盘留档入口（有留档时才出现，避免新生负担）
        if (archiveCount > 0 && !manage) {
            Spacer(Modifier.height(6.dp))
            Row(
                Modifier.fillMaxWidth().height(Ink.Touch).inkClickable(onOpenArchive),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    "复盘记录（$archiveCount）",
                    fontSize = InkType.Caption,
                    color = Ink.Ink,
                    fontWeight = FontWeight.SemiBold,
                )
                Spacer(Modifier.width(8.dp))
                Text("▸", fontSize = InkType.Caption, color = Ink.InkMid)
            }
        }
        Spacer(Modifier.height(4.dp))
    }

    // 筛选第 1 行：学科
    if (subjects.isNotEmpty()) {
        Row(
            Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = Ink.PadPage, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            InkChip("全部学科", selected = filter.subject == null) { onFilterSubject(null) }
            subjects.forEach { s ->
                InkChip(s, selected = filter.subject == s) { onFilterSubject(s) }
            }
        }
    }

    // 筛选第 2 行：状态 / 错因 / 时间
    Row(
        Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = Ink.PadPage, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        MistakeBookViewModel.StatusFilter.entries.forEach { st ->
            val n = counts[st] ?: 0
            InkChip("${st.label} $n", selected = filter.status == st) { onFilterStatus(st) }
        }
        InkChip(filter.reason?.let { "错因 $it" } ?: "错因", selected = filter.reason != null) { onFilterReason() }
        InkChip("近 7 天", selected = filter.sinceDays == 7) {
            onFilterDays(if (filter.sinceDays == 7) null else 7)
        }
        if (!filter.isDefault) {
            InkChip("清除筛选", selected = false) { onClearFilter() }
        }
    }
    Box(Modifier.fillMaxWidth().height(Ink.Hairline).background(Ink.Line))

    if (questions.isEmpty()) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    if (summary.total == 0) "做个题试试" else "这个筛选条件下没有错题",
                    fontSize = InkType.Alt,
                    color = Ink.InkMid,
                )
                if (!filter.isDefault) {
                    Spacer(Modifier.height(8.dp))
                    Text(
                        "清除筛选",
                        modifier = Modifier
                            .height(Ink.Touch)
                            .inkClickable(onClearFilter)
                            .padding(horizontal = 12.dp, vertical = 12.dp),
                        fontSize = InkType.Alt,
                        color = Ink.Ink,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }
        }
        return
    }

    LazyColumn(
        state = listState,
        flingBehavior = noFling,
        contentPadding = PaddingValues(horizontal = Ink.PadPage, vertical = 8.dp),
        modifier = Modifier.fillMaxSize(),
    ) {
        items(questions, key = { it.id }) { q ->
            QuestionRow(
                q = q,
                manage = manage,
                checked = q.id in selected,
                onClick = { onOpen(q) },
            )
        }
        if (!manage) {
            item {
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Box(
                        Modifier
                            .weight(1f)
                            .height(Ink.Touch)
                            .border(Ink.StrongLine, Ink.Ink)
                            .inkClickable(enabled = !generating) { onReview() },
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            if (generating) "正在生成复盘…" else "生成复盘总结",
                            fontSize = InkType.Alt,
                            color = Ink.Ink,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                    Box(
                        Modifier
                            .weight(1f)
                            .height(Ink.Touch)
                            .border(Ink.Hairline, Ink.Line)
                            .inkClickable(enabled = !exporting) { onExportAll() },
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            if (exporting) "导出中…" else "导出全部",
                            fontSize = InkType.Alt,
                            color = Ink.Ink,
                        )
                    }
                }
                Spacer(Modifier.height(24.dp))
            }
        }
    }

    // 批量操作条（管理模式下固定底部）
    if (manage) {
        Box(
            Modifier
                .fillMaxWidth()
                .background(Ink.Paper)
        ) {
            Column {
                Box(Modifier.fillMaxWidth().height(Ink.Hairline).background(Ink.Line))
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = Ink.PadPage, vertical = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    BatchAction("全选", true, onSelectAll)
                    BatchAction(if (exporting) "导出…" else "导出", selected.isNotEmpty() && !exporting, onExportSelected)
                    BatchAction("掌握", selected.isNotEmpty(), onMasterSelected)
                    BatchAction("删除", selected.isNotEmpty(), onDeleteSelected)
                }
            }
        }
    }
}

@Composable
private fun androidx.compose.foundation.layout.RowScope.BatchAction(
    label: String,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    Box(
        Modifier
            .weight(1f)
            .height(Ink.Touch)
            .border(Ink.StrongLine, if (enabled) Ink.Ink else Ink.Line)
            .inkClickable(enabled = enabled) { onClick() },
        contentAlignment = Alignment.Center
    ) {
        Text(
            label,
            fontSize = InkType.Alt,
            color = if (enabled) Ink.Ink else Ink.InkMid,
            fontWeight = FontWeight.SemiBold,
        )
    }
}

@Composable
private fun QuestionRow(
    q: StudyQuestion,
    manage: Boolean,
    checked: Boolean,
    onClick: () -> Unit,
) {
    Column(
        Modifier
            .fillMaxWidth()
            .inkClickable(onClick)
            .padding(vertical = 12.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (manage) {
                Box(
                    Modifier
                        .width(18.dp)
                        .height(18.dp)
                        .border(Ink.StrongLine, Ink.Ink)
                        .background(if (checked) Ink.Ink else Ink.Paper)
                )
                Spacer(Modifier.width(10.dp))
            }
            Text(
                text = q.subject,
                fontSize = InkType.Caption,
                fontWeight = FontWeight.SemiBold,
                color = Ink.Ink,
            )
            if (q.mastered) {
                Text(" · 已掌握", fontSize = InkType.Caption, color = Ink.InkMid)
            }
            Spacer(Modifier.weight(1f))
            Text(
                text = buildString {
                    append("错 ").append(q.wrongCount).append(" 次")
                    q.lastWrongAt?.let { append(" · ").append(shortDate(it)) }
                },
                fontSize = InkType.Caption,
                color = Ink.InkMid,
            )
        }
        Spacer(Modifier.height(4.dp))
        Text(
            text = q.stem.replace('\n', ' ').take(120),
            fontSize = InkType.Alt,
            lineHeight = inkLh(24f),
            color = Ink.InkDeep,
            maxLines = 3,
        )
        if (q.tags.isNotEmpty()) {
            Spacer(Modifier.height(4.dp))
            Text(
                text = q.tags.joinToString(" · "),
                fontSize = InkType.Caption,
                color = Ink.InkMid,
                maxLines = 1,
            )
        }
        Spacer(Modifier.height(6.dp))
        Box(Modifier.fillMaxWidth().height(Ink.Hairline).background(Ink.Line))
    }
}

// —— ② 详情 ——

@Composable
private fun DetailView(
    question: StudyQuestion,
    records: List<StudyRecord>,
    onMastered: (Boolean) -> Unit,
    onDelete: () -> Unit,
    onAnnotate: (String) -> Unit,
) {
    val ff = LocalInkFontFamily.current
    var confirmDelete by rememberSaveable { mutableStateOf(false) }

    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = Ink.PadPage)
            .padding(top = 12.dp, bottom = 32.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(question.subject, fontSize = InkType.Caption, fontWeight = FontWeight.SemiBold, color = Ink.Ink)
            question.difficulty?.let { Text(" · $it", fontSize = InkType.Caption, color = Ink.InkMid) }
            Spacer(Modifier.weight(1f))
            Text(
                text = "错 ${question.wrongCount} 次" + (question.lastWrongAt?.let { " · 最近 " + shortDate(it) } ?: ""),
                fontSize = InkType.Caption,
                color = Ink.InkMid,
            )
        }
        Spacer(Modifier.height(8.dp))

        question.passage?.let { p ->
            Column(Modifier.fillMaxWidth().border(Ink.Hairline, Ink.Line).padding(10.dp)) {
                Text("原文", fontSize = InkType.Caption, color = Ink.InkMid)
                Spacer(Modifier.height(4.dp))
                MarkdownBody(p, Modifier.fillMaxWidth(), Ink.InkDeep)
            }
            Spacer(Modifier.height(10.dp))
        }

        MarkdownBody(question.stem, Modifier.fillMaxWidth(), Ink.Ink)

        if (question.options.isNotEmpty()) {
            Spacer(Modifier.height(8.dp))
            // 选项：一律一行一个（M6.1 排版调整，和题卡保持一致）
            question.options.forEach { opt ->
                val isAnswer = question.answer?.contains(opt.label) == true
                Row(
                    Modifier.fillMaxWidth().padding(vertical = 6.dp),
                    verticalAlignment = Alignment.Top
                ) {
                    Box(
                        Modifier
                            .padding(top = 1.dp)
                            .width(28.dp)
                            .height(28.dp)
                            .border(Ink.StrongLine, Ink.Ink)
                            .background(if (isAnswer) Ink.Ink else Ink.Paper),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            opt.label,
                            fontSize = InkType.Alt,
                            fontWeight = FontWeight.SemiBold,
                            color = if (isAnswer) Ink.Paper else Ink.Ink,
                        )
                    }
                    Spacer(Modifier.width(12.dp))
                    InlineRichText(
                        text = opt.text,
                        style = TextStyle(
                            fontSize = InkType.Body,
                            lineHeight = inkLh(30f),
                            color = Ink.InkDeep,
                            fontFamily = ff,
                        ),
                        modifier = Modifier.weight(1f).padding(top = 2.dp),
                    )
                    if (isAnswer) {
                        Text("✓", fontSize = InkType.Alt, color = Ink.Ink)
                    }
                }
            }
        }

        question.answer?.let {
            Spacer(Modifier.height(10.dp))
            Row(
                Modifier
                    .fillMaxWidth()
                    .border(Ink.StrongLine, Ink.Ink)
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("正确答案", fontSize = InkType.Caption, color = Ink.InkMid)
                Spacer(Modifier.width(12.dp))
                Text(it, fontSize = InkType.Display, fontWeight = FontWeight.SemiBold, color = Ink.Ink)
            }
        }

        question.explanation?.let { ex ->
            Spacer(Modifier.height(10.dp))
            Box(Modifier.fillMaxWidth().height(Ink.Hairline).background(Ink.Line))
            Spacer(Modifier.height(8.dp))
            Text("解析", fontSize = InkType.Caption, color = Ink.InkMid)
            Spacer(Modifier.height(4.dp))
            MarkdownBody(ex, Modifier.fillMaxWidth(), Ink.InkDeep)
        }

        // 错题时间线
        if (records.isNotEmpty()) {
            Spacer(Modifier.height(14.dp))
            Box(Modifier.fillMaxWidth().height(Ink.Hairline).background(Ink.Line))
            Spacer(Modifier.height(8.dp))
            Text("做错记录（${records.size} 次）", fontSize = InkType.Caption, color = Ink.InkMid)
            Spacer(Modifier.height(4.dp))
            records.take(12).forEach { r -> RecordRow(r) }
        }

        // 错因补记
        Spacer(Modifier.height(14.dp))
        Text("这次错在哪一步？点一下补记", fontSize = InkType.Caption, color = Ink.InkMid)
        Spacer(Modifier.height(6.dp))
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            StudyReason.all.chunked(3).forEach { rowItems ->
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    rowItems.forEach { r ->
                        Box(
                            Modifier
                                .height(40.dp)
                                .border(Ink.Hairline, Ink.Ink)
                                .inkClickable { onAnnotate(r) }
                                .padding(horizontal = 12.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(r, fontSize = InkType.Caption, color = Ink.Ink)
                        }
                    }
                }
            }
        }

        // 动作
        Spacer(Modifier.height(18.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Box(
                Modifier
                    .weight(1f)
                    .height(Ink.Touch)
                    .border(Ink.StrongLine, Ink.Ink)
                    .inkClickable { onMastered(!question.mastered) },
                contentAlignment = Alignment.Center
            ) {
                Text(
                    if (question.mastered) "放回待复习" else "标记已掌握",
                    fontSize = InkType.Alt,
                    color = Ink.Ink,
                    fontWeight = FontWeight.SemiBold,
                )
            }
            Box(
                Modifier
                    .weight(1f)
                    .height(Ink.Touch)
                    .border(Ink.StrongLine, Ink.Ink)
                    .inkClickable { confirmDelete = true },
                contentAlignment = Alignment.Center
            ) {
                Text("删除这题", fontSize = InkType.Alt, color = Ink.Ink)
            }
        }

        if (confirmDelete) {
            Spacer(Modifier.height(10.dp))
            Column(Modifier.fillMaxWidth().border(Ink.StrongLine, Ink.Ink).padding(12.dp)) {
                Text("删除后不可恢复，确定？", fontSize = InkType.Alt, color = Ink.Ink)
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        "确定删除",
                        modifier = Modifier
                            .height(Ink.Touch)
                            .inkClickable { onDelete() }
                            .padding(end = 12.dp, top = 12.dp),
                        fontSize = InkType.Alt,
                        fontWeight = FontWeight.SemiBold,
                        color = Ink.Ink,
                    )
                    Text(
                        "算了",
                        modifier = Modifier
                            .height(Ink.Touch)
                            .inkClickable { confirmDelete = false }
                            .padding(end = 12.dp, top = 12.dp),
                        fontSize = InkType.Alt,
                        color = Ink.InkMid,
                    )
                }
            }
        }
    }
}

@Composable
private fun RecordRow(r: StudyRecord) {
    Row(
        Modifier.fillMaxWidth().padding(vertical = 4.dp),
        verticalAlignment = Alignment.Top
    ) {
        Text(
            text = fullDate(r.createdAt),
            modifier = Modifier.width(112.dp),
            fontSize = InkType.Caption,
            color = Ink.InkMid,
        )
        Text(
            text = buildString {
                r.chosen?.let { append("选 ").append(it) }
                r.correct?.let { if (isNotEmpty()) append(" · "); append("对 ").append(it) }
                r.reason?.let { if (isNotEmpty()) append(" · "); append(it) }
                if (isEmpty()) append("未记录细节")
            },
            modifier = Modifier.weight(1f),
            fontSize = InkType.Caption,
            lineHeight = inkLh(20f),
            color = Ink.InkDeep,
        )
    }
}

// —— ③ 复盘 ——

@Composable
private fun ReviewView(review: MistakeBookViewModel.ReviewText) {
    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = Ink.PadPage)
            .padding(top = 12.dp, bottom = 40.dp)
    ) {
        if (review.archivedId != null) {
            Text(
                "本地留档 · 可随时回看",
                fontSize = InkType.Caption,
                color = Ink.InkMid,
            )
            Spacer(Modifier.height(8.dp))
        }
        InkMarkdown(text = review.text, color = Ink.Ink)
    }
}

// —— ④ 复盘记录 ——

@Composable
private fun ArchiveView(
    entries: List<ReviewArchive.Entry>,
    onOpen: (ReviewArchive.Entry) -> Unit,
    onDelete: (ReviewArchive.Entry) -> Unit,
    onGenerate: () -> Unit,
) {
    if (entries.isEmpty()) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text("还没有复盘记录。", fontSize = InkType.Alt, color = Ink.InkMid)
                Spacer(Modifier.height(10.dp))
                Box(
                    Modifier
                        .height(Ink.Touch)
                        .border(Ink.StrongLine, Ink.Ink)
                        .inkClickable(onGenerate)
                        .padding(horizontal = 16.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text("生成一次复盘", fontSize = InkType.Alt, color = Ink.Ink, fontWeight = FontWeight.SemiBold)
                }
            }
        }
        return
    }
    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = Ink.PadPage, vertical = 8.dp),
        flingBehavior = rememberNoFlingBehavior(),
    ) {
        items(entries, key = { it.id }) { e ->
            Column(
                Modifier
                    .fillMaxWidth()
                    .inkClickable { onOpen(e) }
                    .padding(vertical = 12.dp)
            ) {
                Text(
                    e.title,
                    fontSize = InkType.Body,
                    color = Ink.InkDeep,
                    maxLines = 2,
                )
                Spacer(Modifier.height(4.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        stampOf(e.createdAt) + " · " + e.chars + " 字",
                        fontSize = InkType.Caption,
                        color = Ink.InkMid,
                    )
                    Spacer(Modifier.weight(1f))
                    Text(
                        "删除",
                        modifier = Modifier
                            .height(Ink.Touch)
                            .inkClickable { onDelete(e) }
                            .padding(start = 12.dp, top = 12.dp),
                        fontSize = InkType.Caption,
                        color = Ink.InkMid,
                    )
                }
                Spacer(Modifier.height(6.dp))
                Box(Modifier.fillMaxWidth().height(Ink.Hairline).background(Ink.Line))
            }
        }
    }
}

// —— 工具 ——

private fun shortDate(ts: Long): String =
    SimpleDateFormat("M/d", Locale.getDefault()).format(Date(ts))

private fun fullDate(ts: Long): String =
    SimpleDateFormat("M月d日 HH:mm", Locale.getDefault()).format(Date(ts))

private fun stampOf(ts: Long): String =
    SimpleDateFormat("M月d日 HH:mm", Locale.getDefault()).format(Date(ts))
