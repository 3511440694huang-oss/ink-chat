package com.ink.chat.ui.plot

import com.ink.chat.ui.markdown.MdBlock
import com.ink.chat.ui.markdown.MdInline
import com.ink.chat.ui.markdown.MdParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * E 路回归（0.9.5 / task-9）：「入口凭空消失」的解析层缺陷。
 *
 * 用户原话是「没有函数查看的按钮」。入口是否出现只看两件事：
 * 1) 渲染层拿到的 `MathBlock.tex` 是否干净（含 `$$` / `\[` / `\]` 等定界符 → analyze 必失败）；
 * 2) 消息级 [FunctionFinder] 能否从正文里扫出函数（`\(…\)` / 中文紧邻会误伤）。
 *
 * 本文件按缺陷逐条覆盖（审计 docs/plot-audit-095.md）：
 * - A（P1-1/R1）：`$$` 关闭行带尾随文字 → tex 不再残留 `$$`，尾随文字回填成正文；
 * - B（P1-3）：```math / ```latex / ```tex 围栏产出 MathBlock（其它语言仍是 CodeBlock）；
 * - C（P0-3/L1-L3）：`\(…\)` / `\[…\]` / `\\` 结尾 → find 不再为 0；
 * - D（P1-4/L4）：中文紧邻（`设y=x^2`）→ find 不再为 0；
 * - P1-2（R2）：一行两组 `$$…$$` → 不产出脏 MathBlock，退回段落由行内解析处理；
 * - P1-4：消息长度上限与 `InkMarkdown.MAX_MD_CHARS`（40000）对齐；
 * - 不误判：`y=x^2` / `key=x` / `\frac{1}{2}x=3`。
 *
 * 不 mock、不新增依赖，纯 JUnit4。
 */
class PlotFinderTest {

    // ====================================================================
    // 工具：把解析结果拍平成可断言的文本
    // ====================================================================

    private fun mathBlocks(md: String): List<MdBlock.MathBlock> =
        MdParser.parse(md).filterIsInstance<MdBlock.MathBlock>()

    private fun paragraphText(md: String): String =
        MdParser.parse(md).filterIsInstance<MdBlock.Paragraph>()
            .flatMap { it.spans }
            .joinToString("") { (it as? MdInline.Text)?.text ?: "" }

    private fun inlineMath(md: String): List<String> =
        MdParser.parse(md).filterIsInstance<MdBlock.Paragraph>()
            .flatMap { it.spans }
            .filterIsInstance<MdInline.Math>()
            .map { it.tex }

    /** 解析出的 tex 里不允许再出现任何块级定界符（有 = 脏，analyze 会失败） */
    private fun assertTexClean(source: String, tex: String) {
        assertFalse("「$source」tex 残留 $$：<<<$tex>>>", tex.contains("$$"))
        assertFalse("「$source」tex 残留 \\[：<<<$tex>>>", tex.contains("\\["))
        assertFalse("「$source」tex 残留 \\]：<<<$tex>>>", tex.contains("\\]"))
    }

    // ====================================================================
    // A（P1-1 / R1）：$$ 关闭行带尾随文字
    // ====================================================================

    @Test
    fun dollarBlockCloserWithTrailingProse() {
        val md = "$$\nf(x)=x^2\n$$ 所以最小值是 0，继续。"
        val mb = mathBlocks(md)
        assertEquals("应产出 1 个公式块", 1, mb.size)
        assertEquals("f(x)=x^2", mb[0].tex)
        assertTexClean(md, mb[0].tex)
        // 干净的 tex 必须能拿到绘图入口
        assertTrue("tex 干净后应可画：${mb[0].tex}", FunctionExpr.looksPlottable(mb[0].tex))
        // 尾随文字不能被吞掉（回填成正文段落）
        assertTrue("尾随文字应回填为段落，实际：${paragraphText(md)}",
            paragraphText(md).contains("所以最小值是 0"))
    }

    @Test
    fun dollarBlockCloserSharesLineWithExpression() {
        val md = "$$\nf(x)=x^2 $$ 所以最小值是 0"
        val mb = mathBlocks(md)
        assertEquals(1, mb.size)
        assertEquals("f(x)=x^2", mb[0].tex)
        assertTexClean(md, mb[0].tex)
        assertTrue(paragraphText(md).contains("所以最小值是 0"))
    }

    @Test
    fun dollarBlockNormalTwoLineFormUnchanged() {
        val md = "$$\nf'(x)=2x\n$$"
        val mb = mathBlocks(md)
        assertEquals(1, mb.size)
        assertEquals("f'(x)=2x", mb[0].tex)
        assertTrue(FunctionExpr.looksPlottable(mb[0].tex))
    }

    @Test
    fun blockTexNeverLeaksDelimiters() {
        val samples = listOf(
            "$$\nf(x)=x^2\n$$ 所以最小值是 0，继续。",
            "$$\nf(x)=x^2\n$$",
            "\\[\nf(x)=x^2\n\\] 后面还有字",
            "```math\nf(x)=x^2\n```",
            "```latex\ny=2x\n```",
        )
        for (src in samples) {
            val mb = mathBlocks(src)
            assertEquals("「$src」应产出公式块", 1, mb.size)
            assertTexClean(src, mb[0].tex)
        }
    }

    // ====================================================================
    // B（P1-3）：```math / ```latex / ```tex 围栏
    // ====================================================================

    @Test
    fun mathFencesProduceMathBlock() {
        for (lang in listOf("math", "latex", "tex")) {
            val md = "```$lang\nf(x)=x^2\n```"
            val blocks = MdParser.parse(md)
            assertTrue("「$md」不应再是代码块", blocks.none { it is MdBlock.CodeBlock })
            val mb = blocks.filterIsInstance<MdBlock.MathBlock>()
            assertEquals("「$md」应产出 1 个公式块", 1, mb.size)
            assertEquals("f(x)=x^2", mb[0].tex)
            assertTrue("「$md」应可画（入口可见）", FunctionExpr.looksPlottable(mb[0].tex))
        }
    }

    @Test
    fun mathFenceCaseInsensitiveAndUnclosed() {
        // 大小写变体（模型常写 ```Math / ```LaTeX）
        assertEquals("f(x)=x^2", mathBlocks("```Math\nf(x)=x^2\n```").single().tex)
        assertEquals("f(x)=x^2", mathBlocks("```LaTeX\nf(x)=x^2\n```").single().tex)
        // 流式未闭合：按已收内容当公式（与代码块「未闭合也渲染」一致）
        val streaming = mathBlocks("```math\nf(x)=x^2")
        assertEquals(1, streaming.size)
        assertEquals("f(x)=x^2", streaming[0].tex)
    }

    @Test
    fun otherLanguagesStayCodeBlock() {
        val blocks = MdParser.parse("```python\nprint(1)\n```")
        val cb = blocks.filterIsInstance<MdBlock.CodeBlock>()
        assertEquals(1, cb.size)
        assertEquals("python", cb[0].lang)
        assertEquals("print(1)", cb[0].code)
        assertTrue(blocks.none { it is MdBlock.MathBlock })
    }

    // ====================================================================
    // P1-2（R2）：一行两组 $$…$$ → 退回段落，不产出脏 MathBlock
    // ====================================================================

    @Test
    fun twoDollarGroupsInOneLineFallBackToParagraph() {
        val md = "\$\$a=x\$\$ 和 \$\$b=x^2\$\$"
        val blocks = MdParser.parse(md)
        assertTrue("一行两组不得整体当公式块（会残留 $$）", blocks.none { it is MdBlock.MathBlock })
        val maths = inlineMath(md)
        assertEquals(listOf("a=x", "b=x^2"), maths)
        // 屏幕上不能残留美元符（行内分支已把两组公式都解析掉）
        val leftover = MdParser.parse(md).filterIsInstance<MdBlock.Paragraph>()
            .flatMap { it.spans }.filterIsInstance<MdInline.Text>().joinToString("") { it.text }
        assertFalse("段落文本残留 \$：<<<$leftover>>>", leftover.contains('$'))
    }

    @Test
    fun singleLineDollarStillMathBlock() {
        val mb = mathBlocks("\$\$x=2\$\$")
        assertEquals(1, mb.size)
        assertEquals("x=2", mb[0].tex)
    }

    // ====================================================================
    // C（P0-3 / L1-L3）：定界符闭合不能被当成反斜杠命令吞掉
    // ====================================================================

    @Test
    fun parenDelimiterFind() {
        val found = FunctionFinder.find("所以 \\(f(x)=x^2\\) 是函数")
        assertEquals("「\\(…\\)」应能扫出 1 条函数", 1, found.size)
        assertEquals("x^2", found[0].tex)
    }

    @Test
    fun bracketDelimiterFind() {
        val found = FunctionFinder.find("所以 \\[f(x)=x^2\\] 是函数")
        assertEquals("「\\[…\\]」应能扫出 1 条函数", 1, found.size)
        assertEquals("x^2", found[0].tex)
    }

    @Test
    fun doubleBackslashAtEndFind() {
        // 行内公式末尾带 LaTeX 换行（\\），旧版把 \\ 当命令塞进表达式 → analyze=null
        val found = FunctionFinder.find("f(x)=x^2\\\\")
        assertEquals(1, found.size)
        assertEquals("x^2", found[0].tex)
    }

    @Test
    fun multipleDelimitedFunctionsInOneAnswer() {
        val found = FunctionFinder.find("所以 \\(f(x)=x^2\\) 的最小值是 0；\\[y=2x\\] 是一条直线。")
        assertEquals(2, found.size)
        assertEquals(listOf("x^2", "2x"), found.map { it.tex })
    }

    // ====================================================================
    // D（P1-4 / L4）：中文紧邻不能阻断识别
    // ====================================================================

    @Test
    fun cjkAdjacentBeforeY() {
        val found = FunctionFinder.find("设y=x^2")
        assertEquals("「设y=x^2」应能扫出 1 条函数", 1, found.size)
        assertEquals("x^2", found[0].tex)
    }

    @Test
    fun cjkAdjacentBeforeFunctionName() {
        val found = FunctionFinder.find("已知f(x)=x^2-2x在R上单调递增")
        assertEquals(1, found.size)
        assertEquals("x^2-2x", found[0].tex)
    }

    // ====================================================================
    // 不误判（E 的对照用例）
    // ====================================================================

    @Test
    fun noFalsePositives() {
        val plain = FunctionFinder.find("y=x^2")
        assertEquals(1, plain.size)
        assertEquals("x^2", plain[0].tex)

        assertTrue("「key=x」不能当函数", FunctionFinder.find("key=x").isEmpty())
        assertTrue("「\\frac{1}{2}x=3」是方程不是函数", FunctionFinder.find("\\frac{1}{2}x=3").isEmpty())
        assertTrue("普通文本不应命中", FunctionFinder.find("今天天气不错，适合散步。").isEmpty())
    }

    // ====================================================================
    // P1-4：扫描长度上限与渲染上限（40000）对齐
    // ====================================================================

    /** 20000 < len < 40000 的长回答：旧上限直接放弃 → 消息级「图像」全灭 */
    @Test
    fun longMessageBetweenOldAndNewLimitStillScanned() {
        val text = "a".repeat(21000) + "\ny=x^2"
        assertEquals("长回答（${text.length} 字符）仍应扫出函数", 1, FunctionFinder.find(text).size)
    }

    /** 超过渲染上限（40000）仍应快速放弃，不做无谓扫描 */
    @Test
    fun overRenderLimitBails() {
        assertTrue(FunctionFinder.find("a".repeat(40001)).isEmpty())
        assertEquals(1, FunctionFinder.find("a".repeat(39000) + "\ny=x^2").size)
    }
}
