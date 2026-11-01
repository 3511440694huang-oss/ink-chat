package com.ink.chat.ui.study

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.ink.chat.domain.model.StudyCard
import com.ink.chat.domain.model.StudyReason
import com.ink.chat.ui.components.inkClickable
import com.ink.chat.ui.markdown.InlineRichText
import com.ink.chat.ui.markdown.MarkdownBody
import com.ink.chat.ui.theme.Ink
import com.ink.chat.ui.theme.InkType
import com.ink.chat.ui.theme.LocalInkFontFamily
import com.ink.chat.ui.theme.inkLh

/**
 * 题卡交互回调（M6.0）。
 * 由对话页注入；[onSave] 的 wrong=false 表示「只收藏不计错」。
 */
data class StudyCardActions(
    val onSave: (card: StudyCard, wrong: Boolean, chosen: String?, reason: String?) -> Unit,
    val onOpenWrongBook: () -> Unit,
)

/**
 * 学习题卡（M6.0；M6.1 重排版）。
 *
 * M6.1 排版调整（按使用反馈）：
 * - **选项一律独立成行**：A/B/C/D 各自一行，方框 28dp + 12dp 间距 + 8dp 行距，不再挤在一起；
 * - 判定结果放进独立的方框区（反色边线），和题干、解析之间有明确的分隔线；
 * - 解析前加一条分隔线与小标题，长解析按段落渲染（不再是一大坨文字）；
 * - 阅读材料（英语）默认展开、可折叠；同一篇材料的第 2 题起默认折叠，避免刷屏。
 */
@Composable
fun StudyCardView(
    card: StudyCard,
    actions: StudyCardActions,
    color: Color = Ink.Ink,
) {
    // 同一张卡片的交互状态：消息重绘（流式刷新）时按题干保持
    val key = remember(card) { card.stem.take(60) }
    var chosen by rememberSaveable(key) { mutableStateOf<String?>(null) }
    var revealed by rememberSaveable(key) { mutableStateOf(false) }
    var reason by rememberSaveable(key) { mutableStateOf<String?>(null) }
    var saved by rememberSaveable(key) { mutableStateOf(false) }
    // 阅读原文折叠：后续小题默认折叠
    var passageOpen by rememberSaveable(key) { mutableStateOf(!card.followUp) }

    val correct = card.answer?.firstOrNull()?.uppercaseChar()
    val chosenChar = chosen?.firstOrNull()
    val judged = revealed && correct != null && chosenChar != null
    val isRight = judged && chosenChar == correct

    Column(
        Modifier
            .fillMaxWidth()
            .border(Ink.StrongLine, Ink.Ink)
            .padding(horizontal = 16.dp, vertical = 14.dp)
    ) {
        // ① 元信息
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = if (card.hasOptions) "选择题" else "解答题",
                fontSize = InkType.Caption,
                fontWeight = FontWeight.SemiBold,
                color = Ink.Ink,
            )
            Text(
                text = metaSuffix(card),
                modifier = Modifier.weight(1f),
                fontSize = InkType.Caption,
                color = Ink.InkMid,
                maxLines = 1,
            )
        }

        // ② 英语原文（可折叠）
        card.passage?.let { p ->
            Spacer(Modifier.height(12.dp))
            Row(
                Modifier
                    .fillMaxWidth()
                    .heightIn(min = Ink.Touch)
                    .inkClickable { passageOpen = !passageOpen },
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = (if (passageOpen) "▾ " else "▸ ") + "阅读原文 · " + p.length + " 字符",
                    fontSize = InkType.Caption,
                    color = Ink.InkMid,
                )
            }
            if (passageOpen) {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .border(Ink.Hairline, Ink.Line)
                        .padding(12.dp)
                ) {
                    MarkdownBody(p, Modifier.fillMaxWidth(), Ink.InkDeep)
                }
            }
        }

        // ③ 题干
        Spacer(Modifier.height(12.dp))
        MarkdownBody(card.stem, Modifier.fillMaxWidth(), color)

        // ④ 选项：一律一行一个
        if (card.hasOptions) {
            Spacer(Modifier.height(10.dp))
            card.options.forEach { opt ->
                OptionRow(
                    label = opt.label,
                    text = opt.text,
                    selected = chosen == opt.label,
                    correctLabel = if (revealed) correct?.toString() else null,
                    onClick = {
                        if (!revealed) {
                            chosen = opt.label
                            revealed = true
                            if (correct != null && opt.label.firstOrNull() != correct) {
                                if (!saved) {
                                    saved = true
                                    actions.onSave(card, true, opt.label, null)
                                }
                            }
                        }
                    },
                )
            }
        }

        // ⑤ 判定结果（独立方框，和内容拉开）
        if (revealed) {
            Spacer(Modifier.height(12.dp))
            Column(
                Modifier
                    .fillMaxWidth()
                    .border(Ink.StrongLine, Ink.Ink)
                    .padding(horizontal = 12.dp, vertical = 10.dp)
            ) {
                when {
                    correct == null -> Text(
                        "本题未给标准答案，请对照解析。",
                        fontSize = InkType.Alt,
                        color = Ink.InkMid,
                    )
                    chosenChar == null -> Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("正确答案", fontSize = InkType.Caption, color = Ink.InkMid)
                        Spacer(Modifier.width(10.dp))
                        Text(
                            card.answer ?: "",
                            fontSize = InkType.Display,
                            fontWeight = FontWeight.SemiBold,
                            color = Ink.Ink,
                        )
                    }
                    isRight -> Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("✓ 回答正确", fontSize = InkType.Alt, fontWeight = FontWeight.SemiBold, color = Ink.Ink)
                        Spacer(Modifier.width(8.dp))
                        Text("答案 $correct", fontSize = InkType.Caption, color = Ink.InkMid)
                    }
                    else -> {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("✕ 做错了", fontSize = InkType.Alt, fontWeight = FontWeight.SemiBold, color = Ink.Ink)
                            Spacer(Modifier.width(10.dp))
                            Text("你选 $chosenChar", fontSize = InkType.Alt, color = Ink.InkMid)
                            Spacer(Modifier.width(6.dp))
                            Text("·", fontSize = InkType.Alt, color = Ink.InkMid)
                            Spacer(Modifier.width(6.dp))
                            Text("正确 $correct", fontSize = InkType.Alt, fontWeight = FontWeight.SemiBold, color = Ink.Ink)
                        }
                        Spacer(Modifier.height(8.dp))
                        Text("错在哪一步？点一下记录", fontSize = InkType.Caption, color = Ink.InkMid)
                        Spacer(Modifier.height(6.dp))
                        ReasonChips(selected = reason) { r ->
                            reason = r
                            actions.onSave(card, true, chosenChar.toString(), r)
                        }
                    }
                }
            }
        }

        // ⑥ 解析
        if (revealed && (card.explanation != null || card.vocab.isNotEmpty())) {
            Spacer(Modifier.height(14.dp))
            Box(Modifier.fillMaxWidth().height(Ink.Hairline).background(Ink.Line))
            Spacer(Modifier.height(12.dp))
            card.explanation?.let { ex ->
                Text("解析", fontSize = InkType.Caption, fontWeight = FontWeight.SemiBold, color = Ink.InkMid)
                Spacer(Modifier.height(6.dp))
                MarkdownBody(ex, Modifier.fillMaxWidth(), Ink.InkDeep)
            }
            if (card.vocab.isNotEmpty()) {
                Spacer(Modifier.height(12.dp))
                Text("生词", fontSize = InkType.Caption, fontWeight = FontWeight.SemiBold, color = Ink.InkMid)
                Spacer(Modifier.height(4.dp))
                card.vocab.forEach { w ->
                    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                        Text(
                            w.word,
                            modifier = Modifier.width(108.dp),
                            fontSize = InkType.Alt,
                            fontWeight = FontWeight.SemiBold,
                            color = Ink.Ink,
                        )
                        Text(w.meaning, modifier = Modifier.weight(1f), fontSize = InkType.Alt, color = Ink.InkDeep)
                    }
                }
            }
        }

        // ⑦ 动作
        Spacer(Modifier.height(10.dp))
        Box(Modifier.fillMaxWidth().height(Ink.Hairline).background(Ink.Line))
        Row(verticalAlignment = Alignment.CenterVertically) {
            CardAction(if (!revealed) "看答案" else "收起") { revealed = !revealed }
            CardAction(if (saved) "已收藏" else "收藏") {
                if (!saved) {
                    saved = true
                    actions.onSave(card, false, chosenChar?.toString(), null)
                }
            }
            CardAction("错题本") { actions.onOpenWrongBook() }
        }
    }
}

private fun metaSuffix(card: StudyCard): String = buildString {
    append(" · ").append(card.subject)
    card.difficulty?.let { append(" · ").append(it) }
    val tag = card.tags.joinToString("·")
    if (tag.isNotBlank()) append(" · ").append(tag)
}

/** 选项行：方框标号 + 内容；判定后正确项反色并打勾，错选项打叉 */
@Composable
private fun OptionRow(
    label: String,
    text: String,
    selected: Boolean,
    correctLabel: String?,
    onClick: () -> Unit,
) {
    val ff = LocalInkFontFamily.current
    val isCorrect = correctLabel != null && correctLabel.firstOrNull() == label.firstOrNull()
    val marked = selected || isCorrect
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = Ink.Touch)
            .inkClickable(onClick)
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.Top
    ) {
        Box(
            Modifier
                .padding(top = 1.dp)
                .size(28.dp)
                .border(Ink.StrongLine, Ink.Ink)
                .background(if (marked) Ink.Ink else Ink.Paper),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = label,
                fontSize = InkType.Alt,
                fontWeight = FontWeight.SemiBold,
                color = if (marked) Ink.Paper else Ink.Ink,
            )
        }
        Spacer(Modifier.width(12.dp))
        InlineRichText(
            text = text,
            style = TextStyle(
                fontSize = InkType.Body,
                lineHeight = inkLh(30f),
                color = Ink.InkDeep,
                fontFamily = ff,
            ),
            modifier = Modifier.weight(1f).padding(top = 2.dp),
        )
        if (isCorrect) {
            Text("✓", fontSize = InkType.Alt, color = Ink.Ink, modifier = Modifier.padding(start = 6.dp, top = 2.dp))
        } else if (selected) {
            Text("✕", fontSize = InkType.Alt, color = Ink.Ink, modifier = Modifier.padding(start = 6.dp, top = 2.dp))
        }
    }
}

@Composable
private fun ReasonChips(selected: String?, onPick: (String) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        StudyReason.all.chunked(3).forEach { rowItems ->
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                rowItems.forEach { r ->
                    Box(
                        Modifier
                            .height(40.dp)
                            .border(Ink.Hairline, Ink.Ink)
                            .background(if (selected == r) Ink.Ink else Ink.Paper)
                            .inkClickable { onPick(r) }
                            .padding(horizontal = 14.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            r,
                            fontSize = InkType.Caption,
                            color = if (selected == r) Ink.Paper else Ink.Ink,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun CardAction(label: String, onClick: () -> Unit) {
    Box(
        Modifier
            .height(Ink.Touch)
            .inkClickable(onClick)
            .padding(end = 18.dp),
        contentAlignment = Alignment.CenterStart
    ) {
        Text(label, fontSize = InkType.Alt, color = Ink.Ink, fontWeight = FontWeight.SemiBold)
    }
}
