package com.ink.chat.ui.markdown

/**
 * TeX → Unicode 精排转换（M5.5 起；M6.0 全面对齐 [TexSymbols] 总表）。
 *
 * 用途：「行内公式」与「裸 LaTeX 修补」的渲染方案——转成 Unicode 上/下标 + 数学符号文本；
 * 块级公式仍走 [TexRender] 的完整几何排版。
 *
 * M6.0 修复要点（「漏网之鱼」清零）：
 * 1. 符号查询统一走 [TexSymbols]（覆盖面远大于旧表）；
 * 2. `\tag{1}` 不再原样吐出，转成「(1)」；
 * 3. `\mathbb/\mathcal/\mathfrak/\mathbf` 映射到 Unicode 数学字母（ℝ ℒ 𝔤 𝐀），不再退化成纯字母；
 * 4. 未知命令**丢弃反斜杠**只显示命令名，屏幕上不会再出现 `\xxx` 原文；
 * 5. 失败安全：任何异常返回原文，绝不丢失内容。
 */
internal object TexUnicode {

    private val SUP = mapOf(
        '0' to '⁰', '1' to '¹', '2' to '²', '3' to '³', '4' to '⁴', '5' to '⁵',
        '6' to '⁶', '7' to '⁷', '8' to '⁸', '9' to '⁹',
        '+' to '⁺', '-' to '⁻', '=' to '⁼', '(' to '⁽', ')' to '⁾',
        'a' to 'ᵃ', 'b' to 'ᵇ', 'c' to 'ᶜ', 'd' to 'ᵈ', 'e' to 'ᵉ', 'f' to 'ᶠ',
        'g' to 'ᵍ', 'h' to 'ʰ', 'i' to 'ⁱ', 'j' to 'ʲ', 'k' to 'ᵏ', 'l' to 'ˡ',
        'm' to 'ᵐ', 'n' to 'ⁿ', 'o' to 'ᵒ', 'p' to 'ᵖ', 'r' to 'ʳ', 's' to 'ˢ',
        't' to 'ᵗ', 'u' to 'ᵘ', 'v' to 'ᵛ', 'w' to 'ʷ', 'x' to 'ˣ', 'y' to 'ʸ', 'z' to 'ᶻ',
    )

    private val SUB = mapOf(
        '0' to '₀', '1' to '₁', '2' to '₂', '3' to '₃', '4' to '₄', '5' to '₅',
        '6' to '₆', '7' to '₇', '8' to '₈', '9' to '₉',
        '+' to '₊', '-' to '₋', '=' to '₌', '(' to '₍', ')' to '₎',
        'a' to 'ₐ', 'e' to 'ₑ', 'h' to 'ₕ', 'i' to 'ᵢ', 'j' to 'ⱼ', 'k' to 'ₖ',
        'l' to 'ₗ', 'm' to 'ₘ', 'n' to 'ₙ', 'o' to 'ₒ', 'p' to 'ₚ', 'r' to 'ᵣ',
        's' to 'ₛ', 't' to 'ₜ', 'u' to 'ᵤ', 'v' to 'ᵥ', 'x' to 'ₓ',
    )

    fun toUnicode(tex: String): String = try {
        Conv(tex).run().trim()
    } catch (t: Throwable) {
        tex
    }

    private class Conv(private val s: String) {
        private var i = 0

        fun run(stopAtBrace: Boolean = false): String {
            val out = StringBuilder()
            while (i < s.length) {
                val c = s[i]
                when {
                    stopAtBrace && c == '}' -> return out.toString()
                    c == '\\' -> out.append(cmd())
                    c == '{' -> {
                        i++
                        val inner = run(stopAtBrace = true)
                        if (i < s.length && s[i] == '}') i++
                        out.append(inner)
                    }
                    c == '^' -> { i++; out.append(script(sup = true)) }
                    c == '_' -> { i++; out.append(script(sup = false)) }
                    c == '&' -> i++ // 环境对齐符：行内近似下忽略
                    else -> { out.append(c); i++ }
                }
            }
            return out.toString()
        }

        private fun cmd(): String {
            // s[i] == '\\'
            val j = i + 1
            if (j >= s.length) { i++; return "\\" }
            if (!s[j].isLetter()) {
                val ch = s[j]
                i += 2
                return when (ch) {
                    '{', '}' -> ch.toString()
                    '\\' -> "；"            // 环境换行：行内用分号分隔
                    ',', ';', ':', ' ', '>' -> " "
                    '!' -> ""
                    '[' -> ""                // 行尾可选间距 \[2mm] 之类，直接丢弃
                    else -> ch.toString()
                }
            }
            var k = j
            while (k < s.length && s[k].isLetter()) k++
            val name = s.substring(j, k)
            i = k
            return when {
                // —— 分数 / 根号 ——
                name in FRAC_CMDS -> {
                    val a = group()
                    val b = group()
                    if (simpleAtom(a) && simpleAtom(b)) "$a/$b" else "($a)/($b)"
                }
                name == "sqrt" -> {
                    var idx: String? = null
                    if (i < s.length && s[i] == '[') {
                        i++
                        val sb = StringBuilder()
                        while (i < s.length && s[i] != ']') { sb.append(s[i]); i++ }
                        if (i < s.length) i++
                        idx = sb.toString()
                    }
                    val b = group()
                    if (idx.isNullOrBlank()) {
                        if (simpleAtom(b)) "√$b" else "√($b)"
                    } else {
                        "$idx√($b)"
                    }
                }
                // —— 字体样式：映射到 Unicode 数学字母 ——
                name in TexSymbols.styleCommands -> style(name, group())
                // —— 文本模式（内容原样）——
                name in TexSymbols.textCommands -> group()
                // —— 旧式声明：丢弃（其后的内容继续按普通字符渲染）——
                name in TexSymbols.oldStyleDeclarations -> ""
                // —— 颜色：墨屏无彩色，保留内容 ——
                name == "color" -> { group(); "" }
                name == "textcolor" -> { group(); group() }
                // —— 空白 / 尺寸 / 规则线：丢弃 ——
                name in DROP_WITH_ARG -> {
                    if (i < s.length && s[i] == '*') i++ // \hspace*{…} 的星号变体
                    group()
                    ""
                }
                name in TexSymbols.droppedCommands -> ""
                name in TexSymbols.spacing -> if ((TexSymbols.spacing[name] ?: 0f) > 0f) " " else ""
                name == "hline" || name == "cline" -> ""
                // —— 定界符尺寸修饰 ——
                name in BIG_DELIMS -> ""
                // —— 方框 / 上下叠 ——
                name == "boxed" -> group()
                name == "underbrace" || name == "overbrace" -> group()
                name == "overset" || name == "underset" || name == "stackrel" -> {
                    val a = group()
                    val b = group()
                    if (name == "underset") "$b $a" else "$a $b"
                }
                // —— mhchem ——
                name == "ce" || name == "pu" -> Conv(TexParser.ceToTex(rawGroup())).run()
                // —— 长箭头 ——
                name == "xrightarrow" || name == "xleftarrow" || name == "xleftrightarrow" -> {
                    var below: String? = null
                    if (i < s.length && s[i] == '[') {
                        i++
                        val sb = StringBuilder()
                        while (i < s.length && s[i] != ']') { sb.append(s[i]); i++ }
                        if (i < s.length) i++
                        below = sb.toString()
                    }
                    val above = group()
                    val arrow = when (name) {
                        "xleftarrow" -> "←"
                        "xleftrightarrow" -> "↔"
                        else -> "→"
                    }
                    if (below.isNullOrBlank()) "$arrow$above" else "$arrow$below,$above"
                }
                // —— 编号（M6.0）——
                name == "tag" -> {
                    var paren = true
                    if (i < s.length && s[i] == '*') { i++; paren = false }
                    val t = group()
                    if (t.isBlank()) "" else " " + (if (paren) "($t)" else t)
                }
                name == "eqref" -> " (${group()})"
                name == "label" -> { group(); "" }
                // —— 定界符 ——
                name == "left" || name == "right" -> delim()
                // —— 重音符 ——
                name in ACCENTS -> combine(ACCENTS.getValue(name), group())
                // —— 环境 ——
                name == "begin" -> env()
                name == "end" -> { group(); "" }
                name == "binom" -> {
                    val a = group()
                    val b = group()
                    "C($a, $b)"
                }
                // —— 常见「非标准但模型爱用」的命令（M6.0）——
                name == "pmod" -> " (mod ${group()})"
                name == "bmod" -> "mod"
                name == "abs" -> "|${group()}|"
                name == "norm" -> "‖${group()}‖"
                name == "underline" -> group()
                name == "smash" || name == "substack" || name == "mathclap" -> group()
                name == "xlongequal" -> "=${group()}"
                // —— 符号总表 ——
                else -> {
                    // \operatorname*{arg} 的星号修饰：吞掉，不留在正文
                    if (i < s.length && s[i] == '*' && name == "operatorname") i++
                    TexSymbols.charOf(name) ?: stripBackslash(name)
                }
            }
        }

        /** 读取一个参数：{…} 组或单字符 */
        private fun group(): String {
            if (i < s.length && s[i] == '{') {
                i++
                val inner = run(stopAtBrace = true)
                if (i < s.length && s[i] == '}') i++
                return inner
            }
            if (i < s.length) {
                if (s[i] == '\\') return cmd()
                val c = s[i]
                i++
                return c.toString()
            }
            return ""
        }

        /** 读取 {…} 组原始文本（保留 ^ _ { } 与 \命令；供 \ce 二次转换） */
        private fun rawGroup(): String {
            if (i >= s.length || s[i] != '{') {
                if (i < s.length) { val c = s[i]; i++; return c.toString() }
                return ""
            }
            i++
            val sb = StringBuilder()
            var depth = 0
            while (i < s.length) {
                val c = s[i]
                when (c) {
                    '{' -> { depth++; sb.append(c); i++ }
                    '}' -> {
                        if (depth == 0) { i++; return sb.toString() }
                        depth--; sb.append(c); i++
                    }
                    else -> { sb.append(c); i++ }
                }
            }
            return sb.toString()
        }

        /** 上/下标：优先 Unicode 映射；无法映射时降级 ^(…) / _(…) */
        private fun script(sup: Boolean): String {
            val inner = group()
            val table = if (sup) SUP else SUB
            val sb = StringBuilder()
            for (ch in inner) {
                val m = table[ch]
                if (m == null) return (if (sup) "^($inner)" else "_($inner)")
                sb.append(m)
            }
            return sb.toString()
        }

        /** \left / \right 后的定界符 */
        private fun delim(): String {
            if (i < s.length) {
                if (s[i] == '\\') {
                    val save = i
                    i++
                    if (i < s.length && s[i].isLetter()) {
                        var k = i
                        while (k < s.length && s[k].isLetter()) k++
                        val nm = s.substring(i, k)
                        i = k
                        return TexSymbols.charOf(nm) ?: stripBackslash(nm)
                    }
                    i = save
                    return cmd()
                }
                val c = s[i]
                i++
                return if (c == '.') "" else c.toString()
            }
            return ""
        }

        /** 组合标记（上划线 / 帽 / 向量等）：逐字符叠加组合字符（U+0300 区） */
        private fun combine(mark: Char, body: String): String =
            body.map { ch -> if (ch.isWhitespace()) ch.toString() else ch.toString() + mark }
                .joinToString("")

        /** 单原子（1 个字母/数字）：可省去括号，如 a/b、√x */
        private fun simpleAtom(s: String): Boolean = s.length == 1 && s[0].isLetterOrDigit()

        /** 字体样式：逐字映射到 Unicode 数学字母（未覆盖字符原样保留） */
        private fun style(name: String, body: String): String =
            body.map { TexSymbols.styleChar(name, it, italic = false) }.joinToString("")

        /** 未知命令兜底：只留命令名，绝不把反斜杠漏到屏幕上 */
        private fun stripBackslash(name: String): String = name

        /**
         * 环境（cases / aligned / matrix…）：
         * 逐行收集（\\ 分行、& 对齐符忽略），行内近似为「{ a；b }」/「(a b)」等。
         * v1 不支持嵌套环境（实践场景极少）。
         */
        private fun env(): String {
            val name = group().trim()
            if (name == "array") group() // 列格式参数（{c|c}），忽略
            val rows = mutableListOf<String>()
            val cur = StringBuilder()
            while (i < s.length) {
                val ch = s[i]
                if (ch == '\\' && i + 1 < s.length) {
                    val n = s[i + 1]
                    if (n == '\\') {
                        rows += cur.toString()
                        cur.setLength(0)
                        i += 2
                        // 行尾可选间距 \\[2mm]
                        if (i < s.length && s[i] == '[') {
                            while (i < s.length && s[i] != ']') i++
                            if (i < s.length) i++
                        }
                        continue
                    }
                    if (s.startsWith("\\end", i)) {
                        i += 4
                        group() // 吃掉 \end{环境名}
                        break
                    }
                }
                cur.append(ch); i++
            }
            rows += cur.toString()
            val body = rows.map { it.trim() }.filter { it.isNotEmpty() }
                .joinToString(
                    if (name == "cases" || name.startsWith("align") ||
                        name == "gather" || name == "gathered" || name == "split"
                    ) "；" else " "
                ) { Conv(it).run().trim() }
            return when (name) {
                "cases" -> "{ $body }"
                "pmatrix" -> "($body)"
                "bmatrix" -> "[$body]"
                "Bmatrix" -> "{$body}"
                "vmatrix" -> "|$body|"
                "Vmatrix" -> "‖$body‖"
                else -> body
            }
        }

        private companion object {
            val FRAC_CMDS = setOf("frac", "dfrac", "tfrac", "cfrac")
            val DROP_WITH_ARG = setOf(
                "hspace", "vspace", "kern", "mkern", "phantom", "hphantom", "vphantom",
                "rule", "raisebox",
            )
            val BIG_DELIMS = setOf(
                "big", "Big", "bigg", "Bigg", "bigl", "bigr", "Bigl", "Bigr",
                "biggl", "biggr", "bigm", "Bigm",
            )
            val ACCENTS = mapOf(
                "overline" to '\u0305', "bar" to '\u0305',
                "hat" to '\u0302', "widehat" to '\u0302',
                "vec" to '\u20D7', "overrightarrow" to '\u20D7',
                "overleftarrow" to '\u20D0',
                "dot" to '\u0307', "ddot" to '\u0308',
                "tilde" to '\u0303', "widetilde" to '\u0303',
                "acute" to '\u0301', "grave" to '\u0300',
                "breve" to '\u0306', "check" to '\u030C',
                "mathring" to '\u030A',
            )
        }
    }
}
