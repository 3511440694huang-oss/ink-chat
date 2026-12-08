package com.ink.chat.ui.plot

/**
 * 从 AI 回答里提取「函数」，供图像入口使用（M6.1；0.9.4 改为逐字符扫描）。
 *
 * 识别 `f(x)=…` / `y=…` 两种写法（前缀允许 `'`：`f'(x)=…`），表达式按「数学字符连续段」截取：
 * 遇到中文、句号、换行就截止，因此 `y=x^2 的最小值是 0` 只取到 `x^2`；
 * 而 `y=x^2, x\in[0,1]` 会连定义域一起取走（交给 [FunctionExpr] 拆分）。
 *
 * 0.9.5：`\(…\)` / `\[…\]` 的闭合符与 `\\` 不再被当成「反斜杠命令」吞进表达式（审计 L1-L3），
 * 中文紧邻（`设y=x^2`）不再阻断识别（L4）——这两条是「入口凭空消失」的直接原因。
 *
 * 纯 Kotlin、零正则（ICU 严格模式下未转义花括号会崩，0.9.3 的闪退就出在这里），可直接单测。
 */
object FunctionFinder {

    /** 一条可画图的函数：显示标签 + 原始 LaTeX/表达式 */
    data class Found(val label: String, val tex: String)

    private const val MAX_ITEMS = 8
    private const val MAX_EXPR = 160

    /**
     * 单条消息最大扫描长度：与 `InkMarkdown.MAX_MD_CHARS`（40000）对齐。
     * 0.9.4 是 20000，长数学回答（题解 / 长级数）整条消息级「图像」按钮全部失效（审计 P1-4）。
     */
    private const val MAX_TEXT = 40000

    fun find(text: String): List<Found> {
        if (text.isBlank() || text.length > MAX_TEXT) return emptyList()
        val out = ArrayList<Found>(4)
        val seen = HashSet<String>()
        var i = 0
        while (i < text.length && out.size < MAX_ITEMS) {
            val c = text[i]
            if (c.code >= 128 || !c.isLetter() || isInsideWord(text, i)) {
                i++
                continue
            }
            // f(x)= / f'(x)= / y=
            var j = i + 1
            while (j < text.length && (text[j] == '\'' || text[j] == '′')) j++
            val head: Int
            val labelPrefix: String
            if (j + 2 < text.length && text[j] == '(' && text[j + 1] == 'x' && text[j + 2] == ')') {
                var k = j + 3
                while (k < text.length && text[k] == ' ') k++
                if (k >= text.length || text[k] != '=') { i++; continue }
                head = k + 1
                labelPrefix = c.toString() + "(x) = "
            } else if (c == 'y' || c == 'Y') {
                var k = i + 1
                while (k < text.length && text[k] == ' ') k++
                if (k >= text.length || text[k] != '=') { i++; continue }
                // y 后面必须是真的等号，避免把单词里的 y 当函数
                head = k + 1
                labelPrefix = "y = "
            } else {
                i++
                continue
            }
            val expr = readMathRun(text, head)
            val trimmed = trimEdges(expr)
            if (trimmed.isEmpty() || trimmed.length > MAX_EXPR) {
                i++
                continue
            }
            if (FunctionExpr.analyze(trimmed) != null) {
                val key = trimmed.replace(" ", "")
                if (seen.add(key)) out += Found(labelPrefix + trimmed, trimmed)
            }
            i = head + expr.length
        }
        return out
    }

    /**
     * 前一个字符是否「词内字符」（避免命中 `key=x`、`\frac{}{}x=` 之类）。
     *
     * 0.9.4 用 `Char.isLetterOrDigit()`，而它对 CJK 也返回 true —— `设y=x^2`（中文紧邻）
     * 因此被当成分母是中文单词的一部分而丢弃（审计 L4）。只有 ASCII 字母/数字/下划线/反斜杠
     * 才算法字符，中文一律算「边界」。
     */
    private fun isInsideWord(text: String, i: Int): Boolean {
        if (i == 0) return false
        val p = text[i - 1]
        if (p == '_' || p == '\\') return true
        return p.code < 128 && p.isLetterOrDigit()
    }

    /**
     * 反斜杠后紧跟 `)` / `]` / `\` 时不是反斜杠命令，而是定界符闭合（`\)` / `\]`）或
     * LaTeX 换行（`\\`）—— 都不属于表达式本身，必须在此截断（0.9.4 把它们当命令吞进 run，
     * `\)f(x)=x^2\)` 这类 DeepSeek 常见写法 analyze 必失败，入口消失；审计 L1-L3）。
     */
    private fun isDelimiterEscape(next: Char): Boolean =
        next == ')' || next == ']' || next == '\\'

    /** 连续数学字符段：字母数字与常见数学符号；反斜杠命令整体带走；遇中文/句号/换行/定界符闭合停 */
    private fun readMathRun(text: String, start: Int): String {
        var i = start
        var lastMeaningful = start
        val sb = StringBuilder()
        while (i < text.length) {
            val c = text[i]
            when {
                c == '\n' || c == '\r' -> return terminate(sb, lastMeaningful - start)
                c == '\\' -> {
                    if (i + 1 >= text.length || isDelimiterEscape(text[i + 1])) {
                        return terminate(sb, lastMeaningful - start)
                    }
                    var j = i + 1
                    if (text[j].isLetter()) {
                        while (j < text.length && text[j].isLetter()) j++
                    } else {
                        j = (i + 2).coerceAtMost(text.length)
                    }
                    sb.append(text, i, j)
                    i = j
                    lastMeaningful = i
                }
                (c.code < 128 && c.isLetterOrDigit()) || c in " +-*/^()[]{}|.,<=>'′_" -> {
                    sb.append(c)
                    i++
                    if (c != ' ') lastMeaningful = i
                }
                else -> return terminate(sb, lastMeaningful - start)
            }
        }
        return terminate(sb, lastMeaningful - start)
    }

    private fun terminate(sb: StringBuilder, len: Int): String =
        if (len in 0..sb.length) sb.substring(0, len) else sb.toString()

    /** 去掉首尾的空白与游离标点（保留括号闭合） */
    private fun trimEdges(s: String): String {
        var t = s.trim()
        while (t.isNotEmpty() && t.last() in ",;:.") t = t.dropLast(1).trim()
        while (t.isNotEmpty() && t.first() in ",;:") t = t.drop(1).trim()
        return t
    }
}
