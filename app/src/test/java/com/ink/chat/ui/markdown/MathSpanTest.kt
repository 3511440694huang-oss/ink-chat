package com.ink.chat.ui.markdown

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** M5.9：公式域分段验证（字体切换基础，防「上下标 / 组合字符空方框」）。纯 JVM。 */
class MathSpanTest {

    private fun segs(s: String) = segmentMathSpans(s).map { it.text to it.math }

    @Test
    fun plainChineseStaysNormal() {
        assertEquals(listOf("速度" to false), segs("速度"))
    }

    @Test
    fun subscriptAndSuperscriptAreMath() {
        assertEquals(
            listOf("a" to false, "ₙ" to true, "=a" to false, "₁" to true),
            segs("aₙ=a₁")
        )
    }

    @Test
    fun trailingNormalTextStaysNormal() {
        assertEquals(
            listOf("速度v" to false, "₀" to true),
            segs("速度v₀")
        )
    }

    @Test
    fun combiningMarkUpgradesBaseChar() {
        // x + 组合上划线：基字符与组合标记必须同段（同字体合成）
        val r = segs("x̄")
        assertEquals(1, r.size)
        assertTrue(r[0].second)
        assertEquals("x̄", r[0].first)
    }

    @Test
    fun combiningAfterNormalTailKeepsPrefixOut() {
        assertEquals(
            listOf("速度" to false, "v̄" to true, "不变" to false),
            segs("速度v̄不变")
        )
    }

    @Test
    fun greekAndRelationAreMath() {
        assertEquals(
            listOf("α" to true, "+" to false, "β≥γ" to true),
            segs("α+β≥γ")
        )
    }

    @Test
    fun vectorArrowCombining() {
        val r = segs("F⃗")
        assertEquals(1, r.size)
        assertTrue(r[0].second)
    }

    @Test
    fun jSubscriptIsMath() {
        assertEquals(listOf("a" to false, "ⱼ" to true), segs("aⱼ"))
    }

    @Test
    fun superscriptLatinIsMath() {
        assertEquals(listOf("x" to false, "ᵏ" to true), segs("xᵏ"))
    }

    @Test
    fun emptyInput() {
        assertEquals(0, segmentMathSpans("").size)
    }

    @Test
    fun tableCellKeepsContentIntact() {
        val r = segs("| 数学 | aₙ |")
        assertTrue(r.any { it.second })
        assertTrue(r.any { !it.second })
        assertEquals("| 数学 | aₙ |", r.joinToString("") { it.first })
    }

    @Test
    fun consecutiveMathStaysMerged() {
        // 连续上标（ⁿ⁻）保持同一段；「¹」为 Latin-1 区（用户字体已有字形，不切换）
        assertEquals(listOf("q" to false, "ⁿ⁻" to true, "¹" to false), segs("qⁿ⁻¹"))
    }
}