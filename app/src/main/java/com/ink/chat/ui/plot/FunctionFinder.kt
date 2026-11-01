package com.ink.chat.ui.plot

/**
 * 从 AI 回答里提取「函数」，供图像入口使用（M6.1）。
 *
 * 识别 `f(x)=…` / `g(x)=…` / `y=…` 三种写法；只保留能真正求值的那几条。
 * 纯 Kotlin，可单测。
 */
object FunctionFinder {

    private val DEF = Regex("""(?<![\\\w])([fghFGH])\(x\)\s*=\s*([^\n，,。；;]+)""")
    private val YDEF = Regex("""(?<![\w\\])y\s*=\s*([^\n，,。；;]+)""")

    /** 一条可画图的函数：显示标签 + 原始 LaTeX/表达式 */
    data class Found(val label: String, val tex: String)

    fun find(text: String): List<Found> {
        if (text.isBlank() || text.length > 20000) return emptyList()
        val out = mutableListOf<Found>()
        val seen = mutableSetOf<String>()

        fun add(label: String, raw: String) {
            val expr = raw.trim().trimEnd('。', '，', ',', ';', '；', '.', '、').trim()
            if (expr.isEmpty() || expr.length > 120) return
            if (!FunctionExpr.looksPlottable(expr)) return
            val key = expr.replace(Regex("\\s+"), "")
            if (!seen.add(key)) return
            out += Found(label, expr)
        }

        DEF.findAll(text).forEach { m ->
            add(m.groupValues[1] + "(x) = " + m.groupValues[2].trim(), m.groupValues[2])
        }
        YDEF.findAll(text).forEach { m ->
            add("y = " + m.groupValues[1].trim(), m.groupValues[1])
        }
        return out.take(6)
    }
}
