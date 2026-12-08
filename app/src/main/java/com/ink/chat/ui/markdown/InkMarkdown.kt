package com.ink.chat.ui.markdown

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ink.chat.ui.components.inkClickable
import com.ink.chat.ui.plot.FunctionExpr
import com.ink.chat.ui.plot.FunctionPlotDialog
import com.ink.chat.ui.study.StudyCardParser
import com.ink.chat.ui.theme.Ink
import com.ink.chat.ui.theme.InkType
import com.ink.chat.ui.theme.LocalInkFontFamily
import com.ink.chat.ui.theme.inkLh
import kotlinx.coroutines.delay

/**
 * Markdown 正文渲染器（M5.5 C4 / C5 / C6 + 数学公式）。
 * 块级：标题 / 段落 / 列表 / 引用 / 代码块（含复制）/ 表格（等宽预排版）/ 公式块 / 分割线；
 * 行内：加粗 / 斜体 / 行内代码 / 删除线 / 链接（v1 下划线近似）/ 行内公式（Unicode 近似）。
 * 超长保护：超过 [MAX_MD_CHARS] 降级纯文本（文件内容等场景防卡顿）。
 */
private const val MAX_MD_CHARS = 40000

/**
 * Markdown 正文渲染入口。
 *
 * M6.0：新增 [studyActions]。传入非 null 时先做「学习卡片」识别——
 * 模型按学堂协议输出的题目会渲染成题卡（题干 / 选项 / 解析 / 收录错题本），
 * 其余文本仍按普通 Markdown 渲染；不传则完全走旧行为（思考链、历史消息等保持原样）。
 */
@Composable
fun InkMarkdown(
    text: String,
    modifier: Modifier = Modifier,
    color: Color = Ink.Ink,
    studyActions: com.ink.chat.ui.study.StudyCardActions? = null,
) {
    if (text.length > MAX_MD_CHARS) {
        Text(
            text = text,
            modifier = modifier,
            fontSize = InkType.Body,
            lineHeight = inkLh(30f),
            color = color,
        )
        return
    }
    val segments = remember(text, studyActions != null) {
        if (studyActions == null) {
            listOf(StudyCardParser.Segment.Prose(text))
        } else {
            StudyCardParser.segments(text).ifEmpty { listOf(StudyCardParser.Segment.Prose(text)) }
        }
    }
    if (segments.none { it is StudyCardParser.Segment.Card }) {
        MarkdownBody(text, modifier, color)
        return
    }
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        segments.forEach { seg ->
            when (seg) {
                is StudyCardParser.Segment.Prose ->
                    if (seg.markdown.isNotBlank()) MarkdownBody(seg.markdown, Modifier.fillMaxWidth(), color)
                is StudyCardParser.Segment.Card ->
                    com.ink.chat.ui.study.StudyCardView(
                        card = seg.card,
                        actions = studyActions!!,
                        color = color,
                    )
            }
        }
    }
}

/** 纯 Markdown 块级渲染（不含题卡识别；题卡内部用它渲染题干 / 解析，避免递归） */
@Composable
internal fun MarkdownBody(
    text: String,
    modifier: Modifier = Modifier,
    color: Color = Ink.Ink,
) {
    val blocks = remember(text) { MdParser.parse(text) }
    Row(modifier.fillMaxWidth()) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            blocks.forEach { b ->
                when (b) {
                    is MdBlock.Heading -> HeadingBlock(b, color)
                    is MdBlock.Paragraph -> ParagraphBlock(b, color)
                    is MdBlock.Item -> ItemBlock(b, color)
                    is MdBlock.Quote -> QuoteBlock(b)
                    is MdBlock.CodeBlock -> CodeBlockView(b)
                    is MdBlock.Table -> TableView(b)
                    is MdBlock.MathBlock -> MathBlockView(b, color)
                    MdBlock.Divider -> DividerView()
                }
            }
        }
    }
}

/** 单行富文本（行内公式 / 粗体 / 代码），供题卡选项、词汇行等轻量场景复用 */
@Composable
internal fun InlineRichText(
    text: String,
    style: TextStyle,
    modifier: Modifier = Modifier,
) {
    InlineText(
        spans = remember(text) { MdParser.parseInline(text) },
        style = style,
        modifier = modifier,
    )
}

// —— 块级渲染 ——

@Composable
private fun HeadingBlock(b: MdBlock.Heading, color: Color) {
    val ff = LocalInkFontFamily.current
    val (size, top) = when (b.level) {
        1 -> 22f to 8.dp
        2 -> 20f to 6.dp
        3 -> 19f to 4.dp
        else -> 17f to 2.dp
    }
    Column(Modifier.padding(top = top)) {
        InlineText(
            spans = b.spans,
            style = TextStyle(
                fontSize = size.sp,
                lineHeight = inkLh(size * 1.45f),
                fontWeight = FontWeight.SemiBold,
                color = color,
                fontFamily = ff,
            ),
        )
        // 一级 / 二级标题下细线（M5.7 排版优化：强化层级，书页感）
        if (b.level <= 2) {
            Spacer(Modifier.height(5.dp))
            Box(Modifier.fillMaxWidth().height(Ink.Hairline).background(Ink.Line))
        }
    }
}

@Composable
private fun ParagraphBlock(b: MdBlock.Paragraph, color: Color) {
    val ff = LocalInkFontFamily.current
    InlineText(
        spans = b.spans,
        style = TextStyle(
            fontSize = InkType.Body,
            lineHeight = inkLh(30f),
            color = color,
            fontFamily = ff,
        ),
    )
}

@Composable
private fun ItemBlock(b: MdBlock.Item, color: Color) {
    val ff = LocalInkFontFamily.current
    Row(
        Modifier
            .fillMaxWidth()
            .padding(start = (12 + b.depth * 16).dp),
        verticalAlignment = Alignment.Top,
    ) {
        Text(
            text = b.marker,
            modifier = Modifier.padding(end = 8.dp, top = 1.dp),
            fontSize = InkType.Alt,
            color = Ink.InkMid,
        )
        InlineText(
            spans = b.spans,
            modifier = Modifier.weight(1f),
            style = TextStyle(
                fontSize = InkType.Body,
                lineHeight = inkLh(28f),
                color = color,
                fontFamily = ff,
            ),
        )
    }
}

@Composable
private fun QuoteBlock(b: MdBlock.Quote) {
    val ff = LocalInkFontFamily.current
    Row(
        Modifier
            .fillMaxWidth()
            .height(IntrinsicSize.Min)
    ) {
        Box(Modifier.width(Ink.FocusLine).fillMaxHeight().background(Ink.InkMid))
        Spacer(Modifier.width(Ink.PadLine))
        Column(Modifier.weight(1f)) {
            b.lines.forEach { line ->
                if (line.isEmpty()) {
                    Spacer(Modifier.height(6.dp))
                } else {
                    InlineText(
                        spans = line,
                        style = TextStyle(
                            fontSize = InkType.Alt,
                            lineHeight = inkLh(26f),
                            color = Ink.InkDeep,
                            fontFamily = ff,
                        ),
                    )
                }
            }
        }
    }
}

@Composable
private fun DividerView() {
    Box(
        Modifier
            .fillMaxWidth()
            .padding(vertical = 6.dp)
            .height(Ink.Hairline)
            .background(Ink.Line)
    )
}

@Composable
private fun CodeBlockView(b: MdBlock.CodeBlock) {
    Column(
        Modifier
            .fillMaxWidth()
            .border(Ink.Hairline, Ink.Line)
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .background(Ink.Mist)
                .padding(start = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = b.lang.ifEmpty { "code" },
                modifier = Modifier.weight(1f),
                fontSize = InkType.Caption,
                color = Ink.InkMid,
            )
            CodeCopyButton(b.code)
        }
        Box(
            Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(10.dp)
        ) {
            Text(
                text = b.code,
                fontFamily = FontFamily.Monospace,
                fontSize = 13.sp,
                lineHeight = inkLh(20f),
                color = Ink.Ink,
            )
        }
    }
}

/** 代码块「复制」文字按钮（C5）：点击 → 剪贴板；短暂回显「已复制」 */
@Composable
private fun CodeCopyButton(code: String) {
    val clipboard = LocalClipboardManager.current
    var copied by remember { mutableStateOf(false) }
    LaunchedEffect(copied) {
        if (copied) {
            delay(1500)
            copied = false
        }
    }
    Box(
        Modifier
            .height(36.dp)
            .inkClickable {
                clipboard.setText(AnnotatedString(code))
                copied = true
            }
            .padding(horizontal = 12.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = if (copied) "已复制" else "复制",
            fontSize = InkType.Caption,
            color = if (copied) Ink.InkMid else Ink.Ink,
        )
    }
}

@Composable
private fun TableView(b: MdBlock.Table) {
    val text = remember(b) { formatTable(b) }
    // M5.9：公式域字符（上下标 / 数学符号等）改用数学字体链渲染（系统 Monospace 链缺字形 → 空方框）
    val annotated = remember(text) {
        AnnotatedString.Builder().apply { appendWithMathFonts(text, SpanStyle()) }.toAnnotatedString()
    }
    Box(
        Modifier
            .fillMaxWidth()
            .border(Ink.Hairline, Ink.Line)
    ) {
        Box(
            Modifier
                .horizontalScroll(rememberScrollState())
                .padding(10.dp)
        ) {
            Text(
                text = annotated,
                fontFamily = FontFamily.Monospace,
                fontSize = 13.sp,
                lineHeight = inkLh(20f),
                color = Ink.Ink,
            )
        }
    }
}

/** 表格 → 等宽预排版文本（CJK 记 2 宽度；单元格内公式 → Unicode 近似，M5.8） */
internal fun formatTable(t: MdBlock.Table): String {
    val rows = (listOf(t.header) + t.rows).map { r -> r.map { cell -> cellToDisplayText(cell) } }
    val cols = rows.maxOfOrNull { it.size } ?: 0
    if (cols == 0) return ""
    val widths = IntArray(cols)
    rows.forEach { r ->
        r.forEachIndexed { i, cell -> if (i < cols) widths[i] = maxOf(widths[i], cellWidth(cell)) }
    }
    fun fmt(r: List<String>): String = (0 until cols).joinToString(" | ") { i ->
        val cell = r.getOrNull(i) ?: ""
        cell + " ".repeat((widths[i] - cellWidth(cell)).coerceAtLeast(0))
    }
    val sb = StringBuilder()
    sb.append(fmt(rows[0])).append('\n')
    sb.append(widths.joinToString("-+-") { "-".repeat(it) }).append('\n')
    rows.drop(1).forEach { sb.append(fmt(it)).append('\n') }
    return sb.toString().trimEnd('\n')
}

/** 单元格显示文本（M5.8）：行内公式 → Unicode 近似；粗体 / 链接等标记在等宽文本中丢弃 */
internal fun cellToDisplayText(cell: String): String =
    MdParser.parseInline(cell).joinToString("") { s ->
        when (s) {
            is MdInline.Text -> s.text
            is MdInline.Code -> s.text
            is MdInline.Link -> s.text
            is MdInline.Math -> TexUnicode.toUnicode(s.tex)
        }
    }

internal fun cellWidth(s: String): Int {
    var w = 0
    for (ch in s) {
        val code = ch.code
        w += when {
            code in 0x0300..0x036F -> 0 // 组合变音符（零宽）
            code in 0x20D0..0x20FF -> 0 // 组合符号
            code in 0xFE00..0xFE0F -> 0 // 变体选择符
            code > 0x2E7F && code != 0x3000 && (code < 0xFF00 || code > 0xFF60) -> 2
            code in 0x1100..0x115F -> 2
            code in 0xAC00..0xD7A3 -> 2
            else -> 1
        }
    }
    return w
}

@Composable
private fun MathBlockView(b: MdBlock.MathBlock, color: Color) {
    val density = LocalDensity.current
    val measurer = rememberTextMeasurer()
    val box = remember(b.tex, color, density) {
        TexRender.measure(b.tex, 19f, measurer, color, density)
    }
    if (box == null) {
        // 解析失败：退到 Unicode 近似（M6.0——旧版直接吐 TeX 原文，屏幕上一片 \frac）
        Text(
            text = remember(b.tex) { TexUnicode.toUnicode(b.tex) },
            fontFamily = MathFontFamily,
            fontSize = InkType.Alt,
            lineHeight = inkLh(26f),
            color = Ink.InkMid,
        )
        return
    }
    // 能不能画成 y=f(x)：能画时在公式下方给一行显式「⊞ 看图像」。
    // 0.9.4 只在右上角留 12sp ⊞（Ink.Line 1.98:1），用户反馈「没有函数查看的按钮」——太暗且无文字。
    // 0.9.5 改为 13sp InkMid 小字 + 48dp 触区；公式本身不再整块可点：
    // ① 免得一大块区域抢走「点消息选中」的点击（审计 P1-7）；② 不再给公式区叠 48dp 最小高度，省纵向空间。
    val analysis = remember(b.tex) { FunctionExpr.analyze(b.tex) }
    val plottable = analysis != null
    var showPlot by remember(b.tex) { mutableStateOf(false) }

    Column(
        Modifier
            .fillMaxWidth()
            .padding(vertical = 2.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        // 公式区：保持可横向滚动、居中；不整块可点（点击交给下方入口行）。
        Box(
            Modifier
                .fillMaxWidth(),
            contentAlignment = Alignment.Center
        ) {
            Box(Modifier.horizontalScroll(rememberScrollState())) {
                Canvas(
                    Modifier
                        .padding(vertical = 4.dp)
                        .size(
                            width = with(density) { box.width.toDp() },
                            height = with(density) { box.height.toDp() },
                        )
                ) {
                    drawTexBox(box)
                }
            }
        }
        // 显式入口：放在 horizontalScroll 外面，避免抢横向手势；整行（含左侧空白）都可点。
        if (plottable) {
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(Ink.Touch)
                    .inkClickable { showPlot = true },
                contentAlignment = Alignment.CenterEnd
            ) {
                Text(
                    text = "⊞ 看图像",
                    fontSize = InkType.Caption,
                    color = Ink.InkMid,
                )
            }
        }
    }

    if (showPlot) {
        val label = if (b.tex.contains('=')) b.tex.trim() else "y = " + b.tex.trim()
        FunctionPlotDialog(label = label, tex = b.tex, onDismiss = { showPlot = false })
    }
}

// —— 行内渲染（文本 + 公式 Unicode 精排） ——
// 注：当前 Compose 1.6 无 InlineContent API（1.7+ 提供）；
// 行内公式以 Unicode 上下标/数学符号近似呈现，块级公式走 TexRender 完整排版。

@Composable
private fun InlineText(
    spans: List<MdInline>,
    style: TextStyle,
    modifier: Modifier = Modifier,
) {
    val inkColor = Ink.Ink
    val codeBg = Ink.Mist
    val codeFg = Ink.InkDeep
    val linkColor = Ink.InkDeep

    val built = remember(spans, style, inkColor, codeBg, codeFg, linkColor) {
        val sb = AnnotatedString.Builder()
        spans.forEach { s ->
            when (s) {
                is MdInline.Text -> {
                    var st = SpanStyle()
                    if (s.bold) st = st.copy(fontWeight = FontWeight.SemiBold)
                    if (s.italic) st = st.copy(fontStyle = FontStyle.Italic)
                    if (s.strike) st = st.copy(textDecoration = TextDecoration.LineThrough)
                    // M5.9：公式域字符（上下标 / 数学符号等）换用数学字体渲染（防空方框）
                    sb.appendWithMathFonts(s.text, st)
                }
                is MdInline.Code -> {
                    sb.withStyle(
                        SpanStyle(
                            fontFamily = FontFamily.Monospace,
                            background = codeBg,
                            color = codeFg,
                        )
                    ) { append(s.text) }
                }
                is MdInline.Link -> {
                    // v1：下划线+深色呈现（链接点击打开留待后续评估）
                    sb.withStyle(
                        SpanStyle(color = linkColor, textDecoration = TextDecoration.Underline)
                    ) { append(s.text) }
                }
                is MdInline.Math -> {
                    // M5.9：数学字体链（原 Serif 链缺上下标 / 组合字形 → 空方框）
                    sb.withStyle(SpanStyle(fontFamily = MathFontFamily)) {
                        append(TexUnicode.toUnicode(s.tex))
                    }
                }
            }
        }
        sb.toAnnotatedString()
    }

    Text(
        text = built,
        modifier = modifier,
        style = style,
    )
}