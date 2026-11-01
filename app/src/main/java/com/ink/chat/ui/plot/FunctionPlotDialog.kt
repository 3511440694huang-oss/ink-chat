package com.ink.chat.ui.plot

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.ink.chat.ui.components.inkClickable
import com.ink.chat.ui.theme.Ink
import com.ink.chat.ui.theme.InkType
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

/**
 * 函数图像弹窗（M6.1）。
 *
 * 屏幕中心弹出一块方形画布：网格 + 坐标轴 + 曲线 + 刻度数字。
 * 墨水屏约束：无动画、无手势缩放（用四个按钮代替）、线条 1.5dp。
 *
 * 采样策略：横向 640 点；纵向按 2%–98% 分位裁剪后再留 15% 余量，
 * 这样 `tan x` 之类的竖直渐近线不会把画面压成一条直线。
 */
@Composable
fun FunctionPlotDialog(
    label: String,
    tex: String,
    onDismiss: () -> Unit,
) {
    val fn = remember(tex) { FunctionExpr.compile(tex) }
    // 横向可视范围（缩放用）
    var span by remember(tex) { mutableStateOf(20.0) }
    var center by remember(tex) { mutableStateOf(0.0) }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Box(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp),
            contentAlignment = Alignment.Center
        ) {
            Column(
                Modifier
                    .widthIn(max = 480.dp)
                    .fillMaxWidth()
                    // 高度按屏幕 92% 收口，画布用 weight 吃掉剩余空间（小屏也不会溢出）
                    .fillMaxHeight(0.92f)
                    .background(Ink.Paper)
                    .border(Ink.FocusLine, Ink.Ink)
                    .padding(12.dp)
            ) {
                Text(
                    text = "函数图像",
                    fontSize = InkType.Caption,
                    color = Ink.InkMid,
                )
                Text(
                    text = label,
                    fontSize = InkType.Title,
                    fontWeight = FontWeight.SemiBold,
                    color = Ink.Ink,
                )
                Spacer(Modifier.height(8.dp))

                val xmin = center - span / 2
                val xmax = center + span / 2
                val data = remember(tex, xmin, xmax) { fn?.let { sample(it, xmin, xmax) } }

                if (fn == null || data == null) {
                    Box(
                        Modifier.fillMaxWidth().weight(1f).border(Ink.Hairline, Ink.Line),
                        contentAlignment = Alignment.Center
                    ) {
                        Text("这个式子没法画成 y=f(x) 的图像", fontSize = InkType.Alt, color = Ink.InkMid)
                    }
                } else {
                    PlotCanvas(data, Modifier.fillMaxWidth().weight(1f))
                }

                Spacer(Modifier.height(8.dp))
                Text(
                    text = "x ∈ [" + fmt(xmin) + ", " + fmt(xmax) + "]   " +
                        if (data != null) "y ∈ [" + fmt(data.ymin) + ", " + fmt(data.ymax) + "]" else "",
                    fontSize = InkType.Caption,
                    color = Ink.InkMid,
                )
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    PlotButton("放大") { span = (span / 1.6).coerceAtLeast(0.5) }
                    PlotButton("缩小") { span = (span * 1.6).coerceAtMost(400.0) }
                    PlotButton("←") { center -= span * 0.25 }
                    PlotButton("→") { center += span * 0.25 }
                    PlotButton("复位") { span = 20.0; center = 0.0 }
                }
                Spacer(Modifier.height(4.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    Box(
                        Modifier.inkClickable(onDismiss).padding(horizontal = 12.dp, vertical = 12.dp)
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
        Text(label, fontSize = InkType.Alt, color = Ink.Ink)
    }
}

// —— 采样 ——

private class PlotData(
    val xs: DoubleArray,
    val ys: DoubleArray,
    val ymin: Double,
    val ymax: Double,
)

private fun sample(fn: (Double) -> Double, xmin: Double, xmax: Double): PlotData? {
    val n = 640
    val xs = DoubleArray(n + 1)
    val ys = DoubleArray(n + 1)
    var finiteCount = 0
    for (i in 0..n) {
        val x = xmin + (xmax - xmin) * i / n
        xs[i] = x
        val y = runCatching { fn(x) }.getOrDefault(Double.NaN)
        ys[i] = if (y.isFinite()) y else Double.NaN
        if (ys[i].isFinite()) finiteCount++
    }
    if (finiteCount < 4) return null

    val finite = ys.filter { it.isFinite() }.sorted()
    if (finite.isEmpty()) return null
    val lo = finite[(finite.size * 0.02).toInt().coerceIn(0, finite.size - 1)]
    val hi = finite[(finite.size * 0.98).toInt().coerceIn(0, finite.size - 1)]
    var ymin = lo
    var ymax = hi
    if (!ymin.isFinite() || !ymax.isFinite()) return null
    if (ymax - ymin < 1e-6) {
        val pad = max(1.0, abs(ymax) * 0.2)
        ymin -= pad
        ymax += pad
    } else {
        val pad = (ymax - ymin) * 0.15
        ymin -= pad
        ymax += pad
    }
    return PlotData(xs, ys, ymin, ymax)
}

// —— 绘制 ——

@Composable
private fun PlotCanvas(data: PlotData, modifier: Modifier) {
    val measurer = rememberTextMeasurer()
    val paper = Ink.Paper
    val gridColor = Ink.Line
    val ink = Ink.Ink
    val mid = Ink.InkMid
    val labelStyle = TextStyle(fontSize = 10.sp, color = mid)

    Canvas(modifier.background(paper).border(Ink.Hairline, gridColor)) {
        val w = size.width
        val h = size.height
        val xmin = data.xs.first()
        val xmax = data.xs.last()
        val ymin = data.ymin
        val ymax = data.ymax
        if (xmax <= xmin || ymax <= ymin) return@Canvas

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
        if (0.0 in xmin..xmax) drawLine(ink, Offset(px(0.0), 0f), Offset(px(0.0), h), 2.4f)
        if (0.0 in ymin..ymax) drawLine(ink, Offset(0f, py(0.0)), Offset(w, py(0.0)), 2.4f)

        // 刻度数字
        val axisY = if (0.0 in ymin..ymax) py(0.0) else h - 4f
        val axisX = if (0.0 in xmin..xmax) px(0.0) else 4f
        fun drawXTicks(step: Double) {
            if (step <= 0) return
            if ((xmax - xmin) / step > 24) return
            var v = ceil(xmin / step) * step
            while (v <= xmax) {
                if (abs(v) > step / 2) {
                    val layout = measurer.measure(fmt(v), labelStyle)
                    val left = (px(v) - layout.size.width / 2f)
                        .coerceIn(0f, (w - layout.size.width).coerceAtLeast(0f))
                    val top = (axisY + 3f).coerceAtMost((h - layout.size.height).coerceAtLeast(0f))
                    drawText(layout, topLeft = Offset(left, top))
                }
                v += step
            }
        }
        fun drawYTicks(step: Double) {
            if (step <= 0) return
            if ((ymax - ymin) / step > 24) return
            var v = ceil(ymin / step) * step
            while (v <= ymax) {
                if (abs(v) > step / 2) {
                    val layout = measurer.measure(fmt(v), labelStyle)
                    val left = (axisX + 3f).coerceAtMost((w - layout.size.width).coerceAtLeast(0f))
                    val top = (py(v) - layout.size.height).coerceIn(0f, (h - layout.size.height).coerceAtLeast(0f))
                    drawText(layout, topLeft = Offset(left, top))
                }
                v += step
            }
        }
        drawXTicks(sx)
        drawYTicks(sy)

        // 曲线（遇到非有限值 / 巨大跳变就断开）
        val path = Path()
        var started = false
        val jumpLimit = (ymax - ymin) * 3
        var prevY = Double.NaN
        val pad = (ymax - ymin) * 2
        for (i in data.xs.indices) {
            val y = data.ys[i]
            if (!y.isFinite()) {
                started = false
                prevY = Double.NaN
                continue
            }
            if (started && prevY.isFinite() && abs(y - prevY) > jumpLimit) started = false
            val cx = px(data.xs[i])
            val cy = py(y.coerceIn(ymin - pad, ymax + pad))
            if (!started) {
                path.moveTo(cx, cy)
                started = true
            } else {
                path.lineTo(cx, cy)
            }
            prevY = y
        }
        drawPath(path, ink, style = Stroke(width = 3.2f))
    }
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
        a >= 1000 || a < 0.01 -> String.format("%.1e", v)
        a >= 10 -> String.format("%.0f", v)
        a >= 1 -> String.format("%.1f", v).removeSuffix(".0")
        else -> String.format("%.2f", v).removeSuffix("0").removeSuffix(".0")
    }
}
