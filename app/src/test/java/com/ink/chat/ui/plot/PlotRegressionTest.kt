package com.ink.chat.ui.plot

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

/**
 * C 路回归（0.9.5 / task-7）：真实 AI 回答里出现过的公式，防止 0.9.4 修好的能力回退。
 *
 * 设计原则：
 * 1) 期望值一律由**数学定义**给出（不是照抄 FunctionExpr 实现），容差 1e-6；
 * 2) 拒绝用例要求 `analyze()` 返回 null —— 宁可不出图，也不画错线；
 * 3) 不 mock、不新增依赖，纯 JUnit4。
 *
 * 依赖 B（plot-engine）：级数用例 [weierstrassSeriesAtZero] 需要 `FunctionExpr` 支持
 * `\sum`（契约：级数按 12 项截断近似）。若 B 的改动尚未落地，该用例会红，属预期 ——
 * 标注「待 B 落地后复查」，不要为了让测试变绿去改实现或放宽期望。
 */
class PlotRegressionTest {

    private companion object {
        /** 数值容差：题卡要求 1e-6 */
        const val TOL = 1e-6
    }

    // ====================================================================
    // 一、必须可画且数值正确（8 条）
    // ====================================================================

    /** 期望来源：√4 = 2（平方根定义） */
    @Test
    fun sqrtAtFour() {
        assertValue("y=\\sqrt{x}", 4.0, 2.0)
    }

    /** 期望来源：3² − 2·3 = 9 − 6 = 3（多项式求值） */
    @Test
    fun polynomialAtThree() {
        assertValue("y=x^2-2x", 3.0, 3.0)
    }

    /**
     * 期望来源：sin²(π/2) = 1² = 1；覆盖 0.9.4 修好的「函数后置幂」写法。
     */
    @Test
    fun sinSquaredAtHalfPi() {
        assertValue("y=\\sin^2 x", Math.PI / 2, 1.0)
    }

    /** 期望来源：1/2 = 0.5；覆盖 0.9.4 修好的 `\dfrac` 写法 */
    @Test
    fun reciprocalAtTwo() {
        assertValue("y=\\dfrac{1}{x}", 2.0, 0.5)
    }

    /** 期望来源：中文教材口径 log 为常用对数，log₁₀(100) = 2（不是 ln 100 ≈ 4.605） */
    @Test
    fun commonLogAtHundred() {
        assertValue("y=\\log x", 100.0, 2.0)
    }

    /** 期望来源：自然对数 ln(e) = 1（e 为自然常数） */
    @Test
    fun naturalLogAtE() {
        assertValue("y=\\ln x", Math.E, 1.0)
    }

    /** 期望来源：log₂8 = 3（换底公式） */
    @Test
    fun logBaseTwoAtEight() {
        assertValue("y=\\log_2 x", 8.0, 3.0)
    }

    /**
     * Weierstrass 函数（用户导出的真实回答原文，含句末句点）：
     *
     *   f(x) = Σ_{n=0}^{∞} (1/2)ⁿ · cos(13ⁿ·π·x)
     *
     * 在 x = 0 处 cos(13ⁿ·π·0) = cos(0) = 1，故真值 = Σ_{n=0}^{∞} 2⁻ⁿ = 2。
     * 绘图按契约「级数可画（有限项近似）」截断为前 12 项：
     *   Σ_{n=0}^{11} 2⁻ⁿ = (1 − 2⁻¹²)/(1 − 1/2) = 2 − 2⁻¹¹ = 1.99951171875
     * 注：12 项是「用户可见的近似约定」（≈1.9995117），不是从实现里抄的常数。
     */
    @Test
    fun weierstrassSeriesAtZero() {
        val a = analysis(
            "f(x)=\\sum_{n=0}^{\\infty}\\left(\\frac12\\right)^n\\cos(13^n\\pi x)."
        )
        val expected = 2.0 - 1.0 / 2048.0 // = 1.99951171875，即 12 项部分和
        val actual = a.fn(0.0)
        assertTrue(
            "级数在 x=0 应得 12 项部分和 $expected，实际 $actual",
            actual.isFinite() && abs(expected - actual) <= TOL,
        )
    }

    // ====================================================================
    // 二、必须拒绝（6 条，analyze 返回 null）
    // ====================================================================

    /** 隐式方程 x²+y²=1：两个变量，不是一元显函数 y=f(x) */
    @Test
    fun rejectsImplicitCircle() {
        assertRejected("x^2+y^2=1")
    }

    /** 分段函数（cases 环境）：0.9.6 起支持简单分支，取第一支命中值（不再是「一律拒绝」） */
    @Test
    fun supportsSimpleCases() {
        val a = FunctionExpr.analyze("y=\\begin{cases} x & x>0 \\\\ -x & x<0 \\end{cases}")
        assertNotNull("简单分段应可画", a)
        assertEquals(1.5, a!!.fn(1.5), TOL)
        // x<0 走第二支 -x，结果同为 +1.5（这条式子画出来是 |x|）
        assertEquals(1.5, a.fn(-1.5), TOL)
    }

    /** 纯常量 y=π：没有自变量，退化为水平线也不是「函数图像」入口该给的东西 */
    @Test
    fun rejectsConstantPi() {
        assertRejected("y=\\pi")
    }

    /** 变上限积分 ∫₀ˣ t dt：非初等一元显函数，解析器不支持下积分号 */
    @Test
    fun rejectsIntegral() {
        assertRejected("f(x)=\\int_0^x t\\,dt")
    }

    /** 极限 lim_{x→0} sin x / x：是极限值不是函数，必须拒绝 */
    @Test
    fun rejectsLimit() {
        assertRejected("y=\\lim_{x\\to0}\\frac{\\sin x}{x}")
    }

    /** y=x±1 表示两条曲线（两支），不能画成单条曲线 */
    @Test
    fun rejectsPlusMinus() {
        assertRejected("y=x\\pm1")
    }

    // ====================================================================
    // 三、Unicode 输入（3 条）
    // ====================================================================

    /** 期望来源：Unicode 上标 x² 与 U+2212 减号 = x²−2x，x=3 时 9−6 = 3 */
    @Test
    fun unicodeSuperscriptAndMinus() {
        assertValue("y=x²−2x", 3.0, 3.0)
    }

    /** 期望来源：Unicode 根号 √ = \sqrt，√9 = 3 */
    @Test
    fun unicodeSqrt() {
        assertValue("y=√x", 9.0, 3.0)
    }

    /** y=π 是纯常量（Unicode 写法），与 ASCII 写法同样必须拒绝 */
    @Test
    fun unicodePiRejected() {
        assertRejected("y=π")
    }

    // ====================================================================
    // 四、不崩不慢：200 条畸形 / 随机输入
    // ====================================================================

    /**
     * 对 200 条固定语料调用 `analyze`：
     * - 任何一条都不许抛异常（用户界面里抛异常 = 闪退）；
     * - 单条耗时 < 200ms（`\sum` 只写一半、超大上界、600+ 字符超长串都不许卡死 UI）。
     *
     * 结果允许是 null 或合法函数；返回了函数就必须能安全求值。
     * 语料用固定种子生成，可复现。
     */
    @Test
    fun malformedInputsNeverThrowOrHang() {
        val corpus = malformedCorpus()
        assertEquals("语料必须恰好 200 条", 200, corpus.size)
        FunctionExpr.analyze("y=x") // 预热：首条不计 JIT 开销
        corpus.forEachIndexed { idx, tex ->
            val t0 = System.nanoTime()
            val result = try {
                FunctionExpr.analyze(tex)
            } catch (t: Throwable) {
                throw AssertionError("#$idx analyze 抛异常：${preview(tex)}", t)
            }
            val ms = (System.nanoTime() - t0) / 1_000_000.0
            assertTrue("#$idx analyze 耗时 ${"%.1f".format(ms)}ms（上限 200ms）：${preview(tex)}", ms < 200.0)
            result?.fn?.invoke(0.5)
        }
    }

    // ====================================================================
    // 辅助
    // ====================================================================

    private fun analysis(tex: String): FunctionExpr.Analysis {
        val a = FunctionExpr.analyze(tex)
        assertNotNull("应识别为可画函数：$tex", a)
        return a!!
    }

    /** 断言可画、视野合法，并在给定 x 处与数学期望值一致（容差 1e-6） */
    private fun assertValue(tex: String, x: Double, expected: Double) {
        val a = analysis(tex)
        assertTrue("建议视野应非空：$tex", a.suggestHi > a.suggestLo)
        assertTrue("预处理表达式不应为空：$tex", a.plain.isNotBlank())
        val actual = a.fn(x)
        assertTrue(
            "$tex 在 x=$x 应得 $expected，实际 $actual",
            actual.isFinite() && abs(expected - actual) <= TOL,
        )
    }

    /** 必须拒绝：analyze / compile / looksPlottable 三个公开入口口径一致 */
    private fun assertRejected(tex: String) {
        assertNull("analyze 必须拒绝：$tex", FunctionExpr.analyze(tex))
        assertNull("compile 必须拒绝：$tex", FunctionExpr.compile(tex))
        assertFalse("looksPlottable 必须为 false：$tex", FunctionExpr.looksPlottable(tex))
    }

    private fun preview(tex: String): String {
        val oneLine = tex.replace('\n', ' ').replace('\t', ' ')
        return if (oneLine.length <= 60) oneLine else oneLine.take(60) + "…"
    }

    /**
     * 200 条畸形语料：固定清单（含题卡点名的 `\sum`、独立 `}`、超长串）+ 固定种子的随机串。
     * 只要求「不抛、不卡」，不规定解析结果。
     */
    private fun malformedCorpus(): List<String> {
        val out = mutableListOf(
            // —— \sum 缺胳膊少腿 / 巨大上界 / 嵌套（B 的级数改动重点回归）——
            "\\sum",
            "y=\\sum",
            "y=\\sum_{n=0}",
            "y=\\sum_{n=0}^{\\infty}",
            "y=\\sum_{}^{}x",
            "y=\\sum_{n=0}^{1000000}x",
            "y=\\sum_{n=\\infty}^{0}x",
            "y=\\sum_{n=0}^{\\infty}\\sum_{k=0}^{\\infty}x",
            "y=\\sum_{n=0}^{\\infty}\\frac{1}{n^2}",
            "y=\\sum_{n=0}^{\\infty}\\left(\\frac12\\right)^n\\cos(13^n\\pi x)",
            // —— 花括号：Android ICU 崩点、深层未闭合 ——
            "}",
            "y=" + "}".repeat(40),
            "y=" + "{".repeat(40),
            "y=" + "\\frac{1}{".repeat(55),
            // —— 超长串：600 字符边界内与边界外 ——
            "y=" + "x+".repeat(298) + "1",
            "y=" + "x+".repeat(300) + "1",
            // —— 半截公式 / 非法命令 / 空串 ——
            "y=\\fra",
            "y=\\sqrt[",
            "y=\\left|",
            "y=x^{}",
            "y=\\log_{}x",
            "$$$$",
            "",
            "   ",
            // —— Unicode / 控制字符 / 代理对 / emoji ——
            "𝕪=𝕩",
            "y=π√²−∞",
            "y=\u0000x",
            "y=😀",
        )
        val rnd = java.util.Random(0x0950C225L) // 固定种子，保证可复现
        val alphabet = "\\{}()[]^_+-*/=.,;: 0123456789abcxyn" + "\t\n" + "π√∑∫−²³≤∞|"
        while (out.size < 200) {
            val len = 1 + rnd.nextInt(80)
            val sb = StringBuilder(len)
            repeat(len) { sb.append(alphabet[rnd.nextInt(alphabet.length)]) }
            out += sb.toString()
        }
        return out
    }
}
