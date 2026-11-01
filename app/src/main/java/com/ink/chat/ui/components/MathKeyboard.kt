package com.ink.chat.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ink.chat.ui.theme.Ink
import com.ink.chat.ui.theme.InkType

/**
 * 数学快捷键盘（M6.1）。
 *
 * 六个分类：常用 / 结构 / 希腊 / 关系 / 函数 / 箭头。
 * 结构类按键插入后会把光标停在第一个 `{}` 里（`\frac{}{}` 直接接着写分子），
 * 避免「先插模板再手动挪光标」这种在墨水屏上很折磨的操作。
 *
 * 布局：每行 6 键、键高 44dp（触区 ≥ 44dp）；整块最大高度 240dp，超出内部滚动。
 */
data class MathKey(val label: String, val insert: String, val back: Int = 0)

@Composable
fun MathKeyboard(
    onInsert: (insert: String, back: Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    var group by rememberSaveable { mutableStateOf(0) }
    val groups = MathKeys.groups

    Column(
        modifier
            .fillMaxWidth()
            .background(Ink.Mist)
            .border(Ink.Hairline, Ink.Line)
            .padding(vertical = 6.dp)
    ) {
        // 分类
        Row(
            Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            groups.forEachIndexed { index, g ->
                val selected = index == group
                Box(
                    Modifier
                        .height(36.dp)
                        .border(Ink.Hairline, Ink.Ink)
                        .background(if (selected) Ink.Ink else Ink.Paper)
                        .inkClickable { group = index }
                        .padding(horizontal = 12.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = g.first,
                        fontSize = InkType.Caption,
                        color = if (selected) Ink.Paper else Ink.Ink,
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                    )
                }
            }
        }
        Spacer(Modifier.height(6.dp))

        Column(
            Modifier
                .heightIn(max = 210.dp)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            groups[group].second.chunked(6).forEach { rowKeys ->
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    rowKeys.forEach { key ->
                        KeyButton(key, Modifier.weight(1f)) { onInsert(key.insert, key.back) }
                    }
                    // 补齐最后一行，保持列宽一致
                    repeat(6 - rowKeys.size) {
                        Spacer(Modifier.weight(1f))
                    }
                }
            }
        }
    }
}

@Composable
private fun KeyButton(key: MathKey, modifier: Modifier, onClick: () -> Unit) {
    Box(
        modifier
            .height(44.dp)
            .border(Ink.Hairline, Ink.Line)
            .background(Ink.Paper)
            .inkClickable(onClick),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = key.label,
            fontSize = 15.sp,
            color = Ink.Ink,
            maxLines = 1,
            textAlign = TextAlign.Center,
        )
    }
}

/** 键位表（顺序即界面顺序） */
object MathKeys {

    private fun k(label: String, insert: String, back: Int = 0) = MathKey(label, insert, back)

    val groups: List<Pair<String, List<MathKey>>> = listOf(
        "常用" to listOf(
            k("+", "+"), k("−", "-"), k("×", "\\times "), k("÷", "\\div "),
            k("=", "="), k("≠", "\\neq "),
            k("≈", "\\approx "), k("≤", "\\leq "), k("≥", "\\geq "),
            k("±", "\\pm "), k("·", "\\cdot "), k("%", "%"),
            k("π", "\\pi "), k("∞", "\\infty "), k("°", "°"),
            k("π/2", "\\frac{\\pi}{2}"), k("Δ", "\\Delta "), k("⇒", "\\Rightarrow "),
        ),
        "结构" to listOf(
            k("a/b", "\\frac{}{}", 3),
            k("√", "\\sqrt{}", 1),
            k("ⁿ√", "\\sqrt[]{}", 3),
            k("x²", "^{}", 1),
            k("x₂", "_{}", 1),
            k("f(x)", "f(x)="),
            k("( )", "\\left(\\right)", 7),
            k("[ ]", "\\left[\\right]", 7),
            k("|x|", "\\left|\\right|", 7),
            k("Σ", "\\sum_{}^{}", 5),
            k("∫", "\\int_{}^{}", 5),
            k("lim", "\\lim_{}", 2),
            k("cases", "\\begin{cases}\n\\end{cases}", 11),
            k("方程组", "\\begin{cases}\n\\end{cases}", 11),
            k("对齐", "\\begin{aligned}\n\\end{aligned}", 13),
            k("上标线", "\\overline{}", 1),
            k("向量", "\\vec{}", 1),
            k("帽", "\\hat{}", 1),
            k("方框", "\\boxed{}", 1),
            k("组合", "\\binom{}{}", 3),
            k("矩阵", "\\begin{pmatrix}\n\\end{pmatrix}", 13),
        ),
        "希腊" to listOf(
            k("α", "\\alpha "), k("β", "\\beta "), k("γ", "\\gamma "), k("δ", "\\delta "),
            k("ε", "\\varepsilon "), k("θ", "\\theta "), k("λ", "\\lambda "), k("μ", "\\mu "),
            k("ν", "\\nu "), k("ξ", "\\xi "), k("ρ", "\\rho "), k("σ", "\\sigma "),
            k("τ", "\\tau "), k("φ", "\\varphi "), k("χ", "\\chi "), k("ψ", "\\psi "),
            k("ω", "\\omega "), k("Γ", "\\Gamma "), k("Δ", "\\Delta "), k("Θ", "\\Theta "),
            k("Λ", "\\Lambda "), k("Π", "\\Pi "), k("Σ", "\\Sigma "), k("Φ", "\\Phi "),
            k("Ψ", "\\Psi "), k("Ω", "\\Omega "),
        ),
        "关系" to listOf(
            k("∈", "\\in "), k("∉", "\\notin "), k("⊂", "\\subset "), k("⊆", "\\subseteq "),
            k("∪", "\\cup "), k("∩", "\\cap "), k("∅", "\\emptyset "), k("∀", "\\forall "),
            k("∃", "\\exists "), k("∵", "\\because "), k("∴", "\\therefore "), k("≡", "\\equiv "),
            k("∼", "\\sim "), k("∝", "\\propto "), k("∥", "\\parallel "), k("⊥", "\\perp "),
            k("∠", "\\angle "), k("△", "\\triangle "), k("≅", "\\cong "), k("≌", "\\cong "),
            k("⇒", "\\Rightarrow "), k("⇔", "\\Leftrightarrow "), k("→", "\\to "), k("↦", "\\mapsto "),
        ),
        "函数" to listOf(
            k("sin", "\\sin "), k("cos", "\\cos "), k("tan", "\\tan "), k("cot", "\\cot "),
            k("ln", "\\ln "), k("log", "\\log "), k("lg", "\\lg "), k("eˣ", "e^{}", 2),
            k("√x", "\\sqrt{}", 1), k("|x|", "\\left|\\right|", 7), k("arcsin", "\\arcsin "),
            k("arccos", "\\arccos "), k("arctan", "\\arctan "), k("exp", "\\exp "),
            k("max", "\\max "), k("min", "\\min "), k("f'", "f'(x)"), k("积分", "\\int_{}^{}", 5),
        ),
        "箭头" to listOf(
            k("→", "\\to "), k("←", "\\leftarrow "), k("↔", "\\leftrightarrow "),
            k("⇒", "\\Rightarrow "), k("⇐", "\\Leftarrow "), k("⇔", "\\Leftrightarrow "),
            k("↑", "\\uparrow "), k("↓", "\\downarrow "), k("⟺", "\\iff "),
            k("⟹", "\\implies "), k("⇀", "\\rightharpoonup "), k("↗", "\\nearrow "),
        ),
    )
}
