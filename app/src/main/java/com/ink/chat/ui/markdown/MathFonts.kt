package com.ink.chat.ui.markdown

import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.withStyle
import com.ink.chat.R

/**
 * 公式 / 特殊符号专用字体链（M5.9）。
 *
 * 组成（顺序 = 查找优先级）：
 * 1) NotoSansMath：数学运算符 / 箭头 / 组合标记 / 大运算符 / ℏℓℵ⌊⌋⟨⟩⨁⟹ 等；
 * 2) NotoSans：上标 / 下标（U+2070-209C）/ 上标拉丁字母（U+1D43-1D6A）/ ⱼ / ²³¹ 等；
 * 3) 其余字符自动回退系统字体（中文等）。
 *
 * 背景：系统 Serif / Monospace / 用户导入字体缺少上述字形时会出现空方框（tofu），
 * 本字体链为公式域提供完备的离线字形保障（两字体均 OFL 授权，许可文本见 assets/licenses/）。
 */
internal val MathFontFamily: FontFamily = FontFamily(
    Font(R.font.noto_sans_math),
    Font(R.font.noto_sans),
)

/** 把 [text] 中「公式域」片段以 [MathFontFamily] 追加到构建器（配合 [segmentMathSpans]）。 */
internal fun AnnotatedString.Builder.appendWithMathFonts(text: String, base: SpanStyle) {
    segmentMathSpans(text).forEach { seg ->
        if (seg.math) {
            withStyle(base.copy(fontFamily = MathFontFamily)) { append(seg.text) }
        } else {
            withStyle(base) { append(seg.text) }
        }
    }
}