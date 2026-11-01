package com.ink.chat.ui.markdown

/**
 * 「裸 LaTeX」修补（M6.0）。
 *
 * 问题：模型经常忘记写 `$…$` 数学定界符，直接在正文里输出 `\alpha`、`\beta`、
 * `\frac{1}{2}`、`x\in\mathbb{R}`。旧版只认「带定界符」的公式，于是这些命令
 * 原样落在屏幕上——这就是「总有漏网之鱼」最主要的来源。
 *
 * 做法：扫描正文里的 `\命令`，**只有命令名在白名单里**才认定成公式片段，
 * 然后连同它的参数（`{…}` / `^` / `_` / `\text{…}`）一起交给 [TexUnicode] 转换。
 *
 * 安全性：
 * - 白名单机制保证普通文本（如 Windows 路径 `C:\Users`、转义反引号）不会被误伤；
 * - 参数扫描有步数上限，异常输入不会死循环；
 * - 只做「识别」，不做文本替换——调用方决定如何渲染。
 */
internal object TexBare {

    /** 需要按命令处理的非符号命令（不在 [TexSymbols.map] 里，但同样常见于正文） */
    private val STRUCTURAL: Set<String> = setOf(
        "frac", "dfrac", "tfrac", "cfrac", "sqrt", "binom",
        "left", "right", "begin", "end", "ce", "pu", "tag", "eqref",
        "overline", "underline", "hat", "widehat", "vec", "overrightarrow",
        "tilde", "widetilde", "dot", "ddot", "bar", "acute", "grave",
        "boxed", "overset", "underset", "stackrel", "underbrace", "overbrace",
        "xrightarrow", "xleftarrow", "xleftrightarrow", "quad", "qquad",
        "displaystyle", "limits", "nolimits", "sum", "prod", "int",
        "color", "textcolor", "hspace", "phantom",
        "pmod", "bmod", "abs", "norm", "underline", "xlongequal",
        "smash", "substack", "mathclap",
    )

    /** 命令名是否可识别（白名单） */
    fun isKnown(name: String): Boolean =
        name in STRUCTURAL ||
            TexSymbols.map.containsKey(name) ||
            name in TexSymbols.textCommands ||
            name in TexSymbols.styleCommands ||
            name in TexSymbols.droppedCommands ||
            name in TexSymbols.oldStyleDeclarations ||
            name in TexSymbols.spacing

    /**
     * 从 [start]（必须指向 `\`）起，尽量完整地吃掉一个命令片段。
     * 返回片段结束下标（不含）；不是可识别命令时返回 null。
     */
    fun commandEnd(s: String, start: Int): Int? {
        if (start >= s.length || s[start] != '\\') return null
        var i = start + 1
        if (i >= s.length || !s[i].isLetter()) return null
        var k = i
        while (k < s.length && s[k].isLetter()) k++
        val name = s.substring(i, k)
        if (!isKnown(name)) return null
        i = k

        // \begin{...} … \end{...}：整体作为一个块
        if (name == "begin") {
            if (i < s.length && s[i] == '{') i = skipGroup(s, i)
            val endMark = "\\end"
            var scan = i
            while (scan < s.length) {
                if (s.startsWith(endMark, scan)) {
                    var e = scan + endMark.length
                    if (e < s.length && s[e] == '{') e = skipGroup(s, e)
                    return e
                }
                scan++
            }
            return i
        }

        // 一般命令：最多吞 2 个 {…} 参数 + 若干 ^ / _ 上下标
        var guard = 0
        while (i < s.length && guard < 8) {
            when (val c = s[i]) {
                '{' -> { i = skipGroup(s, i); guard++ }
                '^', '_' -> {
                    i++
                    if (i < s.length) i = if (s[i] == '{') skipGroup(s, i) else i + 1
                    guard++
                }
                '[' -> {
                    // 仅 \sqrt[3]{x} / \xrightarrow[a]{b} 这类可选参数
                    if (name == "sqrt" || name.startsWith("x")) { i = skipGroup(s, i, '[', ']'); guard++ } else return i
                }
                else -> return i
            }
        }
        return i
    }

    /** 跳过成对括号（含嵌套）；未闭合时返回字符串末尾 */
    private fun skipGroup(s: String, start: Int, open: Char = '{', close: Char = '}'): Int {
        var depth = 0
        var i = start
        while (i < s.length) {
            val c = s[i]
            if (c == '\\' && i + 1 < s.length) { i += 2; continue }
            if (c == open) depth++
            if (c == close) {
                depth--
                if (depth == 0) return i + 1
            }
            if (c == '\n') return i // 公式片段不跨行
            i++
        }
        return s.length
    }
}
