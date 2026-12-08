package com.ink.chat.ui.plot

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 函数图像：表达式解析 + 函数提取回归测试（纯 JVM）。
 *
 * 0.9.4 起为「真实模型输出」建了求值 corpus（60+ 条）：每条给出一个 x 与期望值，
 * 期望值由数学定义算出，不接受「解析成功就算过」。
 * 同时覆盖题卡「行内选项拆分」与阅读多小题的材料下沉。
 */
class FunctionExprTest {

    private fun f(tex: String): (Double) -> Double {
        val fn = FunctionExpr.compile(tex)
        assertNotNull("should parse: $tex", fn)
        return fn!!
    }

    private fun near(expected: Double, actual: Double, tag: String = "") =
        assertTrue("$tag expected $expected but was $actual", kotlin.math.abs(expected - actual) < 1e-6)

    private fun assertValue(tex: String, x: Double, expected: Double) {
        val fn = FunctionExpr.compile(tex)
        assertNotNull("should parse: $tex", fn)
        near(expected, fn!!(x), "tex=$tex x=$x")
    }

    // —— 原有回归（M6.1）——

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

    // —— 0.9.4 求值 corpus（x 与期望值均由数学定义给出）——

    @Test
    fun corpusRealModelOutput() {
        // 幂 / 多项式
        assertValue("f(x)=x^2-2x", 3.0, 3.0)
        assertValue("y=x^3-3x", 2.0, 2.0)
        assertValue("y=(x+1)^3", 2.0, 27.0)
        assertValue("y=x^{2}+2x+1", 2.0, 9.0)
        assertValue("y=x^{-1}", 2.0, 0.5)
        assertValue("y=x^{1/2}", 4.0, 2.0)
        assertValue("y=-x^2", 2.0, -4.0)
        assertValue("y=(-x)^2", 2.0, 4.0)
        // 分式
        assertValue("y=\\frac{1}{x}", 2.0, 0.5)
        assertValue("y=\\frac{x+1}{x-1}", 2.0, 3.0)
        assertValue("y=\\dfrac{2}{x+1}", 1.0, 1.0)
        assertValue("y=\\tfrac{1}{2}x", 2.0, 1.0)
        assertValue("y=\\frac{\\sin x}{x}", 2.0, Math.sin(2.0) / 2.0)
        assertValue("y=\\frac{1}{1+e^{-x}}", 0.0, 0.5)
        // 根式
        assertValue("y=\\sqrt{x}", 9.0, 3.0)
        assertValue("y=\\sqrt{x+1}", 3.0, 2.0)
        assertValue("y=\\sqrt[3]{x}", 8.0, 2.0)
        assertValue("y=\\sqrt[3]{x^2}", 8.0, 4.0)
        assertValue("y=\\sqrt{x^2+1}", 0.0, 1.0)
        assertValue("y=\\sqrt{\\frac{x}{2}}", 2.0, 1.0)
        // 绝对值
        assertValue("y=|x|", -3.0, 3.0)
        assertValue("y=|x-1|+2", 0.0, 3.0)
        assertValue("y=\\left|x\\right|", -2.0, 2.0)
        assertValue("y=||x|-1|", 2.0, 1.0)
        assertValue("y=\\left|x-1\\right|+\\left|x+1\\right|", 3.0, 6.0)
        // 三角
        assertValue("y=\\sin x", Math.PI / 2, 1.0)
        assertValue("y=\\cos(2x)", 0.0, 1.0)
        assertValue("y=\\tan x", Math.PI / 4, 1.0)
        assertValue("y=\\sin 2x", Math.PI / 4, 1.0)
        assertValue("y=2\\sin x+1", Math.PI / 2, 3.0)
        assertValue("y=\\cot x", Math.PI / 4, 1.0)
        assertValue("y=\\sin^2 x", Math.PI / 2, 1.0)
        assertValue("y=\\cos^2 x - \\sin^2 x", 0.0, 1.0)
        assertValue("y=\\sin^2(2x)+\\cos^2(2x)", 1.0, 1.0)
        assertValue("y=2\\sin(3x+\\pi/4)", 0.0, 2.0 * Math.sin(Math.PI / 4))
        // 反三角（含 \sin^{-1} 写法）
        assertValue("y=\\arcsin x", 1.0, Math.PI / 2)
        assertValue("y=\\arccos x", 0.0, Math.PI / 2)
        assertValue("y=\\arctan x", 1.0, Math.PI / 4)
        assertValue("y=\\sin^{-1}x", 0.0, 0.0)
        // 指数 / 对数（中文口径：log / lg = 常用对数，ln = 自然对数）
        assertValue("y=e^x", 1.0, Math.E)
        assertValue("y=e^{2x}", 1.0, Math.E * Math.E)
        assertValue("y=e^{-x^2}", 0.0, 1.0)
        assertValue("y=2^{x}", 3.0, 8.0)
        assertValue("y=2^{x+1}", 3.0, 16.0)
        assertValue("y=3^x", 2.0, 9.0)
        assertValue("y=\\exp(x)", 0.0, 1.0)
        assertValue("y=\\ln x", Math.E, 1.0)
        assertValue("y=\\log x", 100.0, 2.0)
        assertValue("y=\\lg x", 1000.0, 3.0)
        assertValue("y=\\log_2 x", 8.0, 3.0)
        assertValue("y=\\log_{10} x", 1000.0, 3.0)
        assertValue("y=\\ln|x|", -Math.E, 1.0)
        // 常量 / 隐式乘法
        assertValue("y=2\\pi x", 1.0, 2 * Math.PI)
        assertValue("y=\\pi x", 2.0, 2 * Math.PI)
        assertValue("y=3x+1", 2.0, 7.0)
        assertValue("y=2(x+1)", 2.0, 6.0)
        assertValue("y=x(x+1)", 2.0, 6.0)
        assertValue("y=x^{3}-x", 2.0, 6.0)
        // UniCode 输入
        assertValue("y=x²", 3.0, 9.0)
        assertValue("y=x³", 2.0, 8.0)
        assertValue("y=√x", 16.0, 4.0)
        assertValue("y=∛x", 27.0, 3.0)
        assertValue("y=x−2", 1.0, -1.0)
        assertValue("y=x×2", 3.0, 6.0)
        assertValue("y=3÷x", 3.0, 1.0)
        assertValue("y=∣x∣", -2.0, 2.0)
        assertValue("y=sin（x）", Math.PI / 2, 1.0)
        // 定义前缀变体
        assertValue("f'(x)=2x+1", 1.0, 3.0)
        assertValue("\$y=x^2\$", 3.0, 9.0)
        assertValue("y=log_2 x", 8.0, 3.0)
        assertValue("x^2-2x+1", 2.0, 1.0)
    }

    // —— 该拒绝的必须拒绝（宁可不出图，也不画错）——

    @Test
    fun rejectsNonFunctions() {
        assertNull(FunctionExpr.compile("a+b+c"))          // 多个自变量
        assertNull(FunctionExpr.compile("1+2+3"))          // 纯常数
        assertNull(FunctionExpr.compile(""))
        assertNull(FunctionExpr.compile("\\text{无解}"))
        assertNull(FunctionExpr.compile("x^2=4"))          // 方程不是函数
        assertNull(FunctionExpr.compile("y=x^2=4"))        // 双等号
        assertNull(FunctionExpr.compile("x^2+y^2=1"))      // 隐式方程
        assertNull(FunctionExpr.compile("y=x+y"))          // 两个变量
        assertNull(FunctionExpr.compile("y<0"))            // 不等式
        // 0.9.6：`\begin{cases}` 已从「一律拒绝」转为「条件受限的分段函数」，
        //        拒绝面见 rejectsUnsupportedCases（Dirichlet/Thomae/Cantor/嵌套等）
        assertNull(FunctionExpr.compile("y=\\int_0^x t dt"))
        // 0.9.5：`\sum` 已从「一律拒绝」转为「有限项近似求值」，见 weierstrassSeriesIsPlottable；
        //       连乘/极限仍然拒绝（下面两条覆盖）
        assertNull(FunctionExpr.compile("y=\\prod_{n=1}^{3}x"))
        assertNull(FunctionExpr.compile("y=\\lim_{x\\to 0}\\frac{\\sin x}{x}"))
        assertNull(FunctionExpr.compile("y=(x+1"))         // 括号不匹配
        assertNull(FunctionExpr.compile("y=x+"))
        assertNull(FunctionExpr.compile("y="))
        assertNull(FunctionExpr.compile("y=我"))
        assertNull(FunctionExpr.compile("y=x^{}"))         // 空指数
        assertFalse(FunctionExpr.looksPlottable("x+y=1"))
        assertFalse(FunctionExpr.looksPlottable("1+1"))
    }

    // —— 0.9.5 级数求和（用户导出的 Weierstrass 函数）——

    /**
     * 用户真实回答原文（含句末句点）必须可画：
     * f(x)=Σ_{n=0}^{∞}(1/2)ⁿ·cos(13ⁿπx)
     *
     * x=0：cos(13ⁿ·π·0)=cos(0)=1，12 项部分和 = Σ_{n=0}^{11}2⁻ⁿ = 2 − 2⁻¹¹ = 1.99951171875。
     */
    @Test
    fun weierstrassSeriesIsPlottable() {
        val tex = "f(x)=\\sum_{n=0}^{\\infty}\\left(\\frac12\\right)^n\\cos(13^n\\pi x)."
        val a = FunctionExpr.analyze(tex)
        assertNotNull("级数应可画：$tex", a)
        assertTrue("预处理表达式不应为空", a!!.plain.isNotBlank())
        near(1.99951171875, a.fn(0.0), "weierstrass@0")
        // x=π：cos(13ⁿπ²) 没有解析化简，和独立实现对齐即可
        var direct = 0.0
        for (n in 0 until FunctionExpr.SUM_TERMS) {
            direct += Math.pow(0.5, n.toDouble()) *
                Math.cos(Math.pow(13.0, n.toDouble()) * Math.PI * Math.PI)
        }
        near(direct, a.fn(Math.PI), "weierstrass@π")
        val note = a.approxNote
        assertNotNull("无穷级数必须给出近似说明", note)
        assertTrue("说明应含截断项数：$note", note!!.contains(FunctionExpr.SUM_TERMS.toString()))
    }

    /** 有限上界按真实值逐项累加，不需要近似说明 */
    @Test
    fun finiteSumIsExact() {
        assertValue("\\sum_{n=0}^{4}x^n", 2.0, 31.0)                    // 1+2+4+8+16
        assertValue("\\sum_{k=1}^{3}\\frac{x^k}{k}", 2.0, 2.0 + 2.0 + 8.0 / 3.0)
        assertValue("\\sum_{n=0}^{4}x^n", 0.5, 1.9375)
        assertNull("有限和不该有近似说明", FunctionExpr.analyze("\\sum_{n=0}^{4}x^n")?.approxNote)
    }

    /** ∞ 一律截断为 SUM_TERMS=12 项：Σ_{n=0}^{11}2⁻ⁿ = 2 − 2⁻¹¹ */
    @Test
    fun infiniteSumTruncatedToSumTerms() {
        assertEquals(12, FunctionExpr.SUM_TERMS)
        assertValue("y=\\sum_{n=0}^{\\infty}x^n", 0.5, 2.0 - 1.0 / 2048.0)
        // Σ_{n=0}^{11}(x/2)ⁿ，x=0.5 时是等比 Σ0.25ⁿ = (1 − 0.25¹²)/0.75
        assertValue(
            "y=\\sum_{n=0}^{\\infty}\\left(\\frac12\\right)^n x^n",
            0.5,
            (1.0 - Math.pow(0.25, 12.0)) / 0.75,
        )
    }

    /** 超大有限上界不许真迭代（1e6 项×720 采样会卡死）：截断到 256 项并说明 */
    @Test
    fun hugeFiniteSumIsCappedAndNoted() {
        val t0 = System.nanoTime()
        val a = FunctionExpr.analyze("y=\\sum_{n=0}^{1000000}x")
        val ms = (System.nanoTime() - t0) / 1_000_000.0
        assertNotNull("大上界不该被拒绝（否则界面又没入口）", a)
        assertTrue("解析耗时 ${ms}ms 应 < 200ms", ms < 200.0)
        near(512.0, a!!.fn(2.0), "截断为 256 项后 f(2)=256×2")
        assertNotNull("截断必须给出说明", a.approxNote)
        assertTrue("说明应含 256：${a.approxNote}", a.approxNote!!.contains("256"))
    }

    /** 嵌套求和最多 2 层；指标不能与自变量 x 冲突；界必须是常量 */
    @Test
    fun sumNestingAndIndexRules() {
        assertValue("\\sum_{n=0}^{2}\\sum_{k=0}^{2}x^{n+k}", 2.0, 49.0)  // (1+2+4)²
        assertNull(FunctionExpr.compile("y=\\sum_{n=0}^{2}\\sum_{k=0}^{2}\\sum_{m=0}^{2}x"))
        assertNull(FunctionExpr.compile("y=\\sum_{x=0}^{3}x"))    // 指标叫 x
        assertNull(FunctionExpr.compile("y=\\sum_{n=0}^{x}x^n"))  // 界含自变量
        assertNull(FunctionExpr.compile("y=\\sum_{}^{}x"))
        assertNull(FunctionExpr.compile("y=\\sum_{n=0}"))
        assertNull(FunctionExpr.compile("y=\\sum_{n=0}^{\\infty}"))
        assertNull(FunctionExpr.compile("y=\\sum_{n=5}^{1}x"))    // 空区间
        assertNull(FunctionExpr.compile("y=\\sum_{n=0}^{4}n"))    // 纯常数（无自变量）
    }

    /** 真实回答里常见的排版噪声：\left( \right)、\cdot、\mathrm{e}、^\infty、句末句读 */
    @Test
    fun sumToleratesRealLatexNoise() {
        assertValue("y=\\left(\\frac12\\right)x", 2.0, 1.0)
        assertValue("\\sum_{n=0}^{4}n\\cdot x", 1.0, 10.0)
        assertValue("y=\\mathrm{e}^x", 1.0, Math.E)
        assertValue("y=\\sum_{n=0}^\\infty\\left(\\frac12\\right)^n\\cos x", 0.0, 1.99951171875)
        assertValue("y=x^2.", 3.0, 9.0)
        assertValue("y=x^2,", 3.0, 9.0)
        assertValue("y=x^2;", 3.0, 9.0)
    }

    @Test
    fun domainSuffixIsSplit() {
        val a = FunctionExpr.analyze("y=x^2, x \\in [0,1]")
        assertNotNull(a)
        assertNotNull(a!!.domain)
        near(0.0, a.domain!!.lo)
        near(1.0, a.domain!!.hi)
        near(0.25, a.fn(0.5))
        // 建议视野跟随定义域
        near(0.0, a.suggestLo)
        near(1.0, a.suggestHi)

        val b = FunctionExpr.analyze("f(x)=\\sqrt{x}, x>0")
        assertNotNull(b?.domain)
        assertTrue(b!!.domain!!.loOpen)
    }

    @Test
    fun suggestedRangeFollowsFeature() {
        val trig = FunctionExpr.analyze("y=\\sin x")
        assertNotNull(trig)
        assertTrue(trig!!.suggestHi - trig.suggestLo > 6.0)

        val log = FunctionExpr.analyze("y=\\ln x")
        assertNotNull(log)
        assertTrue(log!!.suggestLo > 0.0)

        val poly = FunctionExpr.analyze("y=x^2")
        assertNotNull(poly)
        assertTrue(poly!!.hasTrig.not() && poly.hasLog.not())
    }

    @Test
    fun acceptsFunctionShapes() {
        assertTrue(FunctionExpr.looksPlottable("x^2-2x+1"))
        assertTrue(FunctionExpr.looksPlottable("f(x)=\\frac{1}{x}"))
        assertTrue(FunctionExpr.looksPlottable("y=\\ln x"))
        assertTrue(FunctionExpr.looksPlottable("y=\\sin^2 x"))
        assertTrue(FunctionExpr.looksPlottable("y=\\dfrac{1}{x+1}"))
    }

    @Test
    fun neverThrowsOnGarbage() {
        // 崩溃回归：v0.9.3 在 Android 17 上因 ICU 拒绝未转义 } 而闪退，
        // 这里把当年触发闪退的式子与一批脏输入都跑一遍，只要求不抛异常。
        val garbage = listOf(
            "y=x_{1}+x_{2}",
            "y=a_{n}",
            "_\\{[^}]*\\}",
            "y=\\foo{x}",
            "y=" + "{".repeat(40),
            "y=\\frac{1}{",
            "$$$$",
            "y=\\text{}",
            "y=\\left|",
            "y=x^",
            "𝕪=𝕩",
            "y=\\sqrt[",
            "y=\\sin^{-}x",
            "y=\\log_{}x",
            "y=\\".repeat(30),
        )
        garbage.forEach { tex ->
            // 不崩即通过；返回 null 或函数都接受
            FunctionExpr.analyze(tex)
            FunctionExpr.looksPlottable(tex)
            FunctionExpr.latexToExpr(tex)
        }
    }

    // —— 0.9.6 分段函数（\begin{cases}）与 dist 级数 ——
    //
    // 期望值一律由数学定义给出：g(0.5)=0.25·sin(4)、h(0.5)=0.25·sin(2)、φ(0)=e⁻¹，
    // Takagi 按契约截断前 SUM_TERMS=12 项。注意 T(1/2)=1/2 而不是 0 ——
    // n=0 的项 dist(1/2,ℤ)=1/2，自相似式 T(x)=dist(x,ℤ)+T(2x)/2 在 x=1/2 同解。

    /** 卡面 1：g(x)=x²sin(1/x²)（x=0 处补 0）；x=√2 时 2·sin(1/2) */
    @Test
    fun piecewiseX2SinReciprocalSquare() {
        val tex = "g(x)=\\begin{cases}x^2\\sin\\dfrac{1}{x^2}, & x\\ne0,\\\\0, & x=0.\\end{cases}"
        assertValue(tex, 0.5, 0.25 * Math.sin(4.0))
        assertValue(tex, 0.0, 0.0)
        assertValue(tex, Math.sqrt(2.0), 2.0 * Math.sin(0.5))
    }

    /** 卡面 2：h(x)=x²sin(1/x)（x=0 处补 0）；x=2 时 4·sin(1/2) */
    @Test
    fun piecewiseX2SinReciprocal() {
        val tex = "h(x)=\\begin{cases}x^2\\sin\\dfrac1x, & x\\ne0,\\\\0, & x=0,\\end{cases}"
        assertValue(tex, 0.5, 0.25 * Math.sin(2.0))
        assertValue(tex, 0.0, 0.0)
        assertValue(tex, 2.0, 4.0 * Math.sin(0.5))
    }

    /** 卡面 3：φ(x)=e^{-1/(1-x²)}（|x|<1），|x|≥1 取 0：φ(0)=e⁻¹、φ(2)=0、φ(±1)=0 */
    @Test
    fun piecewiseSmoothBump() {
        val tex = "\\phi(x)=\\begin{cases}e^{-1/(1-x^2)}, & |x|<1,\\\\0, & |x|\\ge1.\\end{cases}"
        assertValue(tex, 0.0, Math.exp(-1.0))
        assertValue(tex, 2.0, 0.0)
        assertValue(tex, -2.0, 0.0)
        assertValue(tex, 1.0, 0.0)
        assertValue(tex, 0.5, Math.exp(-1.0 / (1.0 - 0.25)))
    }

    /**
     * 卡面 4：Takagi T(x)=Σ_{n=0}^{∞}2⁻ⁿ·dist(2ⁿx, ℤ)。
     * 12 项部分和；x=1/3 时 dist(2ⁿ/3,ℤ)≡1/3 ⇒ (1/3)Σ2⁻ⁿ=(2−2⁻¹¹)/3。
     */
    @Test
    fun takagiSeriesUsesDistToIntegers() {
        val tex = "T(x)=\\sum_{n=0}^{\\infty}\\frac{1}{2^n}\\operatorname{dist}(2^n x,\\mathbb Z),"
        val a = FunctionExpr.analyze(tex)
        assertNotNull("Takagi 应可画：$tex", a)
        fun direct(x: Double): Double {
            var s = 0.0
            for (n in 0 until FunctionExpr.SUM_TERMS) {
                val p = Math.pow(2.0, n.toDouble()) * x
                s += Math.pow(0.5, n.toDouble()) * Math.abs(p - Math.floor(p + 0.5))
            }
            return s
        }
        near(direct(0.0), a!!.fn(0.0), "takagi@0")
        near(0.5, a.fn(0.5), "takagi@1/2 = 1/2")
        near(direct(0.7), a.fn(0.7), "takagi@0.7")
        near((2.0 - Math.pow(0.5, 11.0)) / 3.0, a.fn(1.0 / 3.0), "takagi@1/3")
        assertNotNull("无穷级数必须给近似说明", a.approxNote)
    }

    /** dist 的三种写法；第二个参数只认 ℤ，别的集合一律 null */
    @Test
    fun distVariantsAndIntegerSetOnly() {
        assertValue("y=\\operatorname{dist}(x,\\mathbb Z)", 2.3, 0.3)
        assertValue("y=\\operatorname{dist}(x,\\mathbb{Z})", -2.3, 0.3)
        assertValue("y=\\mathrm{dist}(x, \\mathbb Z)", Math.PI, Math.PI - 3.0)
        assertValue("y=\\operatorname*{dist}(x,ℤ)", 0.5, 0.5)
        assertValue("y=\\operatorname{dist}(x, \\mathbb{Z})", -3.0, 0.0)
        assertNull("ℝ 不是整数集", FunctionExpr.compile("y=\\operatorname{dist}(x,\\mathbb R)"))
        assertNull("ℚ 不是整数集", FunctionExpr.compile("y=\\operatorname{dist}(x,\\mathbb Q)"))
        assertNull("区间不是整数集", FunctionExpr.compile("y=\\operatorname{dist}(x,[0,1])"))
        assertNull("参数个数不对", FunctionExpr.compile("y=\\operatorname{dist}(x)"))
        assertNull("未知 operatorname", FunctionExpr.compile("y=\\operatorname{argmax}(x)"))
    }

    /** cases 语法变体：`\\[2mm]`、`\text{if}`、a≤x≤b、常值分支、顺序优先、常量条件、定义域后缀 */
    @Test
    fun casesSyntaxVariants() {
        // `\\[2mm]` 行距可选参数
        assertValue("f(x)=\\begin{cases}1, & x<0 \\\\[2mm] 2, & x\\ge0\\end{cases}", -0.5, 1.0)
        assertValue("f(x)=\\begin{cases}1, & x<0 \\\\[2mm] 2, & x\\ge0\\end{cases}", 0.0, 2.0)
        // a≤x≤b 双边界；区间外没人命中 → NaN（绘图端在这里断开）
        val band = "f(x)=\\begin{cases}1 & 0<x<1\\\\ 2 & 1\\le x\\le 2\\end{cases}"
        assertValue(band, 0.5, 1.0)
        assertValue(band, 2.0, 2.0)
        assertTrue("都不命中应返回 NaN", FunctionExpr.compile(band)!!(3.0).isNaN())
        // `\text{if }` 前缀
        assertValue("f(x)=\\begin{cases}1 & \\text{if } x>0\\\\ 0 & \\text{if } x\\le 0\\end{cases}", 5.0, 1.0)
        assertValue("f(x)=\\begin{cases}1 & \\text{if } x>0\\\\ 0 & \\text{if } x\\le 0\\end{cases}", -5.0, 0.0)
        // 常值分支（阶跃函数）：分支里没有 x，但仍以 x 为自变量
        assertValue("f(x)=\\begin{cases}1 & x>0\\\\ -1 & x<0\\end{cases}", 2.0, 1.0)
        assertValue("f(x)=\\begin{cases}1 & x>0\\\\ -1 & x<0\\end{cases}", -2.0, -1.0)
        // 按顺序取第一个命中的分支
        assertValue("f(x)=\\begin{cases}7 & x>0\\\\ 9 & x>0\\end{cases}", 1.0, 7.0)
        // 条件里的常量可含 \frac / \pi；也支持反序写法 1>x
        assertValue("f(x)=\\begin{cases}1 & x<\\frac12\\\\ 2 & x\\ge\\frac12\\end{cases}", 0.4, 1.0)
        assertValue("f(x)=\\begin{cases}1 & x<\\pi\\\\ 2 & x\\ge\\pi\\end{cases}", 4.0, 2.0)
        assertValue("f(x)=\\begin{cases}1 & 1>x\\\\ 2 & 1\\le x\\end{cases}", 0.0, 1.0)
        // `\begin {cases}` 空格变体 + 尾部定义域
        assertValue("f(x)=\\begin {cases} 1 & x>0 \\\\ 0 & x\\le0\\end {cases}", 1.0, 1.0)
        val dom = FunctionExpr.analyze("f(x)=\\begin{cases}1 & x>0\\\\ 0 & x\\le0\\end{cases}, x\\in[-1,1]")
        assertNotNull(dom?.domain)
        near(-1.0, dom!!.domain!!.lo)
        near(1.0, dom.domain!!.hi)
    }

    /** cases 的拒绝面：条件越界 / 分支里有未知符号 / 结构不合规 → 整体 null（宁可不出图） */
    @Test
    fun rejectsUnsupportedCases() {
        // 条件里出现集合符号：Dirichlet / Thomae 不可计算
        assertNull(
            "Dirichlet",
            FunctionExpr.compile("f(x)=\\begin{cases}1 & x\\in\\mathbb Q\\\\ 0 & x\\notin\\mathbb Q\\end{cases}"),
        )
        assertNull(
            "Thomae",
            FunctionExpr.compile("f(x)=\\begin{cases}1/q & x=p/q\\\\ 0 & x\\notin\\mathbb Q\\end{cases}"),
        )
        // 康托函数：分支里自引用 C(3x)，未知函数必须拒绝
        assertNull(
            "Cantor 自引用",
            FunctionExpr.compile(
                "C(x)=\\begin{cases}\\frac12 C(3x) & 0\\le x\\le\\frac13\\\\ \\frac12 & \\frac13<x<\\frac23\\end{cases}",
            ),
        )
        // 条件里出现非 x 变量
        assertNull("条件里 p", FunctionExpr.compile("f(x)=\\begin{cases}1 & p>0\\\\ 0 & p<0\\end{cases}"))
        // 分支里出现未知变量 / 未知函数
        assertNull("分支里 p", FunctionExpr.compile("f(x)=\\begin{cases}p & x>0\\\\ 0 & x<0\\end{cases}"))
        assertNull("分支里 gcd", FunctionExpr.compile("f(x)=\\begin{cases}\\gcd(x,2) & x>0\\\\ 0 & x<0\\end{cases}"))
        // 嵌套 / 结构不合规
        assertNull(
            "嵌套 cases",
            FunctionExpr.compile(
                "f(x)=\\begin{cases}\\begin{cases}1&x>0\\\\0&x<0\\end{cases} & x>1\\\\ 2 & x<1\\end{cases}",
            ),
        )
        assertNull("只有一行", FunctionExpr.compile("f(x)=\\begin{cases}1 & x>0\\end{cases}"))
        assertNull("三列", FunctionExpr.compile("f(x)=\\begin{cases}1 & x>0 & 3\\\\ 0 & x<0 & 4\\end{cases}"))
        assertNull("尾部杂字", FunctionExpr.compile("f(x)=\\begin{cases}1 & x>0\\\\0 & x<0\\end{cases} extra"))
        assertNull("条件自相矛盾", FunctionExpr.compile("f(x)=\\begin{cases}1 & 1<x<0\\\\ 0 & x<0\\end{cases}"))
        assertNull(
            "条件不是 x 的一次比较",
            FunctionExpr.compile("f(x)=\\begin{cases}1 & x^2<1\\\\ 0 & x^2\\ge1\\end{cases}"),
        )
    }

    /** cases / dist 的脏输入：不崩即通过（返回 null 或函数都接受） */
    @Test
    fun casesAndDistNeverThrow() {
        val garbage = listOf(
            "f(x)=\\begin{cases}",
            "f(x)=\\begin{cases}\\\\",
            "f(x)=\\begin{cases}&\\end{cases}",
            "\\begin{cases}~~~&~~~\\\\&\\end{cases}",
            "f(x)=\\begin{cases}|x|<&x>0\\\\0&x<0\\end{cases}",
            "f(x)=\\begin{cases}1&x>" + "<".repeat(60) + "\\\\0&x<0\\end{cases}",
            "f(x)=\\operatorname{dist}(" + "(".repeat(20) + ",Z)",
            "f(x)=\\operatorname{dist}(x," + "\\mathbb{Z".repeat(5) + ")",
            "f(x)=\\begin{cases}1&x<1<2<3<4\\\\0&x<0\\end{cases}",
            "f(x)=\\begin{cases}1&\\text{otherwise}\\\\0&x<0\\end{cases}",
            "f(x)=\\begin{cases}1&x>0\\\\ \\end{array}",
        )
        garbage.forEach { tex ->
            FunctionExpr.analyze(tex)
            FunctionExpr.looksPlottable(tex)
            FunctionExpr.latexToExpr(tex)
        }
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
        assertEquals(found.size, found.map { it.tex }.distinct().size)
    }

    @Test
    fun finderKeepsDomainAndStopsAtProse() {
        val withDomain = FunctionFinder.find("所以 y=x^2, x\\in[0,1] 上单调递增。")
        assertTrue(withDomain.isNotEmpty())
        assertEquals("x^2, x\\in[0,1]", withDomain.first().tex)
        assertNotNull(FunctionExpr.analyze(withDomain.first().tex)?.domain)

        val prose = FunctionFinder.find("结论：y=x^2 的最小值是 0。")
        assertTrue(prose.isNotEmpty())
        assertEquals("x^2", prose.first().tex)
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
        assertNotNull(cards[0].passage)
        assertFalse(cards[0].followUp)
        assertNotNull(cards[1].passage)
        assertTrue(cards[1].followUp)
        assertEquals("B", cards[1].answer)
    }
}
