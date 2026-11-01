package com.ink.chat.ui.plot

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * M6.1 函数图像：表达式解析 + 函数提取回归测试（纯 JVM）。
 * 同时覆盖题卡「行内选项拆分」与阅读多小题的材料下沉。
 */
class FunctionExprTest {

    private fun f(tex: String): (Double) -> Double {
        val fn = FunctionExpr.compile(tex)
        assertNotNull("should parse: $tex", fn)
        return fn!!
    }

    private fun near(expected: Double, actual: Double) =
        assertTrue("expected $expected but was $actual", kotlin.math.abs(expected - actual) < 1e-6)

    // —— 基本表达式 ——

    @Test
    fun polynomial() {
        val g = f("f(x)=x^2-2x")
        near(3.0, g(3.0))
        near(0.0, g(0.0))
        near(8.0, g(4.0))
    }

    @Test
    fun trigAndConstants() {
        val g = f("y=\\sin x")
        near(1.0, g(Math.PI / 2))
        near(0.0, g(0.0))
        // \sin x cos x 的隐式乘法
        near(0.5, f("\\sin x \\cos x")(Math.PI / 4))
    }

    @Test
    fun fractionAndSqrt() {
        near(2.0, f("\\frac{x+1}{2}")(3.0))
        near(3.0, f("\\sqrt{x}")(9.0))
        near(2.0, f("\\sqrt[3]{x}")(8.0))
    }

    @Test
    fun implicitMultiplication() {
        near(6.0, f("2x")(3.0))
        near(12.0, f("2(x+1)")(5.0))
        near(6.0, f("x(x+1)")(2.0))
    }

    @Test
    fun powerAndExp() {
        near(8.0, f("2^x")(3.0))
        near(0.25, f("x^{-2}")(2.0))
        near(Math.E, f("e^x")(1.0))
    }

    @Test
    fun absoluteAndLog() {
        near(3.0, f("|x|")(-3.0))
        near(3.0, f("\\left|x-1\\right|")(4.0))
        near(1.0, f("\\ln (e x)")(1.0))
    }

    // —— 不该被判定为可画图 ——

    @Test
    fun rejectsNonFunctions() {
        assertNull(FunctionExpr.compile("a+b+c"))       // 多个自变量
        assertNull(FunctionExpr.compile("1+2+3"))       // 纯常数
        assertNull(FunctionExpr.compile(""))
        assertNull(FunctionExpr.compile("\\text{无解}"))
        assertFalse(FunctionExpr.looksPlottable("x+y=1"))
        assertFalse(FunctionExpr.looksPlottable("1+1"))
    }

    @Test
    fun acceptsFunctionShapes() {
        assertTrue(FunctionExpr.looksPlottable("x^2-2x+1"))
        assertTrue(FunctionExpr.looksPlottable("f(x)=\\frac{1}{x}"))
        assertTrue(FunctionExpr.looksPlottable("y=\\ln x"))
    }

    // —— 从回答里提取函数 ——

    @Test
    fun findsFunctionsInAnswer() {
        val md = """
            先配方：${'$'}${'$'}f(x)=x^2-2x+1${'$'}${'$'}
            化简得 f(x)=(x-1)^2，当 x=1 时取最小值。
            再看 g(x)=\frac{1}{x}，定义域 x≠0。
            还有一条曲线 y=\sqrt{x}。
        """.trimIndent()
        val found = FunctionFinder.find(md)
        assertTrue("should find >= 2 functions, got ${found.map { it.label }}", found.size >= 2)
        assertTrue(found.any { it.label.contains("f(x)") })
        assertTrue(found.any { it.label.contains("y =") })
        // 去重：同一表达式不重复出现
        assertEquals(found.size, found.map { it.tex }.distinct().size)
    }

    @Test
    fun ignoresNonFunctionMath() {
        val found = FunctionFinder.find("所以 \$x=2\$ ，解得 \$\\Delta=4\$ 。")
        assertTrue(found.isEmpty())
    }

    // —— 题卡行内选项拆分（M6.1） ——

    @Test
    fun inlineOptionsAreSplit() {
        val md = """
            【题目】下列说法正确的是？
            A. 对称轴为 x=1 B. 最小值为 0 C. 在 R 上单调递增 D. 过原点
            【答案】A
            【解析】配方即可。
        """.trimIndent()
        val card = com.ink.chat.ui.study.StudyCardParser.firstCard(md)
        assertNotNull(card)
        assertEquals(4, card!!.options.size)
        assertEquals(listOf("A", "B", "C", "D"), card.options.map { it.label })
        assertTrue(card.options[0].text.contains("对称轴"))
    }

    @Test
    fun readingQuestionsCarryPassage() {
        val md = """
            【原文】The quick brown fox jumps over the lazy dog.
            【词汇】pangram n. 全字母句
            【题目】Q1?
            A. a
            B. b
            【答案】A
            【解析】because.
            【题目】Q2?
            A. c
            B. d
            【答案】B
            【解析】because too.
        """.trimIndent()
        val cards = com.ink.chat.ui.study.StudyCardParser.cards(md)
        assertEquals(2, cards.size)
        // 第一题：原文展开
        assertNotNull(cards[0].passage)
        assertFalse(cards[0].followUp)
        // 第二题：材料下沉 + 标记为后续小题（默认折叠）
        assertNotNull(cards[1].passage)
        assertTrue(cards[1].followUp)
        assertEquals("B", cards[1].answer)
    }
}
