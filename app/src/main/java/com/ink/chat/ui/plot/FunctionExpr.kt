package com.ink.chat.ui.plot

/**
 * 函数表达式解析器（M6.1「函数图像」）。
 *
 * 目标：把 AI 回答里的 LaTeX 函数（`f(x)=x^2-2x`、`y=\sin x+\frac{1}{x}`）转成可绘图的
 * 一元函数 y = f(x)。纯 Kotlin、零依赖，可直接单测。
 *
 * 支持：
 * - 四则运算、乘方、括号，隐式乘法（`2x`、`2(x+1)`、`x\sin x`）；
 * - 函数：sin cos tan cot asin acos atan sinh cosh tanh ln log lg exp sqrt abs floor ceil round sign；
 * - 常量：pi、e；
 * - 常见 LaTeX：\frac \sqrt \left \right \cdot \times \div \pi 以及希腊前缀清理。
 *
 * 不支持（返回 null，界面不显示画图入口）：多元函数、分段讨论、带上下标的特殊符号。
 */
object FunctionExpr {

    // —— 对外接口 ——

    /** 尝试把一段 LaTeX 转成可求值函数；失败返回 null（绝不抛异常给 UI） */
    fun compile(tex: String): ((Double) -> Double)? = try {
        val expr = latexToExpr(tex)
        if (expr == null) null else compilePlain(expr)
    } catch (t: Throwable) {
        null
    }

    /** 只做「LaTeX → 普通表达式」预处理（不含解析） */
    fun latexToExpr(tex: String): String? {
        val body = stripDefinition(tex) ?: return null
        var s = body.trim()
        if (s.isEmpty()) return null
        s = replaceFrac(s)
        s = replaceSqrt(s)
        s = s.replace("\\left", "").replace("\\right", "")
            .replace("\\bigl", "").replace("\\bigr", "")
            .replace("\\,", " ").replace("\\;", " ").replace("\\!", "")
            .replace("\\quad", " ").replace("\\qquad", " ").replace("~", " ")
        s = s.replace("\\cdot", "*").replace("\\times", "*").replace("\\ast", "*")
            .replace("·", "*").replace("×", "*").replace("∗", "*")
        s = s.replace("\\div", "/").replace("÷", "/")
        s = s.replace("\\pi", "pi").replace("π", "pi")
        s = s.replace("\\infty", "inf")
        listOf(
            "\\sin" to "sin", "\\cos" to "cos", "\\tan" to "tan", "\\cot" to "cot",
            "\\arcsin" to "asin", "\\arccos" to "acos", "\\arctan" to "atan",
            "\\sinh" to "sinh", "\\cosh" to "cosh", "\\tanh" to "tanh",
            "\\ln" to "ln", "\\log" to "log", "\\lg" to "lg", "\\exp" to "exp",
            "\\sqrt" to "sqrt", "\\abs" to "abs",
            "\\le", "\\leq", "\\ge", "\\geq", "\\ne", "\\neq", "\\approx", "\\equiv",
        )
        s = s.replace("\\le", "").replace("\\leq", "").replace("\\ge", "").replace("\\geq", "")
            .replace("\\ne", "").replace("\\neq", "").replace("\\approx", "").replace("\\equiv", "")
        // 函数名（去掉反斜杠即可，解析器认识 sin/cos/ln…）
        s = s.replace(Regex("\\\\(sin|cos|tan|cot|arcsin|arccos|arctan|sinh|cosh|tanh|ln|log|lg|exp|sqrt|abs)")) {
            it.groupValues[1]
        }
        // 下标（x_1 / a_{n}）对绘图没有意义，直接去掉
        s = s.replace(Regex("_\\{[^}]*\\}"), "").replace(Regex("_[A-Za-z0-9]"), "")
        // ^{...} → ^(...)
        s = s.replace(Regex("\\^\\{([^{}]*)\\}"), "^($1)")
        s = s.replace("{", "(").replace("}", ")")
        s = s.replace("≤", "<=").replace("≥", ">=").replace("≠", "!=")
        // |x| → abs(x)：竖线不是合法运算字符，先配对转换
        s = s.replace("\\left|", "|").replace("\\right|", "|")
            .replace("\\vert", "|").replace("\\mid", "|").replace("\\lvert", "|").replace("\\rvert", "|")
        repeat(3) {
            val replaced = Regex("""\|([^|]{1,80})\|""").replace(s) { "abs(" + it.groupValues[1] + ")" }
            if (replaced == s) return@repeat
            s = replaced
        }
        // 只保留表达式里合法的字符，避免 \text{…} 之类的残留把解析搞崩
        s = s.filter { it.isLetterOrDigit() || it in "+-*/^().  \t" }
        s = s.replace(Regex("\\s+"), " ").trim()
        if (s.isEmpty()) return null
        return s
    }

    /** 「普通表达式 → 可求值函数」 */
    fun compilePlain(expr: String): ((Double) -> Double)? {
        return try {
            val parser = Parser(tokenize(expr))
            val node = parser.parseAll() ?: return null
            // 含两个以上自变量（x、y…）或纯常数：都不是 y=f(x)，不提供画图
            if (parser.vars.size != 1) return null
            val fn: (Double) -> Double = { x -> node.eval(x) }
            // 自检：至少在一个点上能得到有限值，否则多半不是函数表达式
            val probe = listOf(0.0, 1.0, 0.5, -1.0, 2.0)
            val anyFinite = probe.any { runCatching { fn(it).isFinite() }.getOrDefault(false) }
            if (anyFinite) fn else null
        } catch (t: Throwable) {
            null
        }
    }

    /** 表达式里是否只有一个自变量 x（用于判断能不能画图） */
    fun looksPlottable(tex: String): Boolean = compile(tex) != null

    // —— 预处理的内部实现 ——

    /** 去掉 `f(x)=` / `y=` 之类的定义前缀，取出右侧表达式；没有等号时原样返回 */
    private fun stripDefinition(tex: String): String? {
        var s = tex.trim()
        s = s.removePrefix("$$").removeSuffix("$$")
            .removePrefix("$").removeSuffix("$").trim()
        if (s.isEmpty()) return null
        val eq = s.indexOf('=')
        if (eq >= 0) {
            val lhs = s.substring(0, eq).trim()
            // 只有左侧像「f(x)」「y」「g(t)」时才截断
            if (lhs.length <= 12 && lhs.all { it.isLetter() || it in "() " }) {
                s = s.substring(eq + 1).trim()
            }
        }
        return s.ifEmpty { null }
    }

    /** `\frac{A}{B}` → `((A)/(B))`（支持嵌套） */
    private fun replaceFrac(input: String): String {
        var s = input
        while (true) {
            val idx = s.indexOf("\\frac")
            if (idx < 0) return s
            var i = idx + 5
            val a = readGroup(s, i) ?: return s
            i = a.second
            val b = readGroup(s, i) ?: return s
            s = s.substring(0, idx) + "((" + a.first + ")/(" + b.first + "))" + s.substring(b.second)
        }
    }

    /** `\sqrt[n]{A}` / `\sqrt{A}` */
    private fun replaceSqrt(input: String): String {
        var s = input
        while (true) {
            val idx = s.indexOf("\\sqrt")
            if (idx < 0) return s
            var i = idx + 5
            var n: String? = null
            if (i < s.length && s[i] == '[') {
                val end = s.indexOf(']', i)
                if (end > i) {
                    n = s.substring(i + 1, end)
                    i = end + 1
                }
            }
            val g = readGroup(s, i) ?: return s
            val body = if (n == null) {
                "sqrt(" + g.first + ")"
            } else {
                "(" + g.first + ")^(1/(" + n + "))"
            }
            s = s.substring(0, idx) + body + s.substring(g.second)
        }
    }

    /** 读取 `{…}` 组，返回 (内容, 结束下标)；未命中返回 null */
    private fun readGroup(s: String, start: Int): Pair<String, Int>? {
        if (start >= s.length) return null
        if (s[start] != '{') {
            // 单个字符参数：\frac12
            return s[start].toString() to start + 1
        }
        var depth = 0
        var i = start
        while (i < s.length) {
            when (s[i]) {
                '{' -> depth++
                '}' -> {
                    depth--
                    if (depth == 0) return s.substring(start + 1, i) to i + 1
                }
            }
            i++
        }
        return null
    }

    // —— 词法分析 ——

    private sealed interface Tok {
        data class Num(val v: Double) : Tok
        data class Id(val s: String) : Tok
        data class Op(val c: Char) : Tok
        object LParen : Tok
        object RParen : Tok
    }

    private val FUNCS = setOf(
        "sin", "cos", "tan", "cot", "sec", "csc", "asin", "acos", "atan",
        "sinh", "cosh", "tanh", "ln", "log", "lg", "exp", "sqrt", "abs",
        "floor", "ceil", "round", "sign",
    )

    private fun tokenize(expr: String): List<Tok> {
        val out = mutableListOf<Tok>()
        var i = 0
        while (i < expr.length) {
            val c = expr[i]
            when {
                c.isWhitespace() -> i++
                c.isDigit() || (c == '.' && i + 1 < expr.length && expr[i + 1].isDigit()) -> {
                    var j = i
                    while (j < expr.length && (expr[j].isDigit() || expr[j] == '.')) j++
                    out += Tok.Num(expr.substring(i, j).toDoubleOrNull() ?: 0.0)
                    i = j
                }
                c.isLetter() -> {
                    var j = i
                    while (j < expr.length && expr[j].isLetter()) j++
                    var name = expr.substring(i, j)
                    // 贪婪匹配失败时退到逐字符（例如 "xy" → x, y）
                    while (name.length > 1 && name !in FUNCS && name !in setOf("pi", "e", "x")) {
                        name = name.dropLast(1)
                        j--
                    }
                    out += Tok.Id(name)
                    i = j
                }
                c == '(' || c == '[' -> { out += Tok.LParen; i++ }
                c == ')' || c == ']' -> { out += Tok.RParen; i++ }
                c in "+-*/^" -> { out += Tok.Op(c); i++ }
                else -> i++ // 其它字符（逗号等）直接忽略
            }
        }
        return out
    }

    // —— 语法分析（递归下降）——

    private sealed interface Node {
        fun eval(x: Double): Double

        data class Num(val v: Double) : Node {
            override fun eval(x: Double) = v
        }

        data class Var(val name: String) : Node {
            override fun eval(x: Double) = when (name) {
                "pi" -> Math.PI
                "e" -> Math.E
                else -> x
            }
        }

        data class Bin(val op: Char, val a: Node, val b: Node) : Node {
            override fun eval(x: Double): Double {
                val l = a.eval(x)
                val r = b.eval(x)
                return when (op) {
                    '+' -> l + r
                    '-' -> l - r
                    '*' -> l * r
                    '/' -> l / r
                    '^' -> Math.pow(l, r)
                    else -> Double.NaN
                }
            }
        }

        data class Neg(val a: Node) : Node {
            override fun eval(x: Double) = -a.eval(x)
        }

        data class Fn(val name: String, val arg: Node) : Node {
            override fun eval(x: Double): Double {
                val v = arg.eval(x)
                return when (name) {
                    "sin" -> Math.sin(v)
                    "cos" -> Math.cos(v)
                    "tan" -> Math.tan(v)
                    "cot" -> 1.0 / Math.tan(v)
                    "sec" -> 1.0 / Math.cos(v)
                    "csc" -> 1.0 / Math.sin(v)
                    "asin" -> Math.asin(v)
                    "acos" -> Math.acos(v)
                    "atan" -> Math.atan(v)
                    "sinh" -> Math.sinh(v)
                    "cosh" -> Math.cosh(v)
                    "tanh" -> Math.tanh(v)
                    "ln" -> Math.log(v)
                    "log", "lg" -> if (name == "lg") Math.log10(v) else Math.log(v)
                    "exp" -> Math.exp(v)
                    "sqrt" -> Math.sqrt(v)
                    "abs" -> Math.abs(v)
                    "floor" -> Math.floor(v)
                    "ceil" -> Math.ceil(v)
                    "round" -> Math.round(v).toDouble()
                    "sign" -> Math.signum(v)
                    else -> Double.NaN
                }
            }
        }
    }

    private class Parser(private val t: List<Tok>) {
        private var p = 0

        /** 出现过的自变量名（不含 pi / e 常量） */
        val vars = mutableSetOf<String>()

        fun parseAll(): Node? = expr()

        private fun peek(): Tok? = t.getOrNull(p)
        private fun next(): Tok? = t.getOrNull(p).also { if (it != null) p++ }

        private fun expr(): Node? {
            var left = term() ?: return null
            while (true) {
                val tk = peek()
                if (tk is Tok.Op && (tk.c == '+' || tk.c == '-')) {
                    next()
                    val right = term() ?: return left
                    left = Node.Bin(tk.c, left, right)
                } else {
                    return left
                }
            }
        }

        private fun term(): Node? {
            var left = unary() ?: return null
            while (true) {
                val tk = peek()
                when {
                    tk is Tok.Op && (tk.c == '*' || tk.c == '/') -> {
                        next()
                        val right = unary() ?: return left
                        left = Node.Bin(tk.c, left, right)
                    }
                    // 隐式乘法：2x、2(x+1)、(x+1)(x-1)、x sin x
                    tk is Tok.Num || tk is Tok.Id || tk is Tok.LParen -> {
                        val right = unary() ?: return left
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
                val exp = unary() ?: return base
                return Node.Bin('^', base, exp)
            }
            return base
        }

        private fun atom(): Node? {
            val tk = next() ?: return null
            return when (tk) {
                is Tok.Num -> Node.Num(tk.v)
                is Tok.LParen -> {
                    val inner = expr() ?: return null
                    if (peek() is Tok.RParen) next()
                    inner
                }
                is Tok.Id -> {
                    if (tk.s in FUNCS) {
                        // 函数：sin(x) / sin x / sin 2x
                        val arg = functionArg() ?: return null
                        Node.Fn(tk.s, arg)
                    } else {
                        if (tk.s != "pi" && tk.s != "e") vars += tk.s
                        Node.Var(tk.s)
                    }
                }
                is Tok.RParen -> null
                is Tok.Op -> null
            }
        }

        /** 函数参数：括号优先；否则吸收一个因子，若是纯数字再顺带吸收紧随的变量 */
        private fun functionArg(): Node? {
            val tk = peek()
            if (tk is Tok.LParen) {
                next()
                val inner = expr() ?: return null
                if (peek() is Tok.RParen) next()
                return inner
            }
            val first = power() ?: return null
            // sin 2x → sin(2x)
            if (first is Node.Num) {
                val nx = peek()
                if (nx is Tok.Id || nx is Tok.Num || nx is Tok.LParen) {
                    val second = power() ?: return first
                    return Node.Bin('*', first, second)
                }
            }
            return first
        }
    }

}
