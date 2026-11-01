package com.ink.chat.ui.study

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.ink.chat.domain.model.StudyQuestion
import com.ink.chat.domain.model.StudyRecord
import com.ink.chat.domain.model.StudyReason
import com.ink.chat.domain.model.StudySummary
import com.ink.chat.ui.components.InkChip
import com.ink.chat.ui.components.InkNotice
import com.ink.chat.ui.components.inkClickable
import com.ink.chat.ui.components.rememberNoFlingBehavior
import com.ink.chat.ui.markdown.InlineRichText
import com.ink.chat.ui.markdown.InkMarkdown
import com.ink.chat.ui.markdown.MarkdownBody
import com.ink.chat.ui.components.InkTopBar
import com.ink.chat.ui.theme.Ink
import com.ink.chat.ui.theme.InkType
import com.ink.chat.ui.theme.LocalInkFontFamily
import com.ink.chat.ui.theme.inkLh
import org.koin.androidx.compose.koinViewModel
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 错题本（M6.0「学堂」）。
 *
 * 三个视图共处一屏、无转场：
 * ① 列表：统计条 + 学科筛选 + 错题行（题干摘要 / 知识点 / 错了几次 / 最近一次错在什么时候）；
 * ② 详情：完整题目 + 正确答案 + 解析 + 错题时间线（何时、选了什么、错因）+ 掌握 / 删除；
 * ③ 复盘：点「复盘」把本地统计交给模型，生成薄弱点分析 + 复习计划，整屏滚动阅读。
 */
@Composable
fun MistakeBookScreen(
    onBack: () -> Unit,
    vm: MistakeBookViewModel = koinViewModel(),
) {
    val questions by vm.questions.collectAsState()
    val summary by vm.summary.collectAsState()
    val subjects by vm.subjects.collectAsState()
    val filter by vm.subjectFilter.collectAsState()
    val detail by vm.detail.collectAsState()
    val records by vm.records.collectAsState()
    val review by vm.review.collectAsState()
    val generating by vm.generating.collectAsState()
    val notice by vm.notice.collectAsState()

    Column(Modifier.fillMaxSize().background(Ink.Paper)) {
        InkTopBar(
            title = when {
                review != null -> "复盘总结"
                detail != null -> "错题详情"
                else -> "错题本"
            },
            leftIcon = Icons.AutoMirrored.Outlined.ArrowBack,
            onLeft = {
                when {
                    review != null -> vm.closeReview()
                    detail != null -> vm.closeDetail()
                    else -> onBack()
                }
            },
            rightTextActions = if (detail == null && review == null) {
                listOf((if (generating) "生成中…" else "复盘") to { vm.generateReview() })
            } else {
                emptyList()
            },
        )

        notice?.let { n ->
            InkNotice(text = n, onDismiss = vm::dismissNotice)
        }

        when {
            review != null -> ReviewView(review!!)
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
                onFilter = vm::setFilter,
                onOpen = vm::open,
                onReview = { vm.generateReview() },
                generating = generating,
            )
        }
    }
}

// —— ① 列表 ——

@Composable
private fun ListView(
    questions: List<StudyQuestion>,
    summary: StudySummary,
    subjects: List<String>,
    filter: String?,
    onFilter: (String?) -> Unit,
    onOpen: (StudyQuestion) -> Unit,
    onReview: () -> Unit,
    generating: Boolean,
) {
    val listState = rememberLazyListState()
    val noFling = rememberNoFlingBehavior()

    Column(Modifier.fillMaxWidth().padding(horizontal = Ink.PadPage)) {
        Spacer(Modifier.height(10.dp))
        // 统计条（真实数据；错题本为空时只显示一行提示）
        Text(
            text = if (summary.total == 0) {
                "还没有错题。在学习模式里做题，做错会自动收进来。"
            } else {
                "共 ${summary.total} 题 · 待复习 ${summary.active} · 今日错 ${summary.wrongToday} · 本周错 ${summary.wrongWeek}"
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
    }

    // 学科筛选
    if (subjects.isNotEmpty()) {
        Row(
            Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = Ink.PadPage, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            InkChip("全部", selected = filter == null) { onFilter(null) }
            subjects.forEach { s ->
                InkChip(s, selected = filter == s) { onFilter(s) }
            }
        }
        Box(Modifier.fillMaxWidth().height(Ink.Hairline).background(Ink.Line))
    }

    if (questions.isEmpty()) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text(
                if (summary.total == 0) "做个题试试" else "这个学科还没有错题",
                fontSize = InkType.Alt,
                color = Ink.InkMid,
            )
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
            QuestionRow(q) { onOpen(q) }
        }
        item {
            Spacer(Modifier.height(8.dp))
            Box(
                Modifier
                    .fillMaxWidth()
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
            Spacer(Modifier.height(24.dp))
        }
    }
}

@Composable
private fun QuestionRow(q: StudyQuestion, onClick: () -> Unit) {
    Column(
        Modifier
            .fillMaxWidth()
            .inkClickable(onClick)
            .padding(vertical = 12.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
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
private fun ReviewView(text: String) {
    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = Ink.PadPage)
            .padding(top = 12.dp, bottom = 40.dp)
    ) {
        InkMarkdown(text, Modifier.fillMaxWidth(), Ink.Ink)
    }
}

// —— 工具 ——

private fun shortDate(ts: Long): String =
    SimpleDateFormat("M/d", Locale.getDefault()).format(Date(ts))

private fun fullDate(ts: Long): String =
    SimpleDateFormat("M月d日 HH:mm", Locale.getDefault()).format(Date(ts))
