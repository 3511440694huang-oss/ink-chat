package com.ink.chat.ui.plot

import com.ink.chat.util.SafeRegex

/**
 * 函数表达式解析器（M6.1「函数图像」，0.9.4 重写）。
 *
 * 目标：把 AI 回答里的 LaTeX 函数（`f(x)=x^2-2x`、`y=\sin x+\frac{1}{x}`）转成可绘图的
 * 一元函数 y = f(x)。纯 Kotlin、零依赖，可直接单测；**任何输入都不抛异常**。
 *
 * 0.9.4 修复（对照 v0.9.3 实测基线）：
 * - `\dfrac` / `\tfrac` / `\cfrac` 与 `\frac` 同等处理（原来直接解析失败）；
 * - `\sin^2 x`、`\cos^2 x-\sin^2 x` 的后置幂（原来解析失败）；
 * - `\arcsin` / `\arccos` / `\arctan` 正确映射为 asin/acos/atan（原来被当成变量 a 而失败）；
 * - `\sin^{-1}x` 按反三角理解；
 * - `\log x` 按中文教材口径 = 常用对数 log10，`\ln` = 自然对数，`\log_a x` 解析为以 a 为底；
 * - Unicode 输入：`x²`、`x³`、上标负号、`√x`、`∛x`、`−`（U+2212）、`×`、`÷`、`π`、全角括号；
 * - 定义域后缀：`f(x)=x^2, x\in[0,1]` 拆出定义域（用于绘图范围），不再把区间并进表达式；
 * - 含等号的方程（`x^2=4`、`x^2+y^2=1`）明确拒绝，不再被当成 `x^2*4` 画出错误曲线；
 * - `= < > \le \int \sum \lim` 等非函数记号一律拒绝（宁可不出图，也不画错）。
 *
 * 0.9.5 新增（对照用户导出的真实回答 Weierstrass 级数）：
 * - `\sum_{n=a}^{b} body` 解析为求和节点：有限上界按真实值逐项累加；
 *   上界 `\infty` 按 [SUM_TERMS] 项截断近似，并通过 [Analysis.approxNote] 明示「不是精确值」；
 * - 指标变量（n）与自变量 x 解耦：指标只能在求和内部使用，且不能叫 x；
 * - 求和内只允许常量界（数字表达式或 ∞），嵌套最多 2 层；
 * - `\left(` `\right)`、`\cdot`、`\mathrm{e}`、`|x|`/`\lvert`、公式末尾的 `.`/`,`/`;` 均容忍；
 * - 求和项数有硬闸：单层 ≤ [MAX_SUM_TERMS] 项、整体 ≤ [MAX_TOTAL_TERMS] 项（超出截断 + 提示），
 *   绝不真迭代 `\sum_{n=0}^{1000000}`；语法递归深度 > [MAX_PARSE_DEPTH] 直接拒绝。
 *
 * 0.9.6 新增（对照用户导出的 12 个公式块：康托/Thomae/高木/Dirichlet/…，原来 12 个全部不可画）：
 * - `\begin{cases} 表达式 & 条件 \\ 表达式 & 条件 \end{cases}` 分段函数：按顺序取**第一个**
 *   命中的分支求值，都不命中返回 NaN（绘图端既有 jump-break 会在这里断开曲线）；
 *   条件只允许 x 与常量的一次比较（`x<a`、`x\le a`、`x>a`、`x\ge a`、`a\le x\le b`、
 *   `|x|<a`、`|x|\le a`、`|x|\ge a`、`x\ne a`、`x=a`；常量可含 `\frac` / `\pi`）；
 *   分支里出现未知函数（Cantor 的 `C(3x)`）、未知变量（`p`/`q`/`n`）、条件里出现
 *   `\in\mathbb Q` / 集合符号 / 非 x 变量，或者嵌套 cases / array → 整体返回 null；
 * - `\operatorname{dist}(A, \mathbb Z)`（也接受 `\mathrm{dist}`、`\operatorname*{dist}`）
 *   = |A − round(A)|，可嵌在 `\sum` 里 ⇒ Takagi 级数 Σ2⁻ⁿ·dist(2ⁿx, ℤ) 可画；
 *   第二个参数只接受 ℤ 的写法（`\mathbb Z` / `\mathbb{Z}` / 渲染后的 `ℤ` / 裸 `Z`），
 *   其它集合（ℝ、ℚ、区间）一律拒绝。
 *
 * 不支持（返回 null，界面不提供画图入口）：多元函数、隐式方程、方程组/嵌套环境、参数方程、
 * 含积分/极限/连乘的表达式、隐含指标的求和、一般含不等式的表达式（只有 cases 的条件例外）。
 */
object FunctionExpr {

    /** 无穷级数截断项数：`\sum_{n=a}^{\infty}` 只累加前 12 项（用户可见口径，弹窗会提示） */
    const val SUM_TERMS = 12

    /** 有限和的最大真实项数；超过它按这么多项截断，并在 approxNote 里说明是近似 */
    private const val MAX_SUM_TERMS = 256

    /** 整个表达式的求和总项数预算（嵌套求和：内层项数 × 外层项数 ≤ 它），防止采样爆炸 */
    private const val MAX_TOTAL_TERMS = 256

    /** 语法递归深度上限（契约：禁止 > 64），超过直接返回 null */
    private const val MAX_PARSE_DEPTH = 64

    // —— 对外数据 ——

    /** 由表达式尾部 `x∈[a,b]` / `0≤x≤1` 之类推导出的定义域（仅用于绘图范围提示） */
    data class Domain(
        val lo: Double,
        val hi: Double,
        val loOpen: Boolean = false,
        val hiOpen: Boolean = false,
    ) {
        val finite: Boolean get() = lo.isFinite() && hi.isFinite()
        fun contains(x: Double): Boolean {
            if (x < lo || x > hi) return false
            if (loOpen && x <= lo) return false
            if (hiOpen && x >= hi) return false
            return true
        }
    }

    /** 解析结果：可求值函数 + 建议视野 + 特征（供弹窗自动定域） */
    data class Analysis(
        val fn: (Double) -> Double,
        val domain: Domain?,
        val hasTrig: Boolean,
        val hasLog: Boolean,
        val hasExp: Boolean,
        val hasSqrt: Boolean,
        /** 建议的横轴范围（已考虑三角/对数/指数等特征） */
        val suggestLo: Double,
        val suggestHi: Double,
        /** 预处理后的普通表达式（调试 / 单测用） */
        val plain: String,
        /**
         * 近似说明（0.9.5）：只有级数求和会给出非空值——无穷级数按 [SUM_TERMS] 项截断、
         * 有限和超过 [MAX_SUM_TERMS] 项被截断时，说明「画出来的不是精确值」。
         * 弹窗在标题下方以 11sp 灰字显示；默认 null 不会破坏既有构造调用。
         */
        val approxNote: String? = null,
    )

    // —— 对外接口 ——

    /** 尝试把一段 LaTeX 转成可求值函数；失败返回 null（绝不抛异常给 UI） */
    fun compile(tex: String): ((Double) -> Double)? = analyze(tex)?.fn

    /** 是否可作为 y=f(x) 画图（供 UI 判断是否给入口） */
    fun looksPlottable(tex: String): Boolean = analyze(tex) != null

    /** 完整分析：函数 + 定义域 + 特征 + 建议视野 */
    fun analyze(tex: String): Analysis? {
        if (tex.isBlank() || tex.length > 600) return null
        return try {
            val prepared = prepare(tex) ?: return null
            val body = parseBody(prepared.body) ?: return null
            // 必须恰有一个自变量；纯常数（1+1）与多元（x+y）都不画
            if (body.vars.size != 1) return null
            val fn: (Double) -> Double = { x -> evalSafe(body.node, x) }
            if (!probeFinite(fn)) return null
            val feature = inspect(body.node)
            val domain = prepared.domain
            val (lo, hi) = suggestRange(domain, feature)
            Analysis(
                fn = fn,
                domain = domain,
                hasTrig = feature.trig,
                hasLog = feature.log,
                hasExp = feature.exp,
                hasSqrt = feature.sqrt,
                suggestLo = lo,
                suggestHi = hi,
                plain = body.plain,
                approxNote = approximateNote(body.node),
            )
        } catch (t: Throwable) {
            null
        }
    }

    /** 只做「LaTeX → 普通表达式」预处理（不含解析）；失败返回 null */
    fun latexToExpr(tex: String): String? = try {
        prepare(tex)?.let { toPlain(it.body) }
    } catch (t: Throwable) {
        null
    }

    /** 「普通表达式 → 可求值函数」（不含 LaTeX 预处理） */
    fun compilePlain(expr: String): ((Double) -> Double)? {
        return try {
            val parsed = Parser(Tokenizer(expr).tokens()).parseAll() ?: return null
            if (collectVars(parsed).size != 1) return null
            val fn: (Double) -> Double = { x -> evalSafe(parsed, x) }
            if (probeFinite(fn)) fn else null
        } catch (t: Throwable) {
            null
        }
    }

    // ====================================================================
    // 一、预处理：规范化 → 拆定义域 → 去定义前缀
    // ====================================================================

    private data class Prepared(val body: String, val domain: Domain?)

    /** 公式末尾可能带的句读（真实回答里写成 `…\cos(13^n\pi x).`，句点不属于数学式） */
    private const val TRAILING_PUNCT = ".,;。，；、"

    private fun trimTrailingPunct(s: String): String {
        var t = s.trimEnd()
        while (t.isNotEmpty() && t.last() in TRAILING_PUNCT) t = t.dropLast(1).trimEnd()
        return t
    }

    private fun prepare(raw: String): Prepared? {
        val normalized = trimTrailingPunct(normalizeCasesEnv(rewritePlainLog(normalize(raw))))
        if (normalized.isBlank()) return null
        // 分段函数走独立路径：cases 里的 `&` / `x=0` / 逗号都不是普通表达式语法
        if (normalized.contains(CASES_BEGIN)) return prepareCases(normalized)
        val (body0, tail) = splitTrailingDomain(normalized)
        val domain = tail?.let { parseDomain(it) }
        val body = stripDefinition(body0) ?: return null
        if (body.isBlank()) return null
        return Prepared(body, domain)
    }


    private const val SUP_DIGITS = "⁰¹²³⁴⁵⁶⁷⁸⁹"
    private const val SUB_DIGITS = "₀₁₂₃₄₅₆₇₈₉"

    /** 全角 / Unicode 数学符号 → ASCII 与 LaTeX 命令（只做一对一可逆替换，不改语义） */
    private fun normalize(raw: String): String {
        val sb = StringBuilder(raw.length + 8)
        var i = 0
        while (i < raw.length) {
            val c = raw[i]
            when {
                c == '$' -> i++
                c == '（' || c == '【' -> { sb.append('('); i++ }
                c == '）' || c == '】' -> { sb.append(')'); i++ }
                c == '，' || c == '、' -> { sb.append(','); i++ }
                c == '；' -> { sb.append(';'); i++ }
                c == '：' -> { sb.append(':'); i++ }
                c == '　' -> { sb.append(' '); i++ }
                c == '－' || c == '−' || c == '–' || c == '—' || c == '﹣' -> { sb.append('-'); i++ }
                c == '＋' -> { sb.append('+'); i++ }
                c == '＊' -> { sb.append('*'); i++ }
                c == '／' -> { sb.append('/'); i++ }
                c == '＝' -> { sb.append('='); i++ }
                c == '×' || c == '·' || c == '⋅' || c == '∗' || c == '✕' -> { sb.append('*'); i++ }
                c == '÷' -> { sb.append('/'); i++ }
                c == '≤' -> { sb.append("<="); i++ }
                c == '≥' -> { sb.append(">="); i++ }
                c == '≠' -> { sb.append("!="); i++ }
                c == 'π' -> { sb.append("\\pi"); if (i + 1 < raw.length && raw[i + 1].isLetterOrDigit()) sb.append(' '); i++ }
                c == '∞' -> { sb.append("\\infty "); i++ }
                c == '√' -> { sb.append("\\sqrt"); if (i + 1 < raw.length && raw[i + 1].isLetterOrDigit()) sb.append(' '); i++ }
                c == '∛' -> { sb.append("\\sqrt[3]"); if (i + 1 < raw.length && raw[i + 1].isLetterOrDigit()) sb.append(' '); i++ }
                c == '∣' || c == '｜' || c == '❘' -> { sb.append('|'); i++ }
                c == '′' -> { sb.append("'"); i++ }
                c in SUP_DIGITS -> {
                    val start = i
                    val run = StringBuilder()
                    while (i < raw.length && (raw[i] in SUP_DIGITS || raw[i] == '⁻' || raw[i] == '⁺' || raw[i] == 'ⁿ')) {
                        val ch = raw[i]
                        when {
                            ch in SUP_DIGITS -> run.append(SUP_DIGITS.indexOf(ch))
                            ch == '⁻' -> run.append('-')
                            ch == '⁺' -> run.append('+')
                            ch == 'ⁿ' -> run.append('n')
                        }
                        i++
                    }
                    if (run.isEmpty()) { sb.append(raw.substring(start, i)); } else {
                        sb.append("^{").append(run).append('}')
                    }
                }
                c in SUB_DIGITS -> {
                    val run = StringBuilder()
                    while (i < raw.length && raw[i] in SUB_DIGITS) {
                        run.append(SUB_DIGITS.indexOf(raw[i]))
                        i++
                    }
                    sb.append("_{").append(run).append('}')
                }
                else -> { sb.append(c); i++ }
            }
        }
        return sb.toString()
    }

    /** 裸写法 `log_2 x`（模型偶尔不打反斜杠）改写成 `\log_2 x`，其余交给 LaTeX 路径 */
    private fun rewritePlainLog(s: String): String {
        if (!s.contains("log_")) return s
        val sb = StringBuilder(s.length + 8)
        var i = 0
        while (i < s.length) {
            if (i + 3 < s.length && s.startsWith("log_", i) &&
                (i == 0 || (!s[i - 1].isLetterOrDigit() && s[i - 1] != '\\'))
            ) {
                sb.append("\\log_")
                i += 4
            } else {
                sb.append(s[i])
                i++
            }
        }
        return sb.toString()
    }

    /**
     * 拆出尾部的定义域说明：`f(x)=x^2, x\in[0,1]` → ("f(x)=x^2", "x\\in[0,1]")。
     * 只在顶层（括号/花括号之外）的第一个逗号或分号处切分；尾部不像定义域时也照样丢掉
     * （宁可视野默认，也不把 `, x∈[0,1]` 并进表达式画出错误曲线）。
     */
    private fun splitTrailingDomain(s: String): Pair<String, String?> {
        var depth = 0
        var i = 0
        while (i < s.length) {
            val c = s[i]
            when {
                c == '\\' -> i++ // 跳过命令首字母，避免把 \{ \} 计入层级
                c == '{' || c == '(' || c == '[' -> depth++
                c == '}' || c == ')' || c == ']' -> depth--
                depth <= 0 && (c == ',' || c == ';') -> {
                    val head = s.substring(0, i).trim()
                    val tail = s.substring(i + 1).trim()
                    if (head.isNotEmpty() && looksLikeDomain(tail)) return head to tail
                    if (head.isNotEmpty()) return head to null
                }
            }
            i++
        }
        return s.trim() to null
    }

    private fun looksLikeDomain(tail: String): Boolean {
        val t = tail.replace(" ", "")
        if (t.isEmpty()) return false
        if (t.contains("\\cup") || t.contains("\\ne") || t.contains("!=")) return false
        if (t[0] == '[' || t[0] == '(' || t[0] == ']') return t.contains(',')
        return t.contains('x') && (t.contains('<') || t.contains('>') || t.contains("\\le") || t.contains("\\ge") || t.contains("\\in") || t.contains("∈"))
    }

    /** 解析定义域：`x\in[0,1]`、`x>0`、`0\le x\le 1`、`(0,1]`；解析不了返回 null（视野走默认） */
    private fun parseDomain(tail: String): Domain? {
        var t = tail.replace(" ", "")
            .replace("\\left", "").replace("\\right", "")
            .replace("\\in", "").replace("∈", "")
            .replace("\\leq", "<=").replace("\\geq", ">=")
            .replace("\\le", "<=").replace("\\ge", ">=")
            .replace("\\lt", "<").replace("\\gt", ">")
            .replace("\\infty", "inf").replace("∞", "inf")
            .replace("\\(", "").replace("\\)", "")
            .trim()
        if (t.isEmpty()) return null
        // x∈[0,1] 去掉 \in 后剩 x[0,1]：把锚点 x 剥掉后再按区间解析
        if (t.length > 1 && t[0] == 'x' && (t[1] == '[' || t[1] == '(')) t = t.substring(1)
        // 区间写法：[0,1] (0,1] ]0,1[
        val openCh = t.firstOrNull()?.takeIf { it == '[' || it == '(' || it == ']' }
        if (openCh != null) {
            val closeCh = t.lastOrNull() ?: return null
            if (closeCh != ']' && closeCh != ')' && closeCh != '[') return null
            val inner = t.substring(1, t.length - 1)
            val parts = inner.split(',')
            if (parts.size != 2) return null
            val lo = numOrNull(parts[0]) ?: return null
            val hi = numOrNull(parts[1]) ?: return null
            return Domain(lo, hi, openCh != '[', closeCh != ']')
        }
        // 不等式写法：把 x 当锚点拆左右
        if (!t.contains('x')) return null
        val first = t.indexOf('x')
        val left = t.substring(0, first)
        val right = t.substring(first + 1)
        if (right.contains('x')) return null
        var lo = Double.NEGATIVE_INFINITY
        var hi = Double.POSITIVE_INFINITY
        var loOpen = false
        var hiOpen = false
        if (left.isNotEmpty()) {
            val op = when {
                left.endsWith("<=") -> "<="
                left.endsWith(">=") -> ">="
                left.endsWith("<") -> "<"
                left.endsWith(">") -> ">"
                else -> return null
            }
            val value = numOrNull(left.removeSuffix(op)) ?: return null
            // 左半段 `a < x`：x 的下界是 a
            lo = value
            loOpen = op == "<" || op == ">"
            if (op == ">" || op == ">=") { // 写反了（a>x）：当作上界
                hi = value; hiOpen = op == ">"; lo = Double.NEGATIVE_INFINITY; loOpen = false
            }
        }
        if (right.isNotEmpty()) {
            val op = when {
                right.startsWith("<=") -> "<="
                right.startsWith(">=") -> ">="
                right.startsWith("<") -> "<"
                right.startsWith(">") -> ">"
                else -> return null
            }
            val value = numOrNull(right.removePrefix(op)) ?: return null
            if (op == "<" || op == "<=") { hi = value; hiOpen = op == "<" } else { lo = value; loOpen = op == ">" }
        }
        if (!lo.isFinite() && !hi.isFinite()) return null
        return Domain(lo, hi, loOpen, hiOpen)
    }

    private fun numOrNull(s: String): Double? {
        val t = s.trim()
        if (t.isEmpty()) return null
        if (t == "inf" || t == "+inf") return Double.POSITIVE_INFINITY
        if (t == "-inf") return Double.NEGATIVE_INFINITY
        val v = t.toDoubleOrNull() ?: return null
        return v
    }

    /** 去掉 `f(x)=` / `y=` / `f'(x)=` 之类的定义前缀；是方程/恒等式则返回 null */
    private fun stripDefinition(s: String): String? {
        val t = s.trim()
        if (t.isEmpty()) return null
        val eq = indexOfTopLevel(t, '=')
        if (eq < 0) return t
        val lhs = t.substring(0, eq).trim()
        val rhs = t.substring(eq + 1).trim()
        if (!isFunctionLhs(lhs)) return null
        if (indexOfTopLevel(rhs, '=') >= 0) return null
        return rhs.ifEmpty { null }
    }

    private fun isFunctionLhs(lhs: String): Boolean {
        if (lhs.isEmpty() || !lhs[0].isLetter()) return false
        var i = 1
        while (i < lhs.length && (lhs[i] == '\'' || lhs[i] == '′')) i++
        val rest = lhs.substring(i).trim()
        if (rest.isEmpty()) return true
        if (rest.startsWith("(") && rest.endsWith(")")) {
            val inner = rest.substring(1, rest.length - 1).trim()
            return inner.length == 1 && inner[0].isLetter()
        }
        return false
    }

    /** 顶层（括号/花括号之外）查找字符 */
    private fun indexOfTopLevel(s: String, target: Char): Int {
        var depth = 0
        var i = 0
        while (i < s.length) {
            val c = s[i]
            when {
                c == '\\' -> i++
                c == '{' || c == '(' || c == '[' -> depth++
                c == '}' || c == ')' || c == ']' -> depth--
                depth <= 0 && c == target -> return i
            }
            i++
        }
        return -1
    }

    // ====================================================================
    // 一·五、分段函数：`\begin{cases} 表达式 & 条件 \\ … \end{cases}`（0.9.6）
    //
    // 只认「整个函数体就是一个 cases 块」这一种形态（前缀可以带 `f(x)=`，尾部可以带
    // `, x\in[a,b]`）；嵌套 cases / array / matrix、方程组、多列对齐一律拒绝。
    // ====================================================================

    private const val CASES_BEGIN = "\\begin{cases}"
    private const val CASES_END = "\\end{cases}"

    /** 分支数上限：契约只要求 2–4，这里留余量，同时防止病态长输入 */
    private const val MAX_CASE_ROWS = 8

    /** 条件文本长度上限（`x<1<2<3<…` 这类长串没必要支持） */
    private const val MAX_COND_CHARS = 80

    /** 条件前面可能出现的修饰：`& \text{if } x>0` / `& \text{当 } x\ge1` */
    private val TEXT_PREFIXES = listOf("\\text{", "\\mbox{", "\\textrm{", "\\textnormal{")
    private val TEXT_PREFIX_WORDS = setOf("if", "for", "when", "whenever", "当", "若", "如果")

    /** 分段函数的一个分支：条件命中时取 [expr] */
    private data class Branch(val expr: Node, val cond: Cond)

    /** 闭/开区间（含 ±∞）；NaN 一律不命中 */
    private data class Range(
        val lo: Double,
        val loOpen: Boolean,
        val hi: Double,
        val hiOpen: Boolean,
    ) {
        fun contains(x: Double): Boolean {
            if (x.isNaN()) return false
            if (x < lo || x > hi) return false
            if (loOpen && x <= lo) return false
            if (hiOpen && x >= hi) return false
            return true
        }
    }

    /** 条件 = 若干区间的并（空列表 = 永不命中，整条实轴 = 恒真） */
    private data class Cond(val ranges: List<Range>) {
        fun test(x: Double): Boolean {
            for (r in ranges) if (r.contains(x)) return true
            return false
        }

        companion object {
            val ALWAYS = Cond(
                listOf(Range(Double.NEGATIVE_INFINITY, false, Double.POSITIVE_INFINITY, false)),
            )
            fun of(vararg ranges: Range): Cond = Cond(ranges.toList())
        }
    }

    private fun countOccurrences(s: String, sub: String): Int {
        var n = 0
        var i = s.indexOf(sub)
        while (i >= 0) {
            n++
            i = s.indexOf(sub, i + sub.length)
        }
        return n
    }

    /**
     * `\begin {cases}` / `\begin{ cases }` 之类的空格变体先归一成标准写法。
     * 只在文本里出现 `cases` 时才动手，其它内容一字不改。
     */
    private fun normalizeCasesEnv(s: String): String {
        if (!s.contains("cases")) return s
        var out = SafeRegex.of("\\\\begin\\s*\\{\\s*cases\\s*\\}").replace(s) { CASES_BEGIN }
        out = SafeRegex.of("\\\\end\\s*\\{\\s*cases\\s*\\}").replace(out) { CASES_END }
        return out
    }

    /**
     * cases 版 [prepare]：`f(x)=\begin{cases}…\end{cases}, x\in[0,1]` → (cases 块, 定义域)。
     * 前缀必须是函数名（`f(x)=` / `\phi(x)=` / `y=`），尾部只允许「, 定义域」。
     */
    private fun prepareCases(s: String): Prepared? {
        if (countOccurrences(s, CASES_BEGIN) != 1) return null // 嵌套 / 多个 cases 块
        val start = s.indexOf(CASES_BEGIN)
        val endAt = s.indexOf(CASES_END, start + CASES_BEGIN.length)
        if (endAt < 0) return null
        val inner = s.substring(start + CASES_BEGIN.length, endAt)
        if (inner.contains("\\begin") || inner.contains("\\end")) return null // array/matrix 等嵌套环境
        var domain: Domain? = null
        val tail = s.substring(endAt + CASES_END.length).trim()
        if (tail.isNotEmpty()) {
            val rest = tail.removePrefix(",").removePrefix(";").trim()
            if (rest == tail) return null // `\end{cases}` 后面只能是定义域说明
            domain = parseDomain(rest) ?: return null
        }
        val head = s.substring(0, start).trim()
        if (head.isNotEmpty() && !isCasesLhs(head)) return null
        return Prepared(s.substring(start, endAt + CASES_END.length), domain)
    }

    /** 定义前缀：`f(x)=` / `y=`，以及 `\phi(x)=` 这类把 LaTeX 命令当函数名的写法 */
    private fun isCasesLhs(head: String): Boolean {
        if (!head.endsWith("=")) return false
        val lhs = head.dropLast(1).trim()
        if (isFunctionLhs(lhs)) return true
        if (lhs.isEmpty() || lhs[0] != '\\') return false
        val cmd = readCommand(lhs, 0) ?: return false
        if (cmd.first.isEmpty()) return false
        var i = cmd.second
        while (i < lhs.length && (lhs[i] == '\'' || lhs[i] == '′')) i++
        val rest = lhs.substring(i).trim()
        if (rest.isEmpty()) return true
        return rest == "(x)" || rest == "（x）"
    }

    /** 按 `\\`（可带 `[2mm]` 行距）切行，空行丢弃；超过 [MAX_CASE_ROWS] 行拒绝 */
    private fun splitCaseRows(inner: String): List<String>? {
        val rows = ArrayList<String>(MAX_CASE_ROWS + 1)
        val sb = StringBuilder(inner.length)
        var i = 0
        while (i < inner.length) {
            val c = inner[i]
            if (c == '\\' && i + 1 < inner.length && inner[i + 1] == '\\') {
                rows += sb.toString()
                sb.setLength(0)
                i += 2
                if (i < inner.length && inner[i] == '[') { // `\\[2mm]`
                    val close = inner.indexOf(']', i)
                    if (close < 0 || close - i > 12) return null
                    i = close + 1
                }
                continue
            }
            sb.append(c)
            i++
        }
        rows += sb.toString()
        val out = rows.map { it.trim() }.filter { it.isNotEmpty() }
        return if (out.size > MAX_CASE_ROWS) null else out
    }

    /** 一行切「表达式 / 条件」：顶层恰好一个 `&`，两列都不能空 */
    private fun splitCaseColumns(row: String): Pair<String, String>? {
        var depth = 0
        var amp = -1
        var i = 0
        while (i < row.length) {
            val c = row[i]
            when {
                c == '\\' -> i++
                c == '{' || c == '(' || c == '[' -> depth++
                c == '}' || c == ')' || c == ']' -> depth--
                depth <= 0 && c == '&' -> {
                    if (amp >= 0) return null
                    amp = i
                }
            }
            i++
        }
        if (amp < 0) return null
        val expr = trimTrailingPunct(row.substring(0, amp).trim())
        val cond = trimTrailingPunct(row.substring(amp + 1).trim())
        if (expr.isEmpty() || cond.isEmpty()) return null
        return expr to cond
    }

    /** 解析 cases 块 → [Node.Piecewise]（+ 供调试的普通表达式文本） */
    private fun parseCases(body: String): Pair<Node.Piecewise, String>? {
        val start = body.indexOf(CASES_BEGIN)
        if (start < 0) return null
        val endAt = body.indexOf(CASES_END, start + CASES_BEGIN.length)
        if (endAt < 0) return null
        val rows = splitCaseRows(body.substring(start + CASES_BEGIN.length, endAt)) ?: return null
        if (rows.size < 2) return null
        val branches = ArrayList<Branch>(rows.size)
        val plain = StringBuilder(24 * rows.size)
        for ((idx, row) in rows.withIndex()) {
            val cols = splitCaseColumns(row) ?: return null
            val exprPlain = toPlain(cols.first) ?: return null
            if (exprPlain.isBlank()) return null
            val exprNode = Parser(Tokenizer(exprPlain).tokens()).parseAll() ?: return null
            val cond = parseCond(cols.second) ?: return null
            branches += Branch(exprNode, cond)
            if (idx > 0) plain.append(" | ")
            plain.append(exprPlain).append(" if ").append(cols.second.replace(" ", ""))
        }
        return Node.Piecewise(branches) to "cases($plain)"
    }

    // —— 条件：只接受 x 与常量的一次比较 ——

    /** 条件归一：只放行比较符与常量里可能出现的命令，其它命令/集合符号一律 null */
    private fun normalizeCondText(raw: String): String? {
        val t = stripCondTextPrefix(raw) ?: return null
        val sb = StringBuilder(t.length)
        var i = 0
        while (i < t.length) {
            val c = t[i]
            if (c == '\\') {
                val cmd = readCommand(t, i) ?: return null
                i = cmd.second
                if (cmd.first.isEmpty()) {
                    // 单符号命令：`\,` `\;` `\!` `\ ` 当空白，`\|` 当竖线
                    when (t[i - 1]) {
                        ',', ';', ':', '!', ' ' -> sb.append(' ')
                        '|' -> sb.append('|')
                        else -> return null
                    }
                    continue
                }
                when (cmd.first) {
                    "le", "leq", "leqslant" -> sb.append("<=")
                    "ge", "geq", "geqslant" -> sb.append(">=")
                    "ne", "neq" -> sb.append("!=")
                    "lt" -> sb.append('<')
                    "gt" -> sb.append('>')
                    "left", "right", "big", "Big", "bigl", "bigr", "Bigl", "Bigr" -> {
                        if (i < t.length && t[i] == '.') i++
                    }
                    "lvert", "rvert", "vert", "lVert", "rVert", "Vert", "mid" -> sb.append('|')
                    // 常量里合法出现的命令：`\frac12`、`\pi`、`\sqrt2`
                    "frac", "dfrac", "tfrac", "cfrac", "sqrt", "pi" -> sb.append('\\').append(cmd.first)
                    else -> return null
                }
                continue
            }
            when {
                c == '&' -> return null
                c.isWhitespace() -> { sb.append(' '); i++ }
                c.code >= 128 -> return null // `∈` / `ℚ` 等：不是简单 x 比较
                else -> { sb.append(c); i++ }
            }
        }
        return sb.toString()
    }

    /** 去掉条件前面常见的 `\text{if }` / `\text{当 }`；其它 `\text{…}` 一律拒绝 */
    private fun stripCondTextPrefix(s: String): String? {
        var t = s.trim()
        while (true) {
            val pre = TEXT_PREFIXES.firstOrNull { t.startsWith(it) } ?: return t
            val g = readGroup(t, pre.length - 1) ?: return null
            val word = g.first.trim().trimEnd(':', '：').trim().lowercase()
            if (word !in TEXT_PREFIX_WORDS) return null
            t = t.substring(g.second).trim()
        }
    }

    /**
     * 条件 → 区间并集。支持（a/b 为常量，可含 `\frac`/`\pi`）：
     * `x<a`、`x\le a`、`x>a`、`x\ge a`、`a\le x\le b`、`|x|<a`、`|x|\le a`、
     * `|x|\ge a`、`|x|>a`、`x=a`、`x\ne a`；其余（含 `\in\mathbb Q`、非 x 变量）→ null。
     */
    private fun parseCond(raw: String): Cond? {
        val compact = (normalizeCondText(raw) ?: return null).replace(" ", "")
        if (compact.isEmpty() || compact.length > MAX_COND_CHARS) return null
        if (compact.startsWith("|x|")) {
            val rest = compact.substring(3)
            val op = when {
                rest.startsWith("<=") -> "<="
                rest.startsWith(">=") -> ">="
                rest.startsWith("<") -> "<"
                rest.startsWith(">") -> ">"
                else -> return null
            }
            val a = parseConst(rest.removePrefix(op)) ?: return null
            return absCond(op, a)
        }
        val segs = splitComparisons(compact) ?: return null
        val ops = segs.second
        val parts = segs.first
        return when (parts.size) {
            2 -> when {
                parts[0] == "x" -> cmpCond(ops[0], parseConst(parts[1]) ?: return null)
                parts[1] == "x" -> cmpCond(flipOp(ops[0]), parseConst(parts[0]) ?: return null)
                else -> null
            }
            3 -> {
                if (parts[1] != "x") return null
                if (ops[0] == "=" || ops[0] == "!=" || ops[1] == "=" || ops[1] == "!=") return null
                val a = parseConst(parts[0]) ?: return null
                val b = parseConst(parts[2]) ?: return null
                var lo = Double.NEGATIVE_INFINITY
                var loOpen = false
                var hi = Double.POSITIVE_INFINITY
                var hiOpen = false
                var loSet = false
                var hiSet = false
                when (ops[0]) {
                    "<" -> { lo = a; loOpen = true; loSet = true }
                    "<=" -> { lo = a; loOpen = false; loSet = true }
                    ">" -> { hi = a; hiOpen = true; hiSet = true }
                    ">=" -> { hi = a; hiOpen = false; hiSet = true }
                    else -> return null
                }
                when (ops[1]) {
                    "<" -> { if (hiSet) return null; hi = b; hiOpen = true; hiSet = true }
                    "<=" -> { if (hiSet) return null; hi = b; hiOpen = false; hiSet = true }
                    ">" -> { if (loSet) return null; lo = b; loOpen = true; loSet = true }
                    ">=" -> { if (loSet) return null; lo = b; loOpen = false; loSet = true }
                    else -> return null
                }
                if (!loSet || !hiSet) return null
                // 自相矛盾的条件（`1<x<0`、`1<x<1`）说明式子写错了：整体拒绝，别画出半条曲线
                if (lo > hi) return null
                if (lo == hi && (loOpen || hiOpen)) return null
                Cond.of(Range(lo, loOpen, hi, hiOpen))
            }
            else -> null
        }
    }

    private fun cmpCond(op: String, v: Double): Cond? = when (op) {
        "<" -> Cond.of(Range(Double.NEGATIVE_INFINITY, false, v, true))
        "<=" -> Cond.of(Range(Double.NEGATIVE_INFINITY, false, v, false))
        ">" -> Cond.of(Range(v, true, Double.POSITIVE_INFINITY, false))
        ">=" -> Cond.of(Range(v, false, Double.POSITIVE_INFINITY, false))
        "=" -> Cond.of(Range(v, false, v, false))
        "!=" -> Cond.of(
            Range(Double.NEGATIVE_INFINITY, false, v, true),
            Range(v, true, Double.POSITIVE_INFINITY, false),
        )
        else -> null
    }

    /** |x| 与常量的比较；恒不成立（`|x|<0`）视为式子写错 → null */
    private fun absCond(op: String, a: Double): Cond? = when (op) {
        "<" -> if (a <= 0.0) null else Cond.of(Range(-a, true, a, true))
        "<=" -> if (a < 0.0) null else Cond.of(Range(-a, false, a, false))
        ">" -> if (a < 0.0) Cond.ALWAYS else Cond.of(
            Range(Double.NEGATIVE_INFINITY, false, -a, true),
            Range(a, true, Double.POSITIVE_INFINITY, false),
        )
        ">=" -> if (a <= 0.0) Cond.ALWAYS else Cond.of(
            Range(Double.NEGATIVE_INFINITY, false, -a, false),
            Range(a, false, Double.POSITIVE_INFINITY, false),
        )
        else -> null
    }

    private fun flipOp(op: String): String = when (op) {
        "<" -> ">"
        "<=" -> ">="
        ">" -> "<"
        ">=" -> "<="
        else -> op
    }

    /** 按顶层比较符切段：`1\le x<2` → (["1","x","2"], ["<=","<"])；`!` 单独出现拒绝 */
    private fun splitComparisons(s: String): Pair<List<String>, List<String>>? {
        val segs = ArrayList<String>(3)
        val ops = ArrayList<String>(2)
        var depth = 0
        var from = 0
        var i = 0
        while (i < s.length) {
            val c = s[i]
            when {
                c == '\\' -> {
                    val cmd = readCommand(s, i) ?: return null
                    i = cmd.second
                    continue
                }
                c == '{' || c == '(' || c == '[' -> depth++
                c == '}' || c == ')' || c == ']' -> depth--
                depth <= 0 && (c == '<' || c == '>' || c == '=' || c == '!') -> {
                    val two = i + 1 < s.length && s[i + 1] == '='
                    val op = when {
                        c == '!' -> if (two) "!=" else return null
                        c == '=' -> if (two) return null else "="
                        c == '<' -> if (two) "<=" else "<"
                        else -> if (two) ">=" else ">"
                    }
                    if (ops.size >= 2) return null
                    segs += s.substring(from, i)
                    ops += op
                    i += if (two) 2 else 1
                    from = i
                    continue
                }
            }
            i++
        }
        segs += s.substring(from)
        if (segs.size != ops.size + 1) return null
        if (segs.any { it.isEmpty() }) return null
        return segs to ops
    }

    /** 条件里的常量：`\frac12`、`-\pi/2`、`1`；含任何变量（p/q/n…）一律 null */
    private fun parseConst(tex: String): Double? {
        val t = tex.trim()
        if (t.isEmpty() || t.length > 120) return null
        val plain = toPlain(t) ?: return null
        val node = Parser(Tokenizer(plain).tokens()).parseAll() ?: return null
        if (collectVars(node).isNotEmpty()) return null
        val v = evalSafe(node, 0.0)
        return if (v.isFinite()) v else null
    }

    // ====================================================================
    // 二、LaTeX → 普通表达式
    // ====================================================================

    private val FUNC_ALIAS = mapOf(
        "arcsin" to "asin", "arccos" to "acos", "arctan" to "atan",
        "sin" to "sin", "cos" to "cos", "tan" to "tan", "cot" to "cot",
        "sec" to "sec", "csc" to "csc", "asin" to "asin", "acos" to "acos", "atan" to "atan",
        "sinh" to "sinh", "cosh" to "cosh", "tanh" to "tanh",
        "ln" to "ln", "lg" to "lg", "exp" to "exp", "abs" to "abs",
    )

    /** 直接丢弃的排版命令 */
    private val DROP_COMMANDS = setOf(
        "displaystyle", "textstyle", "scriptstyle", "scriptscriptstyle",
        "limits", "nolimits", "left", "right", "big", "Big", "bigg", "Bigg",
        "bigl", "bigr", "Bigl", "Bigr", "biggl", "biggr",
        "quad", "qquad", "thinspace", "enspace", "medspace", "thickspace",
    )

    /** 一律拒绝的命令（不属于一元显函数） */
    private val REJECT_COMMANDS = setOf(
        "int", "iint", "iiint", "oint", "prod", "coprod", "lim", "limsup", "liminf",
        "to", "rightarrow", "leftarrow", "Rightarrow", "Leftarrow", "leftrightarrow",
        "begin", "end", "le", "leq", "ge", "geq", "ne", "neq", "lt", "gt", "approx",
        "equiv", "sim", "cong", "in", "notin", "subset", "subseteq", "cup", "cap",
        "infty", "inf", "max", "min", "argmax", "argmin", "binom", "choose",
        "underbrace", "overbrace", "overline", "underline", "hat", "vec", "bar",
        "partial", "nabla", "forall", "exists", "cdots", "ldots", "dots", "vdots",
        "text", "textbf", "textit", "mathbb", "mathcal", "mathsf",
    )

    private fun toPlain(src: String): String? {
        val out = StringBuilder(src.length + 16)
        var i = 0
        while (i < src.length) {
            val c = src[i]
            if (c == '\\') {
                val (name, next) = readCommand(src, i) ?: return null
                i = next
                if (name.isEmpty()) {
                    // 单符号命令（\, \; \! \{ \} \| …）
                    val sym = if (i - 1 < src.length) src[i - 1] else return null
                    when (sym) {
                        ',', ';', ':', '!' -> out.append(' ')
                        ' ' -> out.append(' ')
                        '|' -> out.append('|')
                        '{', '}', '&', '%' -> return null
                        else -> return null
                    }
                    continue
                }
                i = emitCommand(name, src, i, out) ?: return null
                continue
            }
            when (c) {
                '{' -> {
                    val g = readGroup(src, i) ?: return null
                    val inner = toPlain(g.first) ?: return null
                    out.append('(').append(inner).append(')')
                    i = g.second
                }
                '}' -> return null
                '&', '=', '<', '>', '!', '@', '#', ';' -> return null
                else -> { out.append(c); i++ }
            }
        }
        var s = out.toString()
        s = foldAbs(s) ?: return null
        // 只保留表达式合法字符；出现任何可疑字符直接拒绝，避免画出错误曲线
        val filtered = StringBuilder(s.length)
        for (ch in s) {
            when {
                ch.code < 128 && ch.isLetterOrDigit() -> filtered.append(ch)
                ch in "+-*/^(),." -> filtered.append(ch)
                ch.isWhitespace() -> filtered.append(' ')
                else -> return null
            }
        }
        return filtered.toString().ifEmpty { null }
    }

    /** 读取 `\command`：返回 (命令名, 下一个下标)；单符号命令返回 ("", next) */
    private fun readCommand(s: String, start: Int): Pair<String, Int>? {
        if (start >= s.length || s[start] != '\\') return null
        var i = start + 1
        if (i >= s.length) return null
        if (!s[i].isLetter()) return "" to (i + 1)
        val from = i
        while (i < s.length && s[i].isLetter()) i++
        return s.substring(from, i) to i
    }

    /** 处理一个命令，返回消费到的下标；返回 null = 拒绝 */
    private fun emitCommand(name: String, src: String, start: Int, out: StringBuilder): Int? {
        when (name) {
            "sum" -> return emitSum(src, start, out)
            "mathrm", "mathit", "mathbf" -> return emitRoman(src, start, out)
            "operatorname" -> return emitOperatorName(src, start, out)
            "frac", "dfrac", "tfrac", "cfrac" -> {
                val a = readArgText(src, start) ?: return null
                val b = readArgText(src, a.second) ?: return null
                out.append("((").append(a.first).append(")/(").append(b.first).append("))")
                return b.second
            }
            "sqrt" -> {
                var i = skipSpaces(src, start)
                var n: String? = null
                if (i < src.length && src[i] == '[') {
                    val end = src.indexOf(']', i)
                    if (end < 0) return null
                    n = src.substring(i + 1, end)
                    i = end + 1
                }
                val a = readArgText(src, i) ?: return null
                val nPlain = n?.let { toPlain(it) }
                if (nPlain == null && n != null) return null
                if (nPlain == null) out.append(" sqrt(").append(a.first).append(")")
                else out.append(" (").append(a.first).append(")^(1/(").append(nPlain).append("))")
                return a.second
            }
            "cdot", "times", "ast", "star" -> { out.append('*'); return start }
            "div" -> { out.append('/'); return start }
            "pm" -> return null
            // 两侧补空格：`13^n\pi x` 若拼成 `13^npi x`，词法会把 npi 当多字母标识符拆成 n、p、i
            "pi" -> { out.append(" pi "); return start }
            "quad", "qquad", "thickspace", "medspace", "enspace", "thinspace" -> { out.append(' '); return start }
            "lfloor" -> { out.append(" floor("); return start }
            "rfloor" -> { out.append(')'); return start }
            "lceil" -> { out.append(" ceil("); return start }
            "rceil" -> { out.append(')'); return start }
            "vert", "lvert", "rvert", "mid", "lVert", "rVert", "Vert" -> { out.append('|'); return start }
            "left", "right", "big", "Big", "bigg", "Bigg", "bigl", "bigr", "Bigl", "Bigr", "biggl", "biggr" -> {
                // \left| / \right| 的分隔符保留；\left. 直接丢
                var i = start
                if (i < src.length && src[i] == '.') i++
                return i
            }
        }
        // 函数类
        val alias = FUNC_ALIAS[name]
        if (alias != null) return emitFunction(alias, src, start, out)
        if (name == "log") return emitLog(src, start, out)
        if (name in DROP_COMMANDS) return start
        if (name in REJECT_COMMANDS) return null
        // 未知命令：拒绝（宁可不出图，也不把 \foo 当变量画出错线）
        return null
    }

    /** `\mathrm{e}` / `\mathbf{x}`：只接受单个字母（e 仍按自然常数），其余一律拒绝 */
    private fun emitRoman(src: String, start: Int, out: StringBuilder): Int? {
        val i = skipSpaces(src, start)
        if (i >= src.length || src[i] != '{') return null
        val g = readGroup(src, i) ?: return null
        val inner = g.first.trim()
        // `\mathrm{dist}(A,\mathbb Z)`：0.9.6 允许用正体函数名写距离
        if (inner == "dist") return emitDist(src, g.second, out)
        if (inner.length != 1 || !inner[0].isLetter() || inner[0].code >= 128) return null
        // 两侧补空格，避免与相邻记号粘成 `xcos` / `13^npi` 这类多字母标识符
        out.append(' ').append(inner).append(' ')
        return g.second
    }

    /**
     * `\operatorname{dist}` / `\operatorname*{dist}`：0.9.6 只认 dist（到集合的距离）。
     * 其它 `\operatorname{f}` 一律拒绝——宁可不出图，也不把未知函数当变量画出错线。
     */
    private fun emitOperatorName(src: String, start: Int, out: StringBuilder): Int? {
        var i = skipSpaces(src, start)
        if (i < src.length && src[i] == '*') i++ // \operatorname*{dist}
        i = skipSpaces(src, i)
        if (i >= src.length || src[i] != '{') return null
        val g = readGroup(src, i) ?: return null
        if (g.first.trim() != "dist") return null
        return emitDist(src, g.second, out)
    }

    /**
     * `\operatorname{dist}(A, \mathbb Z)` → 普通表达式的 `dist(A)`。
     *
     * 语义 = 到最近整数的距离 |A − round(A)|（[Node.Fn] 里的 dist）。第二个参数只接受 ℤ 的
     * 几种写法（`\mathbb Z` / `\mathbb{Z}` / 渲染后的 `ℤ` / 裸 `Z`）；ℝ / ℚ / 区间等一律拒绝，
     * 因为那已经不是「到最近整数的距离」，画出来就是错的。
     */
    private fun emitDist(src: String, start: Int, out: StringBuilder): Int? {
        val i = skipSpaces(src, start)
        if (i >= src.length || src[i] != '(') return null
        val args = readParen(src, i) ?: return null
        val parts = splitTopLevelComma(args.first)
        if (parts.size != 2) return null
        val aPlain = toPlain(parts[0]) ?: return null
        if (aPlain.isBlank()) return null
        if (!isIntegerSetSpec(parts[1])) return null
        out.append(" dist(").append(aPlain).append(')')
        return args.second
    }

    /** 第二个参数是不是 ℤ：`\mathbb Z` / `\mathbb{Z}` / `\mathbb { Z }` / `ℤ` / `Z` */
    private fun isIntegerSetSpec(raw: String): Boolean {
        val t = raw.replace(" ", "").replace("\t", "")
            .replace("\\left", "").replace("\\right", "")
            .trim()
        return t == "Z" || t == "ℤ" || t == "\\mathbbZ" || t == "\\mathbb{Z}" || t == "\\mathbf{Z}"
    }

    /** 顶层逗号切分（`\frac{1}{2}`、`(x,0)` 里的逗号不算） */
    private fun splitTopLevelComma(s: String): List<String> {
        val parts = ArrayList<String>(2)
        var depth = 0
        var from = 0
        var i = 0
        while (i < s.length) {
            val c = s[i]
            when {
                c == '\\' -> i++
                c == '{' || c == '(' || c == '[' -> depth++
                c == '}' || c == ')' || c == ']' -> depth--
                depth <= 0 && c == ',' -> {
                    parts += s.substring(from, i)
                    from = i + 1
                }
            }
            i++
        }
        parts += s.substring(from)
        return parts
    }


    /**
     * `\sum_{n=a}^{b} body` → 普通表达式的 `sum(n,a,b,body)`。
     *
     * 普通表达式层已经有完整的四则/函数词法，求和只需要把「指标 + 上下界 + 被加项」
     * 翻译过去，真正的累加循环在 [Node.Sum] 里（项数在解析期就定死）。
     * 上界 `\infty`（含 `\inf` 与归一化后的 `∞`）编码成 `1/0`，由解析器识别为非有限界。
     */
    private fun emitSum(src: String, start: Int, out: StringBuilder): Int? {
        // 0) 允许 \sum\limits_{...} / \sum\nolimits
        var i = skipSpaces(src, start)
        while (i < src.length && src[i] == '\\') {
            val cmd = readCommand(src, i) ?: return null
            if (cmd.first != "limits" && cmd.first != "nolimits") break
            i = skipSpaces(src, cmd.second)
        }
        // 1) 下界 + 指标：_{n=0}
        if (i >= src.length || src[i] != '_') return null
        val sub = readScript(src, i + 1) ?: return null
        val spec = splitIndexSpec(sub.first) ?: return null
        i = skipSpaces(src, sub.second)
        // 2) 上界：^{\infty} / ^{4}
        if (i >= src.length || src[i] != '^') return null
        val sup = readScript(src, i + 1) ?: return null
        i = sup.second
        val hiPlain = if (isInfinitySpec(sup.first)) "1/0" else (toPlain(sup.first) ?: return null)
        // 3) 被加项：读到「当前层」结束
        val body = readSumBody(src, i) ?: return null
        // 前导空格：`x\sum…` 若拼成 `xsum(` 会被词法拆成 x、s、u、m
        out.append(" sum(")
            .append(spec.first)
            .append(',').append(spec.second)
            .append(',').append(hiPlain)
            .append(",(").append(body.first).append(')')
            .append(')')
        return body.second
    }

    /** `n=0` → ("n", "0")；指标必须是单个 ASCII 字母，且不能与 x / e 冲突 */
    private fun splitIndexSpec(spec: String): Pair<String, String>? {
        val t = spec.trim()
        val eq = t.indexOf('=')
        if (eq <= 0 || eq == t.length - 1) return null
        val idx = t.substring(0, eq).trim()
        if (idx.length != 1 || !idx[0].isLetter() || idx[0].code >= 128) return null
        if (idx == "x" || idx == "e") return null
        val loPlain = toPlain(t.substring(eq + 1)) ?: return null
        if (loPlain.isBlank()) return null
        return idx to loPlain
    }

    /** 上界是不是 ∞（`\infty` / `\inf`，归一化已经把 `∞` 换成 `\infty `） */
    private fun isInfinitySpec(spec: String): Boolean {
        var t = spec.replace(" ", "")
        while (t.startsWith("+")) t = t.substring(1)
        return t == "\\infty" || t == "\\inf" || t == "\\infin" || t == "\\infinity" || t == "infinity"
    }

    /**
     * 读求和号后面的被加项：一直读到「同一层」的结尾。
     *
     * 与 [readTermText] 的区别：**不在**顶层函数命令处断开——
     * `…\left(\frac12\right)^n\cos(13^n\pi x)` 里的 `\cos` 属于被加项，切掉就会画错；
     * 只有顶层 `+ - = , ;` 和包住求和的那个右括号才是边界。
     */
    private fun readSumBody(src: String, start: Int): Pair<String, Int>? {
        var i = skipSpaces(src, start)
        if (i >= src.length) return null
        val from = i
        var depth = 0
        var sawAnything = false
        while (i < src.length) {
            val c = src[i]
            when {
                c == '\\' -> {
                    val cmd = readCommand(src, i) ?: return null
                    sawAnything = true
                    i = cmd.second
                }
                c == '{' || c == '(' || c == '[' -> { depth++; sawAnything = true; i++ }
                c == '}' || c == ')' || c == ']' -> {
                    if (depth == 0) break // 求和被这个括号包住：被加项到此为止
                    depth--
                    i++
                }
                depth == 0 && (c == '+' || c == '-') -> {
                    if (!sawAnything) { i++; continue } // 开头的一元负号属于被加项
                    break
                }
                depth == 0 && (c == '=' || c == ',' || c == ';') -> break
                c.isWhitespace() -> i++
                else -> { sawAnything = true; i++ }
            }
        }
        if (!sawAnything) return null
        val raw = src.substring(from, i).trim()
        if (raw.isEmpty()) return null
        val plain = toPlain(raw) ?: return null
        if (plain.isBlank()) return null
        return plain to i
    }

    /** `\log` / `\log_{a}`：中文口径无底数即 log10 */
    private fun emitLog(src: String, start: Int, out: StringBuilder): Int? {
        var i = skipSpaces(src, start)
        var base: String? = null
        if (i < src.length && src[i] == '_') {
            val b = readScript(src, i + 1) ?: return null
            base = b.first
            i = b.second
        }
        val arg = readTermText(src, i) ?: return null
        if (base == null) {
            out.append(" lg(").append(arg.first).append(')')
        } else {
            val basePlain = toPlain(base) ?: return null
            out.append(" ((ln(").append(arg.first).append("))/(ln(").append(basePlain).append(")))")
        }
        return arg.second
    }

    /** 三角函数等：可选 `^幂`（后置幂，如 \sin^2 x）再读一个项作为参数 */
    private fun emitFunction(name: String, src: String, start: Int, out: StringBuilder): Int? {
        var i = skipSpaces(src, start)
        var power: String? = null
        if (i < src.length && src[i] == '^') {
            val p = readScript(src, i + 1) ?: return null
            power = p.first
            i = p.second
        }
        val arg = readTermText(src, i) ?: return null
        if (arg.first.isBlank()) return null
        val inner = arg.first
        if (power == null) {
            // 前导空格：`x\sin x` 若拼成 `xsin(` 会被词法拆成 x、s、i、n
            out.append(' ').append(name).append('(').append(inner).append(')')
            return arg.second
        }
        val p = toPlain(power) ?: return null
        val inverse = p.replace(" ", "") == "-1" && (name == "sin" || name == "cos" || name == "tan")
        if (inverse) {
            val inv = when (name) {
                "sin" -> "asin"; "cos" -> "acos"; else -> "atan"
            }
            out.append(' ').append(inv).append('(').append(inner).append(')')
        } else {
            out.append(" (").append(name).append('(').append(inner).append("))^(").append(p).append(')')
        }
        return arg.second
    }

    /** 读取一个参数：`{...}` / `(...)` / 一直到顶层 `+ - = , )` 或下一个函数命令的一段 */
    private fun readTermText(src: String, start: Int): Pair<String, Int>? {
        var i = skipSpaces(src, start)
        if (i >= src.length) return null
        val from = i
        var depth = 0
        var sawAnything = false
        while (i < src.length) {
            val c = src[i]
            when {
                c == '\\' -> {
                    val cmd = readCommand(src, i) ?: return null
                    val name = cmd.first
                    // 顶层的另一个函数/命令：参数到此为止（\sin x \cos x）
                    if (depth == 0 && sawAnything && (name in FUNC_ALIAS || name == "log" || name in setOf("frac", "dfrac", "tfrac", "cfrac", "sqrt"))) {
                        break
                    }
                    if (depth == 0 && !sawAnything && name.isEmpty()) return null
                    sawAnything = true
                    // 命令整体跳过（花括号层级由下面的通用扫描处理）
                    i = cmd.second
                    // `\frac{..}{..}` 这种带参数的命令：整体跳过一个参数组，避免误判层级
                    continue
                }
                c == '{' || c == '(' || c == '[' -> { depth++; sawAnything = true; i++ }
                c == '}' || c == ')' || c == ']' -> {
                    if (depth == 0) break
                    depth--
                    i++
                }
                depth == 0 && (c == '+' || c == '-' || c == '=' || c == ',' || c == ';') -> {
                    if (!sawAnything) { // 允许开头的一元负号
                        i++
                        continue
                    }
                    break
                }
                c == ' ' || c == '\t' -> i++
                else -> { sawAnything = true; i++ }
            }
        }
        if (!sawAnything) return null
        val raw = src.substring(from, i).trim()
        if (raw.isEmpty()) return null
        val plain = toPlain(raw) ?: return null
        return plain to i
    }

    /**
     * 读取一个参数：`{...}` / `(...)` 整体读，否则按 LaTeX 的「单记号」语义只取一个记号。
     *
     * 单记号语义是 `\frac12`（= 1/2）、`\frac\pi2`（= π/2）能正确解析的关键：
     * 之前把 `12` 当成一整项，`\frac12\right)` 直接解析失败（真实回答里的 Weierstrass 式子就卡在这）。
     */
    private fun readArgText(src: String, start: Int): Pair<String, Int>? {
        var i = skipSpaces(src, start)
        if (i >= src.length) return null
        if (src[i] == '{') {
            val g = readGroup(src, i) ?: return null
            val inner = toPlain(g.first) ?: return null
            return inner to g.second
        }
        if (src[i] == '(') {
            val g = readParen(src, i) ?: return null
            val inner = toPlain(g.first) ?: return null
            return inner to g.second
        }
        if (src[i] == '\\') {
            val cmd = readCommand(src, i) ?: return null
            if (cmd.first.isEmpty()) return null // `\,\frac` 之类：不当参数
            val sb = StringBuilder()
            val next = emitCommand(cmd.first, src, cmd.second, sb) ?: return null
            return sb.toString() to next
        }
        return src[i].toString() to (i + 1)
    }

    /** 读 `(...)`（支持嵌套），返回 (内容, 结束后下标)；用于 `\frac(x+1)(x-1)` 这类模型写法 */
    private fun readParen(s: String, start: Int): Pair<String, Int>? {
        if (start >= s.length || s[start] != '(') return null
        var depth = 0
        var i = start
        while (i < s.length) {
            when (s[i]) {
                '(' -> depth++
                ')' -> {
                    depth--
                    if (depth == 0) return s.substring(start + 1, i) to (i + 1)
                }
                '\\' -> i++
            }
            i++
        }
        return null
    }

    /** 读 `{...}`（支持嵌套），返回 (内容, 结束后下标) */
    private fun readGroup(s: String, start: Int): Pair<String, Int>? {
        if (start >= s.length || s[start] != '{') return null
        var depth = 0
        var i = start
        while (i < s.length) {
            when (s[i]) {
                '{' -> depth++
                '}' -> {
                    depth--
                    if (depth == 0) return s.substring(start + 1, i) to (i + 1)
                }
                '\\' -> i++
            }
            i++
        }
        return null
    }

    /** 读脚本（`^` / `_` 之后）：`{...}` 或单个记号 */
    private fun readScript(src: String, start: Int): Pair<String, Int>? {
        var i = skipSpaces(src, start)
        if (i >= src.length) return null
        if (src[i] == '{') {
            val g = readGroup(src, i) ?: return null
            return g.first to g.second
        }
        // 单个字符（含负号）
        if (src[i] == '-' || src[i] == '+') {
            val sign = src[i]
            val next = readScript(src, i + 1) ?: return null
            return (sign.toString() + next.first) to next.second
        }
        if (src[i] == '\\') {
            val cmd = readCommand(src, i) ?: return null
            if (cmd.first == "pi") return "pi" to cmd.second
            // \sum_{n=0}^\infty：不带花括号的 ∞ 也要能读出来（交给 emitSum 识别）
            if (cmd.first == "infty" || cmd.first == "inf") return "\\infty" to cmd.second
            return null
        }
        var j = i
        while (j < src.length && (src[j].isLetterOrDigit() || src[j] == '.')) j++
        if (j == i) return null
        return src.substring(i, j) to j
    }

    private fun skipSpaces(s: String, start: Int): Int {
        var i = start
        while (i < s.length && s[i].isWhitespace()) i++
        return i
    }

    /** `|x|` → `abs(x)`：从最内层成对转换（转不了就拒绝，不画错线） */
    private fun foldAbs(input: String): String? {
        var s = input
        repeat(16) {
            if (!s.contains('|')) return s
            val replaced = SafeRegex.of("\\|([^|]{1,200})\\|").replace(s) { m ->
                " abs(" + m.groupValues[1] + ")"
            }
            if (replaced == s) return null
            s = replaced
        }
        return if (s.contains('|')) null else s
    }

    // ====================================================================
    // 三、词法 / 语法
    // ====================================================================

    private sealed interface Tok {
        data class Num(val v: Double) : Tok
        data class Id(val s: String) : Tok
        data class Op(val c: Char) : Tok
        object LParen : Tok
        object RParen : Tok
        /** 求和节点 `sum(idx,lo,hi,body)` 的参数分隔符（普通数学表达式里不该出现） */
        object Comma : Tok
    }

    private val FUNCS = setOf(
        "sin", "cos", "tan", "cot", "sec", "csc", "asin", "acos", "atan",
        "sinh", "cosh", "tanh", "ln", "lg", "log", "exp", "sqrt", "abs",
        "floor", "ceil", "round", "sign",
        /** 到最近整数的距离（0.9.6）：[emitDist] 生成的内部语法，供 [Parser] 识别 */
        "dist",
        /** 求和（0.9.5）：[emitSum] 生成的内部语法，供 [Parser] 识别 */
        "sum",
    )

    private class Tokenizer(private val expr: String) {

        fun tokens(): List<Tok> {
            val out = ArrayList<Tok>(expr.length)
            var i = 0
            while (i < expr.length) {
                val c = expr[i]
                when {
                    c.isWhitespace() -> i++
                    c.isDigit() || (c == '.' && i + 1 < expr.length && expr[i + 1].isDigit()) -> {
                        var j = i
                        var dot = false
                        while (j < expr.length && (expr[j].isDigit() || (expr[j] == '.' && !dot))) {
                            if (expr[j] == '.') dot = true
                            j++
                        }
                        out += Tok.Num(expr.substring(i, j).toDoubleOrNull() ?: 0.0)
                        i = j
                    }
                    c.isLetter() && c.code < 128 -> {
                        var j = i
                        while (j < expr.length && expr[j].isLetter() && expr[j].code < 128) j++
                        val name = expr.substring(i, j)
                        i = j
                        when {
                            name in FUNCS -> out += Tok.Id(name)
                            name == "pi" -> out += Tok.Id("pi")
                            name == "e" -> out += Tok.Id("e")
                            // 多字母未知标识符（xy / kx）：拆成单字母变量，交给「多自变量」检查去拒绝
                            else -> name.forEach { ch -> out += Tok.Id(ch.toString()) }
                        }
                    }
                    c == '(' || c == '[' -> { out += Tok.LParen; i++ }
                    c == ')' || c == ']' -> { out += Tok.RParen; i++ }
                    c == ',' -> { out += Tok.Comma; i++ }
                    c in "+-*/^" -> { out += Tok.Op(c); i++ }
                    else -> return emptyList() // 出现非法字符：整体拒绝
                }
            }
            return out
        }
    }

    /**
     * 求和指标的绑定链（嵌套求和最多 2 层）。用可变的 `value` 复用同一个对象：
     * 720 个采样点 × 每项改一次值，不产生 per-term 垃圾。
     */
    private class Env(val name: String, var value: Double, val next: Env?) {
        fun lookup(n: String): Double? {
            var e: Env? = this
            while (e != null) {
                if (e.name == n) return e.value
                e = e.next
            }
            return null
        }
    }

    private sealed interface Node {
        /** @param env 求和指标绑定（顶层为 null）；[Var] 只在 env 里找不到时才落到自变量 x */
        fun eval(x: Double, env: Env?): Double

        data class Num(val v: Double) : Node {
            override fun eval(x: Double, env: Env?) = v
        }

        data class Var(val name: String) : Node {
            override fun eval(x: Double, env: Env?): Double = when (name) {
                "pi" -> Math.PI
                "e" -> Math.E
                else -> env?.lookup(name) ?: x
            }
        }

        data class Bin(val op: Char, val a: Node, val b: Node) : Node {
            override fun eval(x: Double, env: Env?): Double {
                val l = a.eval(x, env)
                val r = b.eval(x, env)
                return when (op) {
                    '+' -> l + r
                    '-' -> l - r
                    '*' -> l * r
                    '/' -> l / r
                    '^' -> pow(l, r)
                    else -> Double.NaN
                }
            }
        }

        data class Neg(val a: Node) : Node {
            override fun eval(x: Double, env: Env?) = -a.eval(x, env)
        }

        /**
         * 求和节点（0.9.5）。项数在解析期就定死（[from]..[to]），求值只是一层循环，
         * 不会加深调用栈、也不会在采样时算无穷项；[infinite] / [truncated] 只用于生成
         * 用户可见的近似说明（[Analysis.approxNote]）。
         */
        data class Sum(
            val idx: String,
            val from: Int,
            val to: Int,
            val infinite: Boolean,
            val truncated: Boolean,
            val body: Node,
        ) : Node {
            override fun eval(x: Double, env: Env?): Double {
                if (to < from) return 0.0
                // 复用同一个绑定对象，逐项改 value：720 个采样点 × 12 项不产生垃圾
                val bound = Env(idx, from.toDouble(), env)
                var acc = 0.0
                var k = from
                while (k <= to) {
                    bound.value = k.toDouble()
                    val term = body.eval(x, bound)
                    if (!term.isFinite()) return Double.NaN
                    acc += term
                    k++
                }
                return acc
            }
        }

        data class Fn(val name: String, val arg: Node) : Node {
            override fun eval(x: Double, env: Env?): Double {
                val v = arg.eval(x, env)
                return when (name) {
                    "sin" -> Math.sin(v)
                    "cos" -> Math.cos(v)
                    "tan" -> Math.tan(v)
                    "cot" -> {
                        val t = Math.tan(v)
                        if (t == 0.0) Double.NaN else 1.0 / t
                    }
                    "sec" -> 1.0 / Math.cos(v)
                    "csc" -> 1.0 / Math.sin(v)
                    "asin" -> if (v < -1 || v > 1) Double.NaN else Math.asin(v)
                    "acos" -> if (v < -1 || v > 1) Double.NaN else Math.acos(v)
                    "atan" -> Math.atan(v)
                    "sinh" -> Math.sinh(v)
                    "cosh" -> Math.cosh(v)
                    "tanh" -> Math.tanh(v)
                    "ln" -> if (v <= 0) Double.NaN else Math.log(v)
                    "log" -> if (v <= 0) Double.NaN else Math.log10(v)
                    "lg" -> if (v <= 0) Double.NaN else Math.log10(v)
                    "exp" -> Math.exp(v)
                    "sqrt" -> if (v < 0) Double.NaN else Math.sqrt(v)
                    "abs" -> Math.abs(v)
                    "floor" -> Math.floor(v)
                    "ceil" -> Math.ceil(v)
                    "round" -> Math.round(v).toDouble()
                    "sign" -> Math.signum(v)
                    // |A − round(A)|：用 floor(v+0.5) 而不是 Math.round，避免大数溢出成 Long.MAX
                    "dist" -> Math.abs(v - Math.floor(v + 0.5))
                    else -> Double.NaN
                }
            }
        }

        /**
         * 分段函数（0.9.6）：按顺序取第一个命中的分支；都不命中返回 NaN，
         * 绘图端既有 jump-break 会在 NaN 处断开（见 FunctionPlotDialog 采样循环）。
         */
        data class Piecewise(val branches: List<Branch>) : Node {
            override fun eval(x: Double, env: Env?): Double {
                for (b in branches) {
                    if (b.cond.test(x)) return b.expr.eval(x, env)
                }
                return Double.NaN
            }
        }
    }

    private fun pow(base: Double, exp: Double): Double {
        if (base == 0.0 && exp < 0) return Double.NaN
        val r = Math.pow(base, exp)
        return if (r.isFinite()) r else if (base < 0 && exp == Math.floor(exp)) r else Double.NaN
    }

    private class Parser(private val t: List<Tok>) {
        private var p = 0

        /** 语法递归深度（契约：> 64 拒绝），在 [expr] 处计数 */
        private var depth = 0

        /** 当前所处的求和层数（契约：最多 2 层） */
        private var sumDepth = 0

        /** 当前求和路径上各层项数的乘积（用于总项数预算 [MAX_TOTAL_TERMS]） */
        private var pathTerms = 1

        fun parseAll(): Node? {
            if (t.isEmpty()) return null
            val node = expr() ?: return null
            if (p != t.size) return null // 有剩余记号：括号不匹配等 → 拒绝
            return node
        }

        private fun peek(): Tok? = t.getOrNull(p)
        private fun next(): Tok? = t.getOrNull(p).also { if (it != null) p++ }

        private fun expr(): Node? {
            if (depth >= MAX_PARSE_DEPTH) return null
            depth++
            try {
                var left = term() ?: return null
                while (true) {
                    val tk = peek()
                    if (tk is Tok.Op && (tk.c == '+' || tk.c == '-')) {
                        next()
                        val right = term() ?: return null
                        left = Node.Bin(tk.c, left, right)
                    } else {
                        return left
                    }
                }
            } finally {
                depth--
            }
        }

        private fun term(): Node? {
            var left = unary() ?: return null
            while (true) {
                val tk = peek()
                when {
                    tk is Tok.Op && (tk.c == '*' || tk.c == '/') -> {
                        next()
                        val right = unary() ?: return null
                        left = Node.Bin(tk.c, left, right)
                    }
                    // 隐式乘法：2x、2(x+1)、(x+1)(x-1)、x sin x
                    tk is Tok.Num || tk is Tok.Id || tk is Tok.LParen -> {
                        val right = unary() ?: return null
                        left = Node.Bin('*', left, right)
                    }
                    else -> return left
                }
            }
        }

        private fun unary(): Node? {
            val tk = peek()
            if (tk is Tok.Op && (tk.c == '-' || tk.c == '+')) {
                next()
                val n = unary() ?: return null
                return if (tk.c == '-') Node.Neg(n) else n
            }
            return power()
        }

        private fun power(): Node? {
            val base = atom() ?: return null
            val tk = peek()
            if (tk is Tok.Op && tk.c == '^') {
                next()
                val e = unary() ?: return null
                return Node.Bin('^', base, e)
            }
            return base
        }

        private fun atom(): Node? {
            val tk = next() ?: return null
            return when (tk) {
                is Tok.Num -> Node.Num(tk.v)
                is Tok.LParen -> {
                    val inner = expr() ?: return null
                    if (peek() !is Tok.RParen) return null // 括号不匹配：拒绝
                    next()
                    inner
                }
                is Tok.Id -> {
                    if (tk.s == "sum") return sumNode()
                    if (tk.s in FUNCS) {
                        // 后置幂：\sin^2 x / \sin^{-1} x
                        var exp: Node? = null
                        val nt = peek()
                        if (nt is Tok.Op && nt.c == '^') {
                            next()
                            exp = unary() ?: return null
                        }
                        val arg = functionArg() ?: return null
                        if (exp == null) {
                            Node.Fn(tk.s, arg)
                        } else if (isMinusOne(exp) && (tk.s == "sin" || tk.s == "cos" || tk.s == "tan")) {
                            Node.Fn(if (tk.s == "sin") "asin" else if (tk.s == "cos") "acos" else "atan", arg)
                        } else {
                            Node.Bin('^', Node.Fn(tk.s, arg), exp)
                        }
                    } else {
                        Node.Var(tk.s)
                    }
                }
                is Tok.RParen -> null
                is Tok.Comma -> null
                is Tok.Op -> null
            }
        }

        /**
         * `sum(idx,lo,hi,body)`（[emitSum] 生成）→ [Node.Sum]。
         *
         * 约束（宁可不出图，也不画出错的曲线）：
         * - 上下界必须是常量（不含任何变量），且落在整数上；空区间（下界 > 上界）拒绝；
         * - 指标变量单个字母，不能叫 x（与自变量冲突）或 e（自然常数）；
         * - 嵌套最多 2 层；∞ 截断 [SUM_TERMS] 项，有限和超过 [MAX_SUM_TERMS] 项截断成近似；
         * - 整条表达式所有求和项数的乘积 ≤ [MAX_TOTAL_TERMS]（超出按近似截断），
         *   所以 `\sum_{n=0}^{1000000}` 只会算 256 项，采样点再乘也不会爆。
         */
        private fun sumNode(): Node? {
            if (next() !is Tok.LParen) return null
            val idTok = next()
            if (idTok !is Tok.Id) return null
            val idx = idTok.s
            if (idx.length != 1 || idx == "x" || idx == "e") return null
            if (next() !is Tok.Comma) return null
            val loNode = expr() ?: return null
            if (next() !is Tok.Comma) return null
            val hiNode = expr() ?: return null
            if (next() !is Tok.Comma) return null
            // 界必须是常量：界里出现变量（含自变量）就没法在采样前定死项数
            if (collectVars(loNode).isNotEmpty() || collectVars(hiNode).isNotEmpty()) return null
            val loVal = loNode.eval(0.0, null)
            val hiVal = hiNode.eval(0.0, null)
            if (!loVal.isFinite()) return null
            val infinite = hiVal == Double.POSITIVE_INFINITY
            if (!infinite && !hiVal.isFinite()) return null
            if (Math.abs(loVal) > 1e6 || (!infinite && Math.abs(hiVal) > 1e6)) return null
            if (Math.abs(loVal - Math.round(loVal)) > 1e-9) return null
            if (!infinite && Math.abs(hiVal - Math.round(hiVal)) > 1e-9) return null
            val from = Math.round(loVal).toInt()
            val wanted = if (infinite) {
                SUM_TERMS
            } else {
                val last = Math.round(hiVal).toInt()
                if (last < from) return null // 空求和区间：不是有意义的函数
                last - from + 1
            }
            var terms = wanted
            var truncated = false
            if (terms > MAX_SUM_TERMS) {
                terms = MAX_SUM_TERMS
                truncated = true
            }
            // 总项数预算：本层最多还能摊到多少项（嵌套时内层先算，外层按剩余预算收口）
            val allowed = (MAX_TOTAL_TERMS / pathTerms).coerceAtLeast(1)
            if (terms > allowed) {
                terms = allowed
                truncated = true
            }
            if (sumDepth >= 2) return null // 嵌套超过 2 层
            val outerPath = pathTerms
            pathTerms = outerPath * terms
            sumDepth++
            val body = try {
                expr()
            } finally {
                sumDepth--
                pathTerms = outerPath
            }
            if (body == null) return null
            if (next() !is Tok.RParen) return null
            return Node.Sum(idx, from, from + terms - 1, infinite, truncated, body)
        }

        /** 函数参数：括号优先；否则吸收一个因子，纯数字再顺带吸收紧随的变量（sin 2x） */
        private fun functionArg(): Node? {
            val tk = peek()
            if (tk is Tok.LParen) {
                next()
                val inner = expr() ?: return null
                if (peek() !is Tok.RParen) return null
                next()
                return inner
            }
            val first = power() ?: return null
            if (first is Node.Num) {
                val nx = peek()
                if (nx is Tok.Id || nx is Tok.Num || nx is Tok.LParen) {
                    val second = power() ?: return null
                    return Node.Bin('*', first, second)
                }
            }
            return first
        }

        private fun isMinusOne(n: Node): Boolean = when (n) {
            is Node.Neg -> n.a is Node.Num && (n.a as Node.Num).v == 1.0
            is Node.Num -> n.v == -1.0
            else -> false
        }
    }

    /**
     * 解析后的函数体：AST + 自由变量 + 供调试/单测的普通表达式文本。
     *
     * 0.9.6 起 `\begin{cases}` 走独立解析路径（[parseCases]），不再强行走 [toPlain]；
     * 其余表达式仍是「先转普通表达式，再走词法/语法」。
     */
    private class Body(val node: Node, val vars: Set<String>, val plain: String)

    private fun parseBody(body: String): Body? {
        if (body.contains(CASES_BEGIN)) {
            val cases = parseCases(body) ?: return null
            val node = cases.first
            val vars = collectVars(node)
            // 分支里只允许出现 x：任何别的字母（p/q/n/C…）都按「未知符号」整体拒绝
            // （[Node.Var] 求值会兜底成 x，这里绝不能放行，否则画出来是错的）
            if (vars.any { it != "x" }) return null
            // 全常值分支（阶跃函数）同样以 x 为自变量
            return Body(node, if (vars.isEmpty()) setOf("x") else vars, cases.second)
        }
        val plain = toPlain(body) ?: return null
        val node = Parser(Tokenizer(plain).tokens()).parseAll() ?: return null
        return Body(node, collectVars(node), plain)
    }

    /** 自由变量：不含常数 pi/e，也不含被求和绑定的指标变量（n 不是自变量） */
    private fun collectVars(node: Node): Set<String> {
        val out = mutableSetOf<String>()
        fun walk(n: Node, bound: Set<String>) {
            when (n) {
                is Node.Var -> if (n.name != "pi" && n.name != "e" && n.name !in bound) out += n.name
                is Node.Neg -> walk(n.a, bound)
                is Node.Bin -> { walk(n.a, bound); walk(n.b, bound) }
                is Node.Fn -> walk(n.arg, bound)
                is Node.Sum -> walk(n.body, bound + n.idx)
                is Node.Piecewise -> n.branches.forEach { walk(it.expr, bound) }
                is Node.Num -> {}
            }
        }
        walk(node, emptySet())
        return out
    }

    private class Feature(
        var trig: Boolean = false,
        var log: Boolean = false,
        var exp: Boolean = false,
        var sqrt: Boolean = false,
    )

    private fun inspect(node: Node): Feature {
        val f = Feature()
        fun walk(n: Node) {
            when (n) {
                is Node.Fn -> {
                    when (n.name) {
                        "sin", "cos", "tan", "cot", "sec", "csc", "asin", "acos", "atan",
                        "sinh", "cosh", "tanh" -> f.trig = true
                        "ln", "lg", "log" -> f.log = true
                        "exp" -> f.exp = true
                        "sqrt" -> f.sqrt = true
                    }
                    walk(n.arg)
                }
                is Node.Bin -> { walk(n.a); walk(n.b) }
                is Node.Neg -> walk(n.a)
                is Node.Sum -> walk(n.body)
                is Node.Piecewise -> n.branches.forEach { walk(it.expr) }
                else -> {}
            }
        }
        walk(node)
        return f
    }

    /**
     * 级数近似说明（0.9.5）：弹窗标题下用 11sp 灰字显示，让用户知道画的是近似值。
     * 没有求和 / 没有截断时返回 null（不占位）。
     */
    private fun approximateNote(node: Node): String? {
        var infTerms = -1
        var cutTerms = -1
        fun walk(n: Node) {
            when (n) {
                is Node.Sum -> {
                    val terms = n.to - n.from + 1
                    if (n.infinite && infTerms < 0) infTerms = terms
                    if (n.truncated) cutTerms = Math.max(cutTerms, terms)
                    walk(n.body)
                }
                is Node.Bin -> { walk(n.a); walk(n.b) }
                is Node.Neg -> walk(n.a)
                is Node.Fn -> walk(n.arg)
                is Node.Piecewise -> n.branches.forEach { walk(it.expr) }
                else -> {}
            }
        }
        walk(node)
        val parts = ArrayList<String>(2)
        if (infTerms > 0) parts += "无穷级数取前 $infTerms 项近似"
        if (cutTerms > 0) parts += "求和项数过多，只取前 $cutTerms 项"
        return if (parts.isEmpty()) null else parts.joinToString("；")
    }

    /** 采样自检：在可绘范围内一个有限值都没有，就不是函数（避免 `\ln(-1)` 这类空图） */
    private fun probeFinite(fn: (Double) -> Double): Boolean {
        val probes = ArrayList<Double>(64)
        var x = -10.0
        while (x <= 10.0) { probes += x; x += 0.5 }
        for (p in listOf(0.25, 1.5, 2.5, -0.5, 100.0, -100.0, 1000.0, -1000.0, 1e-3)) probes += p
        for (v in probes) {
            val y = try { fn(v) } catch (t: Throwable) { Double.NaN }
            if (y.isFinite()) return true
        }
        return false
    }

    private fun evalSafe(node: Node, x: Double): Double = try {
        node.eval(x, null)
    } catch (t: Throwable) {
        Double.NaN
    }

    private fun suggestRange(domain: Domain?, f: Feature): Pair<Double, Double> {
        if (domain != null && domain.lo.isFinite() && domain.hi.isFinite() && domain.hi > domain.lo) {
            return domain.lo to domain.hi
        }
        return when {
            f.log -> 0.05 to 12.0
            f.trig -> -2 * Math.PI to 2 * Math.PI
            f.exp -> -4.0 to 4.0
            f.sqrt -> -2.0 to 10.0
            else -> -6.0 to 6.0
        }
    }
}
