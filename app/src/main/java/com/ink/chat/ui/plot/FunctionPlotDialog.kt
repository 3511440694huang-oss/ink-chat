package com.ink.chat.ui.plot

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.ink.chat.ui.components.inkClickable
import com.ink.chat.ui.markdown.TexUnicode
import com.ink.chat.ui.theme.Ink
import com.ink.chat.ui.theme.InkType
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.pow

/**
 * 函数图像弹窗（M6.1；0.9.4 重做视野与多函数切换）。
 *
 * 交互（墨水屏：零动画、无手势缩放，全部走按钮）：
 * - 同一消息里有多条可绘图函数时，顶部出现 `1 2 3…` 编号与「叠加」开关；
 * - `放大/缩小/←/→` 调整横轴窗口，`拟合` 回到该函数的建议视野并重算纵轴；
 * - 纵轴始终按当前横轴窗口内的样本自动收口（2%–98% 分位 + 15% 余量），
 *   `tan x` 这类有竖直渐近线的函数不会被压成一条直线；
 * - 解析失败不再给「空白画布」，直接说明「这个式子没法画成 y=f(x) 的图像」。
 * - 0.9.5：级数（`\sum`）可画；无穷/超长求和是截断近似，标题下方 11sp 灰字给出 [FunctionExpr.Analysis.approxNote]。
 *
 * 采样：横向 720 点；非有限值 / 巨大跳变处断开（分段、渐近线不连线）。
 */
@Composable
fun FunctionPlotDialog(
    label: String,
    tex: String,
    onDismiss: () -> Unit,
    /** 同一消息内的全部候选（可选；为空时只画当前这一条） */
    series: List<FunctionFinder.Found> = emptyList(),
    /** 打开时高亮的候选下标 */
    initialIndex: Int = 0,
) {
    val all = remember(series) {
        if (series.isEmpty()) listOf(FunctionFinder.Found(label, tex)) else series
    }
    var index by remember(series, initialIndex) {
        mutableStateOf(initialIndex.coerceIn(0, (all.size - 1).coerceAtLeast(0)))
    }
    var overlay by remember { mutableStateOf(false) }

    val current = all.getOrNull(index) ?: FunctionFinder.Found(label, tex)
    val analysis = remember(current.tex) { FunctionExpr.analyze(current.tex) }

    // 横轴窗口（span 用变焦比例记录，切换函数时按建议视野复位）
    var center by remember(current.tex) { mutableStateOf<Double?>(null) }
    var span by remember(current.tex) { mutableStateOf<Double?>(null) }
    val baseLo = analysis?.suggestLo ?: -10.0
    val baseHi = analysis?.suggestHi ?: 10.0
    val curSpan = span ?: (baseHi - baseLo).coerceAtLeast(0.5)
    val curCenter = center ?: ((baseLo + baseHi) / 2)
    val xmin = curCenter - curSpan / 2
    val xmax = curCenter + curSpan / 2

    // 叠加模式下的曲线集合
    val curves = remember(all, index, overlay) {
        if (!overlay) listOf(current) else all
    }
    val plotted = remember(curves) {
        curves.mapNotNull { f ->
            FunctionExpr.analyze(f.tex)?.let { Triple(f.label, it, f) }
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Box(
            Modifier.fillMaxWidth().padding(horizontal = 12.dp),
            contentAlignment = Alignment.Center
        ) {
            Column(
                Modifier
                    .widthIn(max = 520.dp)
                    .fillMaxWidth()
                    .fillMaxHeight(0.92f)
                    .background(Ink.Paper)
                    .border(Ink.FocusLine, Ink.Ink)
                    .padding(12.dp)
            ) {
                Text("函数图像", fontSize = InkType.Caption, color = Ink.InkMid)
                Text(
                    text = prettyLabel(current.label),
                    fontSize = InkType.Title,
                    fontWeight = FontWeight.SemiBold,
                    color = Ink.Ink,
                    maxLines = 2
                )
                // 级数近似说明（0.9.5）：无穷级数按固定项数截断、超长有限和也会截断——
                // 画的不是精确值时必须说清楚，否则用户会当成真值看。没有说明时不占位。
                val approxNote = analysis?.approxNote
                if (approxNote != null) {
                    Text(
                        text = approxNote,
                        fontSize = 11.sp,
                        color = Ink.InkMid,
                        maxLines = 2
                    )
                }
                Spacer(Modifier.height(6.dp))

                // —— 多函数切换（只有一条时不占位）——
                if (all.size > 1) {
                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        all.forEachIndexed { i, f ->
                            val on = if (overlay) false else i == index
                            Box(
                                Modifier
                                    .height(Ink.Touch)
                                    .widthIn(min = 40.dp)
                                    .padding(end = 4.dp)
                                    .border(if (on) Ink.StrongLine else Ink.Hairline, if (on) Ink.Ink else Ink.Line)
                                    .inkClickable(enabled = !overlay) {
                                        if (!overlay) {
                                            index = i
                                            center = null
                                            span = null
                                        }
                                    },
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = (i + 1).toString(),
                                    fontSize = InkType.Alt,
                                    color = if (on) Ink.Ink else Ink.InkMid,
                                    fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal
                                )
                            }
                        }
                        Spacer(Modifier.weight(1f))
                        Box(
                            Modifier
                                .height(Ink.Touch)
                                .border(if (overlay) Ink.StrongLine else Ink.Hairline, if (overlay) Ink.Ink else Ink.Line)
                                .inkClickable { overlay = !overlay }
                                .padding(horizontal = 12.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                "叠加",
                                fontSize = InkType.Caption,
                                color = if (overlay) Ink.Ink else Ink.InkMid,
                                fontWeight = if (overlay) FontWeight.SemiBold else FontWeight.Normal
                            )
                        }
                    }
                }

                if (analysis == null) {
                    Box(
                        Modifier.fillMaxWidth().weight(1f).border(Ink.Hairline, Ink.Line),
                        contentAlignment = Alignment.Center
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text("这个式子没法画成 y=f(x) 的图像", fontSize = InkType.Alt, color = Ink.InkMid)
                            Spacer(Modifier.height(4.dp))
                            Text("只支持一元显函数；方程、分段函数、积分、连乘、极限与三层以上求和不画。", fontSize = InkType.Caption, color = Ink.InkMid)
                        }
                    }
                } else {
                    val yRange = remember(curves, xmin, xmax) {
                        fitYRange(plotted.map { it.second.fn }, xmin, xmax)
                    }
                    PlotCanvas(
                        curves = plotted,
                        xmin = xmin,
                        xmax = xmax,
                        yRange = yRange,
                        modifier = Modifier.fillMaxWidth().weight(1f)
                    )
                }

                Spacer(Modifier.height(6.dp))
                Text(
                    text = axisText(xmin, xmax, analysis),
                    fontSize = InkType.Caption,
                    color = Ink.InkMid,
                    maxLines = 2
                )
                if (analysis != null && all.size > 1 && !overlay) {
                    Text(
                        text = "共 ${all.size} 条可绘图函数，点编号切换或「叠加」对比。",
                        fontSize = InkType.Caption,
                        color = Ink.InkMid
                    )
                }
                Spacer(Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    PlotButton("放大") {
                        span = (curSpan / 1.6).coerceAtLeast(1e-3)
                        center = curCenter
                    }
                    PlotButton("缩小") {
                        span = (curSpan * 1.6).coerceAtMost(4000.0)
                        center = curCenter
                    }
                    PlotButton("←") {
                        center = curCenter - curSpan * 0.25
                        span = curSpan
                    }
                    PlotButton("→") {
                        center = curCenter + curSpan * 0.25
                        span = curSpan
                    }
                    PlotButton("拟合") {
                        val a = analysis
                        if (a != null) {
                            center = (a.suggestLo + a.suggestHi) / 2
                            span = (a.suggestHi - a.suggestLo).coerceAtLeast(0.5)
                        } else {
                            center = 0.0
                            span = 20.0
                        }
                    }
                }
                Spacer(Modifier.height(2.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    Box(
                        Modifier.inkClickable(onDismiss).height(Ink.Touch).padding(horizontal = 12.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text("关闭", fontSize = InkType.Alt, color = Ink.Ink, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }
    }
}

@Composable
private fun PlotButton(label: String, onClick: () -> Unit) {
    Box(
        Modifier
            .height(Ink.Touch)
            .border(Ink.StrongLine, Ink.Ink)
            .inkClickable(onClick)
            .padding(horizontal = 10.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(label, fontSize = InkType.Caption, color = Ink.Ink, maxLines = 1)
    }
}

// —— 视野计算 ——

/**
 * 按当前横轴窗口自动收口纵轴：取所有可见样本的 2%–98% 分位再留 15% 余量。
 * 这样 `tan x`、`1/x` 的竖直渐近线不会把画面压扁；无样本时退到 [-1,1]。
 */
private fun fitYRange(fns: List<(Double) -> Double>, xmin: Double, xmax: Double): Pair<Double, Double>? {
    if (fns.isEmpty()) return null
    val n = 480
    val samples = ArrayList<Double>(n * fns.size)
    for (f in fns) {
        for (i in 0..n) {
            val x = xmin + (xmax - xmin) * i / n
            val y = runCatching { f(x) }.getOrNull() ?: continue
            if (y.isFinite()) samples += y
        }
    }
    if (samples.size < 4) return null
    samples.sort()
    val lo = samples[(samples.size * 0.02).toInt().coerceIn(0, samples.size - 1)]
    val hi = samples[(samples.size * 0.98).toInt().coerceIn(0, samples.size - 1)]
    var ymin = lo
    var ymax = hi
    if (!ymin.isFinite() || !ymax.isFinite()) return null
    // 0.9.6：2%–98% 截尾是为了压住 tan/1x 这类渐近线，但有界函数（Takagi、平滑隆起、
    // 分段常值）真正的极值会被裁掉，曲线贴着边框被拉直。极值跨度与截尾跨度同量级时并入真实极值。
    val trueMin = samples.first()
    val trueMax = samples.last()
    if (trueMax - trueMin <= (hi - lo) * 4.0 + 1e-9) {
        ymin = trueMin
        ymax = trueMax
    }
    if (ymax - ymin < 1e-9) {
        val pad = max(1.0, abs(ymax) * 0.2)
        ymin -= pad
        ymax += pad
    } else {
        val pad = (ymax - ymin) * 0.15
        ymin -= pad
        ymax += pad
    }
    return ymin to ymax
}

private fun axisText(xmin: Double, xmax: Double, a: FunctionExpr.Analysis?): String {
    val sb = StringBuilder()
    sb.append("x ∈ [").append(fmt(xmin)).append(", ").append(fmt(xmax)).append(']')
    val d = a?.domain
    if (d != null && d.finite && d.hi > d.lo) {
        sb.append("   定义域 ")
            .append(if (d.loOpen) '(' else '[')
            .append(fmt(d.lo)).append(", ").append(fmt(d.hi))
            .append(if (d.hiOpen) ')' else ']')
    }
    return sb.toString()
}

// —— 绘制 ——

@Composable
private fun PlotCanvas(
    curves: List<Triple<String, FunctionExpr.Analysis, FunctionFinder.Found>>,
    xmin: Double,
    xmax: Double,
    yRange: Pair<Double, Double>?,
    modifier: Modifier,
) {
    val measurer = rememberTextMeasurer()
    val paper = Ink.Paper
    val gridColor = Ink.Line
    val ink = Ink.Ink
    val mid = Ink.InkMid
    val labelStyle = TextStyle(fontSize = 10.sp, color = mid)

    Canvas(modifier.background(paper).border(Ink.Hairline, gridColor)) {
        val w = size.width
        val h = size.height
        if (w <= 0f || h <= 0f || xmax <= xmin) return@Canvas
        val (ymin, ymax) = yRange ?: (-1.0 to 1.0)
        if (ymax <= ymin) return@Canvas

        val px = { x: Double -> ((x - xmin) / (xmax - xmin) * w).toFloat() }
        val py = { y: Double -> (h - (y - ymin) / (ymax - ymin) * h).toFloat() }

        val sx = niceStep(xmax - xmin)
        val sy = niceStep(ymax - ymin)

        // 网格
        var gx = ceil(xmin / sx) * sx
        while (gx <= xmax) {
            drawLine(gridColor, Offset(px(gx), 0f), Offset(px(gx), h), 1f)
            gx += sx
        }
        var gy = ceil(ymin / sy) * sy
        while (gy <= ymax) {
            drawLine(gridColor, Offset(0f, py(gy)), Offset(w, py(gy)), 1f)
            gy += sy
        }

        // 坐标轴
        if (0.0 in xmin..xmax) drawLine(ink, Offset(px(0.0), 0f), Offset(px(0.0), h), 2.2f)
        if (0.0 in ymin..ymax) drawLine(ink, Offset(0f, py(0.0)), Offset(w, py(0.0)), 2.2f)

        // 刻度数字（太密就自动跳过）
        val axisY = if (0.0 in ymin..ymax) py(0.0) else h - 4f
        val axisX = if (0.0 in xmin..xmax) px(0.0) else 4f
        val maxLabels = 12
        val stepCount = ((xmax - xmin) / sx).toInt()
        val skipX = if (stepCount > maxLabels) (stepCount + maxLabels - 1) / maxLabels else 1
        var xTick = 0
        var vx = ceil(xmin / sx) * sx
        while (vx <= xmax) {
            if (abs(vx) > sx / 2 && xTick % skipX == 0) {
                val layout = measurer.measure(fmt(vx), labelStyle)
                val left = (px(vx) - layout.size.width / 2f)
                    .coerceIn(0f, (w - layout.size.width).coerceAtLeast(0f))
                val top = (axisY + 3f).coerceAtMost((h - layout.size.height).coerceAtLeast(0f))
                drawText(layout, topLeft = Offset(left, top))
            }
            vx += sx
            xTick++
        }
        val yStepCount = ((ymax - ymin) / sy).toInt()
        val skipY = if (yStepCount > maxLabels) (yStepCount + maxLabels - 1) / maxLabels else 1
        var yTick = 0
        var vy = ceil(ymin / sy) * sy
        while (vy <= ymax) {
            if (abs(vy) > sy / 2 && yTick % skipY == 0) {
                val layout = measurer.measure(fmt(vy), labelStyle)
                val left = (axisX + 3f).coerceAtMost((w - layout.size.width).coerceAtLeast(0f))
                val top = (py(vy) - layout.size.height)
                    .coerceIn(0f, (h - layout.size.height).coerceAtLeast(0f))
                drawText(layout, topLeft = Offset(left, top))
            }
            vy += sy
            yTick++
        }

        // 曲线：裁剪在画布内；非有限值 / 巨跳断开
        clipRect {
            val n = 720
            val jumpLimit = max((ymax - ymin) * 1.5, 1e-9)
            curves.forEachIndexed { idx, (_, analysis, _) ->
                val fn = analysis.fn
                val path = Path()
                var started = false
                var prevY = Double.NaN
                val domain = analysis.domain
                val dash = when (idx) {
                    0 -> null
                    1 -> PathEffect.dashPathEffect(floatArrayOf(10f, 6f))
                    2 -> PathEffect.dashPathEffect(floatArrayOf(3f, 5f))
                    3 -> PathEffect.dashPathEffect(floatArrayOf(14f, 5f, 3f, 5f))
                    else -> PathEffect.dashPathEffect(floatArrayOf(2f, 4f))
                }
                for (i in 0..n) {
                    val x = xmin + (xmax - xmin) * i / n
                    if (domain != null && !domain.contains(x)) {
                        started = false
                        prevY = Double.NaN
                        continue
                    }
                    val y = runCatching { fn(x) }.getOrNull() ?: Double.NaN
                    if (!y.isFinite() || abs(y) > 1e7) {
                        started = false
                        prevY = Double.NaN
                        continue
                    }
                    if (started && prevY.isFinite() && abs(y - prevY) > jumpLimit) started = false
                    val cx = px(x)
                    val cy = py(y)
                    if (!started) {
                        path.moveTo(cx, cy)
                        started = true
                    } else {
                        path.lineTo(cx, cy)
                    }
                    prevY = y
                }
                drawPath(path, ink, style = Stroke(width = if (idx == 0) 3.2f else 2.2f, pathEffect = dash))
            }
        }
    }
}

/**
 * 弹窗标题用的函数标签（0.9.5）：LaTeX 走 [TexUnicode] 转 Unicode 近似，
 * 否则级数公式会把 `\sum_{n=0}^{\infty}\left(\frac12\right)…` 原文吐在标题上；
 * 过长再截断，避免两行标题把弹窗顶满。
 */
private fun prettyLabel(label: String): String {
    val raw = if (label.contains('\\')) {
        runCatching { TexUnicode.toUnicode(label) }.getOrDefault(label)
    } else {
        label
    }
    val t = raw.trim().replace("\\", "")
    return if (t.length > 56) t.take(56) + "…" else t
}

/** 1 / 2 / 5 × 10^k 中的「好看刻度」 */
private fun niceStep(range: Double): Double {
    if (range <= 0 || !range.isFinite()) return 1.0
    val raw = range / 8.0
    val mag = 10.0.pow(floor(log10(raw)))
    val norm = raw / mag
    val mult = when {
        norm < 1.5 -> 1.0
        norm < 3.5 -> 2.0
        norm < 7.5 -> 5.0
        else -> 10.0
    }
    return mult * mag
}

private fun fmt(v: Double): String {
    if (abs(v) < 1e-9) return "0"
    val a = abs(v)
    return when {
        a >= 1e5 || a < 1e-3 -> String.format("%.1e", v)
        a >= 1000 -> String.format("%.0f", v)
        a >= 10 -> String.format("%.1f", v).removeSuffix(".0")
        a >= 1 -> String.format("%.2f", v).removeSuffix("0").removeSuffix(".")
        else -> String.format("%.3f", v).removeSuffix("0").removeSuffix(".")
    }
}
