package com.ink.chat.ui.markdown

import com.ink.chat.domain.model.StudyCard
import com.ink.chat.ui.study.StudyCardParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * M6.0「漏网之鱼清零」回归测试。
 *
 * 目标不是验证某个具体命令，而是验证一条**不变式**：
 * 模型输出的任何常见写法，经过「Markdown 解析 → 行内 Unicode 转换 / 块级解析」后，
 * 渲染出来的纯文本里都**不允许再出现反斜杠、$ 号或 \frac 之类的命令原文**。
 *
 * 语料取自 DeepSeek 实际回答的典型形态：裸命令、漏写 $ 的公式、\tag、
 * 段落里的 $$…$$、粗体里的公式、表格单元里的公式、裸 \begin{aligned} 等。
 */
class TexLeakTest {

    // —— 渲染结果文本化（与 InkMarkdown 的渲染路径对齐） ——

    private fun renderInline(spans: List<MdInline>): String = spans.joinToString("") { s ->
        when (s) {
            is MdInline.Text -> s.text
            is MdInline.Code -> s.text
            is MdInline.Link -> s.text
            is MdInline.Math -> TexUnicode.toUnicode(s.tex)
        }
    }

    private fun renderMarkdown(text: String): String = buildString {
        MdParser.parse(text).forEach { b ->
            when (b) {
                is MdBlock.Paragraph -> append(renderInline(b.spans)).append('\n')
                is MdBlock.Heading -> append(renderInline(b.spans)).append('\n')
                is MdBlock.Item -> append(b.marker).append(renderInline(b.spans)).append('\n')
                is MdBlock.Quote -> b.lines.forEach { append(renderInline(it)).append('\n') }
                is MdBlock.CodeBlock -> append(b.code).append('\n')
                // 与 UI 一致：走 formatTable（单元格内公式 → Unicode）
                is MdBlock.Table -> append(formatTable(b)).append('\n')
                is MdBlock.MathBlock -> append(TexUnicode.toUnicode(b.tex)).append('\n')
                MdBlock.Divider -> append("---\n")
            }
        }
    }

    /** 渲染结果不得出现「看起来像没解析的 LaTeX」的痕迹 */
    private fun assertClean(source: String, rendered: String) {
        val bad = mutableListOf<String>()
        if (rendered.contains('\\')) bad += "反斜杠"
        if (rendered.contains('$')) bad += "美元符"
        assertTrue("「$source」渲染后仍残留：$bad → $rendered", bad.isEmpty())
    }

    // —— 1) 行内转换：命令全覆盖 ——

    @Test
    fun inlineCommandsNeverLeak() {
        val corpus = listOf(
            // 最常被漏掉的那几个
            "\\tag{1}", "\\tag*{2}", "\\label{eq:1}", "\\nonumber", "\\notag",
            "\\alpha", "\\beta", "\\gamma", "\\theta", "\\lambda", "\\mu", "\\sigma", "\\omega",
            "\\Gamma", "\\Delta", "\\Omega", "\\varepsilon", "\\varphi", "\\varrho",
            // 关系 / 运算
            "a\\leqslant b", "a\\geqslant b", "a\\neq b", "a\\approx b", "a\\equiv b",
            "a\\in A", "a\\notin A", "A\\subseteq B", "A\\subsetneq B", "a\\perp b", "a\\parallel b",
            "a\\cdot b", "a\\times b", "a\\div b", "a\\pm b", "a\\mp b",
            "f\\circ g", "a\\oplus b", "a\\otimes b", "x\\mid y",
            // 箭头
            "A\\Rightarrow B", "A\\Leftarrow B", "A\\iff B", "A\\implies B",
            "x\\to 0", "x\\mapsto y", "a\\uparrow b", "a\\rightleftharpoons b",
            // 结构
            "\\frac{a}{b}", "\\dfrac{1}{2}", "\\tfrac{3}{4}", "\\sqrt[3]{x}", "\\sqrt{x^2+1}",
            "\\sum_{i=1}^{n} a_i", "\\prod_{k=1}^{n} k", "\\int_0^1 f(x)\\,dx",
            "\\lim_{x\\to0}\\frac{\\sin x}{x}", "\\binom{n}{k}",
            "\\left(\\frac{a}{b}\\right)^2", "\\left[\\frac{1}{2}\\right]",
            "\\overline{AB}", "\\vec{v}", "\\hat{x}", "\\dot{y}", "\\ddot{z}", "\\tilde{n}",
            "\\boxed{x=1}", "\\overset{\\text{def}}{=}", "\\underset{x}{\\min}",
            // 字体
            "\\mathbb{R}", "\\mathbb{N}", "\\mathbb{Z}", "\\mathbb{Q}", "\\mathbb{C}",
            "\\mathcal{L}", "\\mathfrak{g}", "\\mathbf{A}", "\\mathrm{d}x", "\\text{当且仅当}",
            "\\textbf{重点}", "\\mathit{abc}",
            // 希腊 + 上下标
            "x_i^2", "a_{ij}", "\\beta_1", "\\alpha^{2}", "e^{-x}", "10^{-3}",
            // 化学 / 长箭头
            "\\ce{2H2O + O2 -> 2H2O}", "\\xrightarrow{\\text{加热}}",
            // 杂项
            "\\therefore", "\\because", "\\angle ABC", "\\triangle ABC", "\\bot", "\\infty",
            "\\emptyset", "\\varnothing", "\\forall x", "\\exists y", "\\neg p",
            "\\ldots", "\\cdots", "\\vdots", "\\ddots", "\\prime", "\\degree",
            "\\lfloor x \\rfloor", "\\lceil y \\rceil", "\\langle a,b \\rangle",
            "\\sum", "\\int", "\\infty", "\\partial f", "\\nabla f",
            "\\hbar", "\\ell", "\\aleph", "\\Re z", "\\Im z",
        )
        val residues = corpus.mapNotNull { tex ->
            val out = TexUnicode.toUnicode(tex)
            if (out.contains('\\') || out.contains('$')) "$tex => $out" else null
        }
        assertTrue("行内转换残留：$residues", residues.isEmpty())
    }

    /** \tag 必须变成「(1)」而不是「tag1」 */
    @Test
    fun tagRendersAsParenthesizedNumber() {
        assertTrue(TexUnicode.toUnicode("x=1\\tag{1}").contains("(1)"))
        assertFalse(TexUnicode.toUnicode("x=1\\tag{1}").contains("tag"))
        assertFalse(TexUnicode.toUnicode("x=1\\tag*{2}").contains("tag"))
    }

    /** \mathbb 等字体命令落到 Unicode 数学字母 */
    @Test
    fun blackboardBoldWorks() {
        assertEquals("ℝ", TexUnicode.toUnicode("\\mathbb{R}"))
        assertEquals("ℕ", TexUnicode.toUnicode("\\mathbb{N}"))
        assertEquals("ℤ", TexUnicode.toUnicode("\\mathbb{Z}"))
        assertEquals("ℂ", TexUnicode.toUnicode("\\mathbb{C}"))
        assertEquals("ℚ", TexUnicode.toUnicode("\\mathbb{Q}"))
        assertTrue(TexUnicode.toUnicode("\\mathcal{L}").isNotEmpty())
        assertFalse(TexUnicode.toUnicode("\\mathcal{L}").contains("\\"))
    }

    // —— 2) Markdown 全链路：真实回答片段 ——

    @Test
    fun realisticAnswerHasNoResidue() {
        val samples = listOf(
            // 裸命令（模型忘写 $）
            "由题意得角 \\alpha 与 \\beta 互补，所以 \\alpha+\\beta=180°，其中 \\alpha \\in [0,90°]。",
            // 段落里的 $$…$$（旧版会漏掉两侧美元符）
            "代入求值得 \$\$x=2\$\$ ，所以答案是 B。",
            // 粗体里包公式（旧版会把 $…$ 原样当粗体文字）
            "**结论：\$x^2\\ge 0\$ 恒成立**，注意取等条件。",
            // 行内公式 + 裸命令混排
            "这里 \$\\theta\$ 是参数，\\frac{1}{2} 是系数，最终 \$E=mc^2\$。",
            // 块公式带 \tag
            "\$\$\n\\begin{aligned}\nx+y&=3\\\\\nx-y&=1\n\\end{aligned}\n\\tag{1}\n\$\$",
            // 裸 \begin{aligned} 不带 $$
            "\\begin{aligned}\na&=b+c\\\\\nd&=e\n\\end{aligned}",
            // \[ … \] 块
            "\\[\n\\int_0^1 x^2\\,dx=\\frac{1}{3}\n\\]",
            // 表格里的公式
            "| 量 | 取值 |\n|---|---|\n| \$\\alpha\$ | 30° |\n| \$\\beta\$ | 60° |",
            // 列表里的公式
            "1. 先求 \$\\Delta\$\n2. 再解 \\sqrt{\\Delta}\n3. 得 \$x_1,x_2\$",
            // 化学与箭头
            "反应为 \\ce{2H2O -> 2H2 + O2}，条件 \\xrightarrow{\\text{通电}}。",
        )
        val bad = samples.mapNotNull { src ->
            val out = renderMarkdown(src)
            if (out.contains('\\') || out.contains('$')) "$src\n   => $out" else null
        }
        assertTrue("全链路残留：\n$bad", bad.isEmpty())
    }

    /** 裸 LaTeX 修补不能误伤普通文本 / 转义 / 代码 */
    @Test
    fun bareTexRepairDoesNotEatNormalText() {
        // 反斜杠 + 未知命令：原样保留，不当公式
        val s1 = renderInline(MdParser.parseInline("路径 C:\\Users\\abc 的目录"))
        assertTrue(s1.contains("C:"))
        assertFalse(s1.contains("\\alpha"))

        // 代码块里的内容绝不参与公式解析
        val md = "```\nprintf(\"\\\\alpha\");\n```"
        val block = MdParser.parse(md).filterIsInstance<MdBlock.CodeBlock>().first()
        assertTrue(block.code.contains("\\alpha"))

        // 货币不是公式
        val s2 = renderInline(MdParser.parseInline("价格 \$100 到 \$200 之间"))
        assertTrue(s2.contains("$100"))
    }

    /** 环境 / 裸命令转换后仍有可读内容（不因修补变成空串） */
    @Test
    fun structuralCommandsKeepContent() {
        assertTrue(TexUnicode.toUnicode("\\begin{cases}x=1\\\\y=2\\end{cases}").contains("x=1"))
        assertTrue(TexUnicode.toUnicode("\\left\\{ x \\right.").contains("x"))
        assertEquals("x", TexUnicode.toUnicode("\\boxed{x}"))
        assertTrue(TexUnicode.toUnicode("\\underbrace{a+b}_{n}").contains("a+b"))
    }

    // —— 3) 题卡解析（学习模式） ——

    @Test
    fun parsesProtocolCard() {
        val md = """
            已知函数 ${'$'}f(x)=x^2-2x${'$'}，下列说法正确的是？
            A. 对称轴为 ${'$'}x=1${'$'}
            B. 最小值为 0
            C. 在 ${'$'}\mathbb{R}${'$'} 上单调递增
            D. 过原点
            【答案】A
            【解析】配方得 ${'$'}f(x)=(x-1)^2-1${'$'}，对称轴 ${'$'}x=1${'$'}。
            【知识点】二次函数·对称轴
            【难度】易
        """.trimIndent()
        val card = StudyCardParser.firstCard(md)
        assertNotNull(card)
        card as StudyCard
        assertEquals(4, card.options.size)
        assertEquals("A", card.answer)
        assertEquals("二次函数·对称轴", card.tags.joinToString("·"))
        assertEquals("易", card.difficulty)
        assertTrue(card.stem.contains("f(x)=x^2-2x"))
        assertTrue(card.explanation!!.contains("对称轴"))
        // 学科自动分类
        assertEquals("数学", card.subject)
    }

    @Test
    fun parsesLooseCard() {
        val md = """
            **题目**：下列哪个是质数？
            A. 4
            B. 6
            C. 7
            D. 9
            **答案**：C
            **解析**：只有 7 没有除 1 和自身以外的因数。
        """.trimIndent()
        val card = StudyCardParser.firstCard(md)
        assertNotNull(card)
        assertEquals("C", card!!.answer)
        assertEquals(4, card.options.size)
    }

    @Test
    fun keepsSurroundingProse() {
        val md = "先看这道题：\n【题目】1+1=？\nA. 1\nB. 2\n【答案】B\n【解析】基础加法。\n\n下面是解析补充。"
        val segs = StudyCardParser.segments(md)
        assertTrue(segs.any { it is StudyCardParser.Segment.Prose })
        assertTrue(segs.any { it is StudyCardParser.Segment.Card })
    }

    @Test
    fun parsesEnglishReading() {
        val md = """
            【原文】The quick brown fox jumps over the lazy dog. It is a pangram.
            【词汇】pangram n. 全字母句
            【题目】What is the passage mainly about?
            A. A fox
            B. A pangram
            C. A dog
            D. A jump
            【答案】B
            【解析】第二句点明 it is a pangram。
        """.trimIndent()
        val card = StudyCardParser.firstCard(md)
        assertNotNull(card)
        assertTrue(card!!.passage!!.contains("quick brown fox"))
        assertEquals(1, card.vocab.size)
        assertEquals("pangram", card.vocab[0].word)
        assertEquals("英语", card.subject)
    }

    @Test
    fun multiLineSections() {
        val md = """
            【题目】下列说法正确的是？
            A. 1
            B. 2
            【答案】B
            【解析】第一行解析
            第二行解析
            【词汇】abandon v. 放弃
            bend v. 弯曲
        """.trimIndent()
        val card = StudyCardParser.firstCard(md)
        assertNotNull(card)
        assertTrue("multi-line explanation", card!!.explanation!!.contains("第二行解析"))
        assertEquals(2, card.vocab.size)
        assertEquals("abandon", card.vocab[0].word)
    }

    @Test
    fun answerNormalization() {
        assertEquals("B", StudyCardParser.normalizeAnswer("B"))
        assertEquals("B", StudyCardParser.normalizeAnswer("（B）"))
        assertEquals("B", StudyCardParser.normalizeAnswer("答案选 B"))
        assertEquals("AC", StudyCardParser.normalizeAnswer("A、C"))
        assertEquals("B", StudyCardParser.normalizeAnswer("b."))
    }
}
