package com.ink.chat.ui.markdown

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** M5.8 表格增强验证（纯 JVM）：\| 转义切分、分隔行判定、单元格公式 Unicode 化、组合字符宽度 */
class MdTableTest {

    @Test
    fun escapedPipeKeptInCell() {
        val blocks = MdParser.parse("| a \\| b | c |\n| --- | --- |\n| 1 | 2 |")
        val t = blocks.filterIsInstance<MdBlock.Table>().firstOrNull()
        assertTrue("expect table, got $blocks", t != null)
        assertEquals(listOf("a \\| b", "c"), t!!.header)
        assertEquals(listOf("1", "2"), t.rows[0])
    }

    @Test
    fun dividerLineNotMistakenAsTable() {
        val blocks = MdParser.parse("a|b\n---\nnext")
        assertTrue("no table expected: $blocks", blocks.none { it is MdBlock.Table })
        assertTrue("divider expected: $blocks", blocks.any { it is MdBlock.Divider })
    }

    @Test
    fun cellMathToUnicode() {
        val t = MdBlock.Table(listOf("\$x^2\$", "\\(y_1\\)"), emptyList())
        val text = formatTable(t)
        assertTrue("x² expected: $text", text.contains("x²"))
        assertTrue("y₁ expected: $text", text.contains("y₁"))
        assertTrue("no dollar sign: $text", !text.contains("\$"))
    }

    @Test
    fun cellWidthCombiningMark() {
        assertEquals(1, cellWidth("x\u0305"))
    }

    @Test
    fun cellDisplayFromBracketMath() {
        assertEquals("1/2", cellToDisplayText("\\(\\frac{1}{2}\\)"))
    }
}