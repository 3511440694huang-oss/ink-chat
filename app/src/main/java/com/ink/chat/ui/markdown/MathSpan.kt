package com.ink.chat.ui.markdown

/**
 * 公式 / 数学符号字符域判定与分段（M5.9）。
 *
 * 背景：本机系统字体（Serif / Monospace / CJK）与用户导入字体普遍缺少「上下标字母、
 * 组合标记、冷门数学符号」字形，相关字符渲染时会出现空方框（tofu）。修复策略：把
 * 「公式域」字符统一交给内置数学字体链 [MathFontFamily] 渲染（NotoSansMath + NotoSans，均 OFL 授权）。
 *
 * 分段要点：
 * 1) 组合标记（U+0300-036F / U+20D0-20FF）必须与基字符在同一字体内合成，因此
 *    「基字符 + 组合标记」整体划入公式域；
 * 2) 中文等非公式字符保持原字体，避免无意义的字体切换与行高度量抖动；
 * 3) 文本开头的孤立组合标记也归公式域（数学字体覆盖全部组合标记）。
 */
internal data class MathSpanSegment(val text: String, val math: Boolean)

/** 字符属于公式 / 数学符号域（交由 [MathFontFamily] 渲染） */
internal fun isMathGlyph(ch: Char): Boolean {
    val c = ch.code
    return c in 0x02B0..0x02FF ||   // 修饰字母（ʰʷˣʸ…）
        c in 0x0300..0x036F ||      // 组合变音符
        c in 0x0370..0x03FF ||      // 希腊字母
        c in 0x1D00..0x1DBF ||      // 语音扩展（ᵃᵇᶜ… 上标字母；ᵢᵣᵤᵥ）
        c in 0x2070..0x209F ||      // 上标 / 下标
        c in 0x20D0..0x20FF ||      // 组合符号（⃗ 等）
        c in 0x2100..0x214F ||      // 字母式符号（ℏℓℵ）
        c in 0x2190..0x21FF ||      // 箭头
        c in 0x2200..0x22FF ||      // 数学运算符
        c in 0x2300..0x23FF ||      // 技术符号（⌈⌉⌊⌋）
        c in 0x25A0..0x25FF ||      // 几何图形（□△◯）
        c in 0x2600..0x27BF ||      // 杂项符号 / 补充箭头（✓⟹⟶…）
        c in 0x2980..0x29FF ||      // 杂项数学符号 B（⨀⨁⨂）
        c in 0x2A00..0x2AFF ||      // 补充数学运算符
        c in 0x2C60..0x2C7F ||      // 拉丁扩展 C（ⱼ）
        c in 0x1D400..0x1D7FF       // 数学字母数字符号
}

/** 组合标记（零宽，需与基字符同字体合成） */
internal fun isCombiningMark(ch: Char): Boolean {
    val c = ch.code
    return c in 0x0300..0x036F || c in 0x20D0..0x20FF || c in 0xFE00..0xFE0F
}

/**
 * 把文本拆成 [MathSpanSegment] 序列：
 * - math=true：交由数学字体链渲染（含「基字符 + 组合标记」簇）；
 * - math=false：保持原字体。
 */
internal fun segmentMathSpans(text: String): List<MathSpanSegment> {
    if (text.isEmpty()) return emptyList()
    val out = mutableListOf<MathSpanSegment>()
    val sb = StringBuilder()
    var curMath = false

    fun flush() {
        if (sb.isNotEmpty()) {
            out += MathSpanSegment(sb.toString(), curMath)
            sb.setLength(0)
        }
    }

    var i = 0
    val n = text.length
    while (i < n) {
        val c = text[i]
        when {
            isCombiningMark(c) -> {
                // 组合标记优先于 isMathGlyph 判定（两者范围重叠：U+0300-036F / U+20D0-20FF）。
                // 组合标记必须与基字符在同一字体内合成 → 整体归公式域。
                // 若当前是「普通段」，把段尾的基字符切出来与组合标记组成公式段（前面的文本保持原样）。
                if (!curMath) {
                    if (sb.isNotEmpty()) {
                        val base = sb[sb.length - 1]
                        sb.setLength(sb.length - 1)
                        flush()
                        curMath = true
                        sb.append(base)
                    } else {
                        curMath = true
                    }
                }
                sb.append(c)
                i++
                while (i < n && isCombiningMark(text[i])) { sb.append(text[i]); i++ }
            }
            isMathGlyph(c) -> {
                if (!curMath) {
                    flush()
                    curMath = true
                }
                sb.append(c)
                i++
                while (i < n && isCombiningMark(text[i])) { sb.append(text[i]); i++ }
            }
            else -> {
                if (curMath) {
                    flush()
                    curMath = false
                }
                sb.append(c)
                i++
            }
        }
    }
    flush()
    return out
}
