package com.ink.chat.ui.plot

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.sin

/**
 * G 路回归（0.9.6 / task-11）：真实语料 12 块（分段函数 + dist 级数）+ 拒绝集 + 不误判 + 不崩。
 *
 * 语料来源：`静墨-给我一个有趣的函数-20261205-1331.json`（2026-12-05 13:31 导出）里
 * 第二条 assistant 回答的 12 个 `\[ ... \]` 块，**逐字照抄**：`\\[2mm]` 换行、行尾逗号/
 * 句点、`\operatorname{dist}`、`\dfrac` 都保持原样。真实输入长什么样，回归就用什么样；
 * 不手工美化（否则测的是美化后的输入，不是用户那次真实回答）。
 *
 * 设计原则（与 C 路 [PlotRegressionTest] 一致）：
 * 1) 期望值一律由**数学定义**手算，不看实现；容差 1e-6；
 * 2) 拒绝用例要求 analyze / compile / looksPlottable 三个入口口径一致（null / null / false）
 *    —— 宁可不出图，也不画错线；
 * 3) 纯 JUnit4，零新依赖。
 *
 * 与 F 路（plot-piece，`FunctionExpr.kt`）的依赖：标了「依赖 F」的用例在 F 落地前红属预期。
 * 参数值以数学定义为准，不许为了变绿去放宽期望或改实现。
 */
class PlotRegression2Test {

    private companion object {
        /** 数值容差：契约要求 1e-6 */
        const val TOL = 1e-6

        // ================================================================
        // 一、12 块语料（逐字照抄，顺序与素材一致）
        // ================================================================

        /** 块 1：康托函数（魔鬼阶梯），三分递归自引用 */
        val BLOCK_CANTOR = """
            C(x)=
            \begin{cases}
            \frac12 C(3x), & 0\le x\le \frac13,\\[2mm]
            \frac12, & \frac13\le x\le \frac23,\\[2mm]
            \frac12+\frac12 C(3x-2), & \frac23\le x\le 1.
            \end{cases}
        """.trimIndent()

        /** 块 2：康托函数导数恒等式 C'(x)=0（几乎处处） */
        val BLOCK_CANTOR_DERIV = "C'(x)=0\\quad \\text{几乎处处成立}."

        /** 块 3：Thomae 函数（必要条件里带 gcd(p,q)=1，依赖既约分数） */
        val BLOCK_THOMAE = """
            f(x)=
            \begin{cases}
            \dfrac1q, & x=\dfrac pq,\ \gcd(p,q)=1,\ q>0,\\[2mm]
            0, & x\notin\mathbb Q.
            \end{cases}
        """.trimIndent()

        /** 块 4：积分等式 ∫_0^1 f(x) dx = 0 */
        val BLOCK_INTEGRAL = "\\int_0^1 f(x)\\,dx=0."

        /** 块 5：高木函数（Takagi / blancmange），dist(2^n x, Z) 级数 */
        val BLOCK_TAKAGI = """
            T(x)=\sum_{n=0}^{\infty}\frac{1}{2^n}
            \operatorname{dist}(2^n x,\mathbb Z),
        """.trimIndent()

        /** 块 6：Dirichlet 函数（x ∈ Q 判据） */
        val BLOCK_DIRICHLET = """
            D(x)=
            \begin{cases}
            1, & x\in\mathbb Q,\\
            0, & x\notin\mathbb Q.
            \end{cases}
        """.trimIndent()

        /** 块 7：g(x)=x²sin(1/x²)（x≠0 时），0（x=0 时） */
        val BLOCK_G = """
            g(x)=
            \begin{cases}
            x^2\sin\dfrac{1}{x^2}, & x\ne0,\\
            0, & x=0.
            \end{cases}
        """.trimIndent()

        /** 块 8：h(x)=x²sin(1/x)（x≠0 时），0（x=0 时）；注意素材结尾是逗号 */
        val BLOCK_H = """
            h(x)=
            \begin{cases}
            x^2\sin\dfrac1x, & x\ne0,\\
            0, & x=0,
            \end{cases}
        """.trimIndent()

        /** 块 9：平滑隆起 φ(x)=e^{-1/(1-x²)}（|x|<1），0（|x|≥1） */
        val BLOCK_PHI = """
            \phi(x)=
            \begin{cases}
            e^{-1/(1-x^2)}, & |x|<1,\\
            0, & |x|\ge1.
            \end{cases}
        """.trimIndent()

        /** 块 10：ζ(s) 的级数定义（复变量 + Re(s)>1） */
        val BLOCK_ZETA_SERIES = "\\zeta(s)=\\sum_{n=1}^{\\infty}\\frac1{n^s},\n\\quad \\Re(s)>1."

        /** 块 11：ζ 的欧拉乘积（对素数连乘） */
        val BLOCK_ZETA_PRODUCT = "\\zeta(s)=\\prod_{p\\ \\text{素数}}\\left(1-p^{-s}\\right)^{-1},"

        /** 块 12：Peano 曲线，[0,1]→[0,1]² 的连续满射（不是 y=f(x)） */
        val BLOCK_PEANO = "P:[0,1]\\longrightarrow [0,1]^2,"

        /** 12 块，顺序即素材出现顺序（下标用于语料级断言） */
        val CORPUS: List<Pair<String, String>> = listOf(
            "1.康托函数" to BLOCK_CANTOR,
            "2.康托导数恒等式" to BLOCK_CANTOR_DERIV,
            "3.Thomae" to BLOCK_THOMAE,
            "4.积分等式" to BLOCK_INTEGRAL,
            "5.高木函数 Takagi" to BLOCK_TAKAGI,
            "6.Dirichlet" to BLOCK_DIRICHLET,
            "7.g=x²sin(1/x²)" to BLOCK_G,
            "8.h=x²sin(1/x)" to BLOCK_H,
            "9.平滑隆起 φ" to BLOCK_PHI,
            "10.ζ(s) 级数" to BLOCK_ZETA_SERIES,
            "11.ζ 欧拉乘积" to BLOCK_ZETA_PRODUCT,
            "12.Peano 曲线" to BLOCK_PEANO,
        )

        /** 数学上就是一元实函数、应当可画的 4 块（语料下标） */
        val PLOTTABLE_INDEXES = listOf(4, 6, 7, 8)

        /** 只含 dist、不含 cases 的模板（供畸形语料突变覆盖 dist 路径） */
        const val BLOCK_DIST_ONLY = "y=\\sum_{n=0}^{\\infty}\\frac{1}{2^n}\\operatorname{dist}(2^n x,\\mathbb Z)"
    }

    // ====================================================================
    // 二、必须可画（4 条，数值按数学定义手算，容差 1e-6）
    // ====================================================================

    /**
     * 素材块 7：g(x)=x²sin(1/x²)（x≠0），g(0)=0。
     *
     * 手算：
     * - g(0.5) = 0.5² · sin(1/0.5²) = 0.25 · sin(4)；
     * - g(0) = 0 —— 由第二分支直接给出（不是 0 处的极限，极限不存在）；
     * - g(−0.5) = 0.25 · sin(4) —— x² 是偶函数，sin(1/x²) 也是偶函数，故 g 为偶函数。
     *
     * 依赖 F：`\begin{cases}` 分支求值 + `\sin\dfrac{1}{x^2}`（`\dfrac` 不带括号直接作参数）。
     */
    @Test
    fun piecewiseXSquaredSinReciprocalSquare() {
        val a = plot(BLOCK_G)
        assertAt(a, BLOCK_G, 0.5, 0.25 * sin(4.0), "g(0.5)=0.25·sin4")
        assertAt(a, BLOCK_G, 0.0, 0.0, "g(0)=0（第二分支）")
        assertAt(a, BLOCK_G, -0.5, 0.25 * sin(4.0), "g(-0.5)=g(0.5)（偶函数）")
    }

    /**
     * 素材块 8：h(x)=x²sin(1/x)（x≠0），h(0)=0。
     *
     * 手算：
     * - h(0.5) = 0.25 · sin(1/0.5) = 0.25 · sin(2)；
     * - h(0) = 0 —— 第二分支；
     * - h(−0.5) = 0.25 · sin(−2) = −0.25 · sin(2) —— x² 偶、sin(1/x) 奇，故 h 奇。
     *
     * 依赖 F：`\begin{cases}` + `\sin\dfrac1x`（`\dfrac1x` 无花括号的简写，素材原样）。
     */
    @Test
    fun piecewiseXSquaredSinReciprocal() {
        val a = plot(BLOCK_H)
        assertAt(a, BLOCK_H, 0.5, 0.25 * sin(2.0), "h(0.5)=0.25·sin2")
        assertAt(a, BLOCK_H, 0.0, 0.0, "h(0)=0（第二分支）")
        assertAt(a, BLOCK_H, -0.5, -0.25 * sin(2.0), "h(-0.5)=-0.25·sin2（奇函数）")
    }

    /**
     * 素材块 9：φ(x)=e^{−1/(1−x²)}（|x|<1），0（|x|≥1）。
     *
     * 手算：
     * - φ(0) = e^{−1/(1−0)} = e^{−1} = 1/e；
     * - φ(0.5) = e^{−1/(1−0.25)} = e^{−1/0.75} = e^{−4/3}；
     * - φ(2) = 0、φ(−2) = 0 —— |x|≥1 分支；
     * - φ(1) = 0 —— 边界是闭的（`|x|<1` 不成立），必须走第二分支，不是 e^{−1/0} 的 NaN。
     *
     * 依赖 F：`\begin{cases}` + 含绝对值的 x 比较（`|x|<1` / `|x|\ge1`）+ 指数上的
     * `-1/(1-x^2)`（负号、括号与除法优先级）。
     */
    @Test
    fun piecewiseSmoothBump() {
        val a = plot(BLOCK_PHI)
        assertAt(a, BLOCK_PHI, 0.0, exp(-1.0), "φ(0)=1/e")
        assertAt(a, BLOCK_PHI, 0.5, exp(-1.0 / 0.75), "φ(0.5)=e^{-1/0.75}")
        assertAt(a, BLOCK_PHI, 2.0, 0.0, "φ(2)=0（|x|≥1 分支）")
        assertAt(a, BLOCK_PHI, -2.0, 0.0, "φ(-2)=0（|x|≥1 分支）")
        assertAt(a, BLOCK_PHI, 1.0, 0.0, "φ(1)=0（|x|<1 不成立，边界走第二分支）")
    }

    /**
     * 素材块 5：高木函数 T(x)=Σ_{n=0}^{∞} 2^{−n}·dist(2^n x, Z)，dist(y,Z)=min_m|y−m|。
     *
     * 按定义手算（12 项截断对这些点恰好是精确值，因为 n 大到 2^n·x 为整数后余项全为 0）：
     * - T(0)   = dist(0)=0，其余项 dist(0)=0 → 0；
     * - T(0.5) = dist(0.5)=0.5（n=0 项），n≥1 时 2^n·0.5 是整数 → 0，故 0.5；
     *   **注意：任务卡原写 T(0.5)=0 有误，lead 2026-12-05 13:39 已勘误为 0.5。**
     * - T(0.25)= dist(0.25)=0.25（n=0）+ (1/2)·dist(0.5)=0.25（n=1）；n≥2 为 0 → 0.5；
     * - T(0.75)= dist(0.75)=0.25（n=0）+ (1/2)·dist(1.5)=0.25（n=1）；n≥2 为 0 → 0.5。
     *
     * 依赖 F：`\operatorname{dist}(A,\mathbb Z)` = |A − round(A)|，以及 `\sum` 里含 x 与指标 n。
     */
    @Test
    fun takagiSeries() {
        val a = plot(BLOCK_TAKAGI)
        assertAt(a, BLOCK_TAKAGI, 0.0, 0.0, "T(0)=0")
        assertAt(a, BLOCK_TAKAGI, 0.5, 0.5, "T(0.5)=0.5（n=0 项）")
        assertAt(a, BLOCK_TAKAGI, 0.25, 0.5, "T(0.25)=0.25+0.5·0.5")
        assertAt(a, BLOCK_TAKAGI, 0.75, 0.5, "T(0.75)=0.25+0.5·0.5")
    }

    // ====================================================================
    // 三、必须拒绝（9 条：素材 8 块 + 卡片点名的 Conway）
    // ====================================================================

    /** 块 1：康托函数靠三分递归自引用 C(3x)，不能用有限表达式算；返回 null 而不是画错。 */
    @Test
    fun cantorFunctionRejected() {
        assertRejected(BLOCK_CANTOR)
    }

    /** 块 2：C'(x)=0 是「导数恒等式」不是 y=f(x)；左边带撇号、右边是常数。 */
    @Test
    fun cantorDerivativeIdentityRejected() {
        assertRejected(BLOCK_CANTOR_DERIV)
    }

    /**
     * 块 3：Thomae 函数值 1/q 取决于 x 的**既约分数表示**（gcd(p,q)=1），
     * 浮点 x 没有 q 可言，不可计算 —— 必须拒绝。
     */
    @Test
    fun thomaeFunctionRejected() {
        assertRejected(BLOCK_THOMAE)
    }

    /** 块 4：∫_0^1 f(x) dx = 0 是积分等式，不是一元显函数。 */
    @Test
    fun integralIdentityRejected() {
        assertRejected(BLOCK_INTEGRAL)
    }

    /** 块 6：Dirichlet 函数按 x∈Q 取值，浮点判不了有理数，不可计算 —— 必须拒绝。 */
    @Test
    fun dirichletFunctionRejected() {
        assertRejected(BLOCK_DIRICHLET)
    }

    /**
     * 块 10：ζ(s)=Σ n^{−s}（Re(s)>1）。素材定义在复平面上（解析延拓后才叫 ζ），
     * 不是 y=f(x) 的实函数；尾部 `\Re(s)>1` 是解析延拓前提，不是绘图定义域。
     */
    @Test
    fun zetaSeriesRejected() {
        assertRejected(BLOCK_ZETA_SERIES)
    }

    /** 块 11：ζ 的欧拉乘积（对素数连乘），不是一元实函数的初等写法。 */
    @Test
    fun zetaEulerProductRejected() {
        assertRejected(BLOCK_ZETA_PRODUCT)
    }

    /** 块 12：Peano 曲线 P:[0,1]→[0,1]² 是二维满射，不是 y=f(x)。 */
    @Test
    fun peanoCurveRejected() {
        assertRejected(BLOCK_PEANO)
    }

    /**
     * Conway 基 13 函数：任务卡点名要求拒绝，但素材第 5 节只有文字描述、没有 `\[...\]` 块，
     * 因此不在 12 块语料内（不参与「可画集合 == 4」断言）。这里用它的自然写法作拒绝用例：
     * 取值依赖 13 进制展开的每一位，不可用初等表达式计算。
     */
    @Test
    fun conwayBase13Rejected() {
        assertRejected("f(x)=\\operatorname{Conway}_{13}(x)")
        assertRejected("f(x)=c_{13}(x)")
    }

    // ====================================================================
    // 四、不误判：普通函数仍可画且数值正确（防止 cases/dist 改动放大可画集合）
    // ====================================================================

    /** y=x^2：3² = 9 */
    @Test
    fun plainQuadraticStillPlottable() {
        val tex = "y=x^2"
        assertAt(plot(tex), tex, 3.0, 9.0, "x^2")
    }

    /** y=\sin x：sin(π/2) = 1 */
    @Test
    fun plainSinStillPlottable() {
        val tex = "y=\\sin x"
        assertAt(plot(tex), tex, Math.PI / 2, 1.0, "sin x")
    }

    /** y=|x|：|−3| = 3（绝对值与 cases 的条件写法同源，改动不能弄坏它） */
    @Test
    fun plainAbsStillPlottable() {
        val tex = "y=|x|"
        assertAt(plot(tex), tex, -3.0, 3.0, "|x|")
    }

    /** y=e^x：e¹ = e */
    @Test
    fun plainExpStillPlottable() {
        val tex = "y=e^x"
        assertAt(plot(tex), tex, 1.0, Math.E, "e^x")
    }

    // ====================================================================
    // 五、语料级：12 块整体过一遍，可画集合必须恰好是那 4 块
    // ====================================================================

    /**
     * 只允许数学上真是一元实函数的 4 块（Takagi、g、h、φ）通过；
     * Cantor / C'(x)=0 / Thomae / ∫ / Dirichlet / ζ 级数 / ζ 乘积 / Peano 必须一律 null。
     *
     * 这条是本次改动最危险的回归面：为了让 `\operatorname{dist}(…,\mathbb Z)` 通过，
     * 很容易顺手放开 `\mathbb` / `\begin` 的拒绝规则，从而把 `\mathbb Q`（Dirichlet、
     * Thomae）或 `\prod`（ζ 欧拉乘积）一起放进来 —— 一旦发生，这条用例立刻报出具体块。
     */
    @Test
    fun corpusPlottableSetIsExactlyTheFourMathFunctions() {
        assertEquals("语料必须恰好 12 块", 12, CORPUS.size)
        val plottable = CORPUS.mapIndexedNotNull { idx, (name, tex) ->
            if (FunctionExpr.looksPlottable(tex)) idx else null
        }
        val names = plottable.map { CORPUS[it].first }
        assertEquals(
            "可画集合应恰好是 4 条数学上的一元实函数（Takagi/g/h/φ），实际：$names",
            PLOTTABLE_INDEXES,
            plottable,
        )
        // 这 4 块不仅「非 null」，还要给得出有限值
        PLOTTABLE_INDEXES.forEach { idx ->
            val (name, tex) = CORPUS[idx]
            val a = FunctionExpr.analyze(tex)
            assertNotNull("$name 应可画（analyze 非 null）", a)
            val y = a!!.fn(0.5)
            assertTrue("$name 在 x=0.5 应得有限值，实际 $y", y.isFinite())
        }
    }

    // ====================================================================
    // 六、不崩不慢：200 条含 cases/dist 的畸形输入
    // ====================================================================

    /**
     * 对 200 条畸形输入（缺分支、缺 &、缺换行、条件写错、cases 嵌套、dist 缺参/缺右括号、
     * 半截公式、超长重复）调用 `analyze`：
     * - 任何一条都不许抛异常（UI 里抛 = 闪退）；
     * - 单条耗时 < 200ms（解析必须线性收住，不许在病态输入上卡住主线程）；
     * - 结果允许是 null 或合法函数；返回了函数就必须能安全求值。
     *
     * 语料由「手写种子 + 固定种子的真实块突变」组成，可复现；每条都含
     * `\begin{cases}` 或 `dist`（本次改动的两个新入口）。
     */
    @Test
    fun malformedCasesAndDistNeverThrowOrHang() {
        val corpus = malformedCorpus()
        assertEquals("语料必须恰好 200 条", 200, corpus.size)
        corpus.forEachIndexed { idx, tex ->
            assertTrue(
                "#$idx 必须含 cases/dist 入口：${preview(tex)}",
                tex.contains("\\begin{cases}") || tex.contains("dist"),
            )
        }
        // 预热：首条不计 JIT 开销（预热本身也不许抛）
        repeat(3) {
            FunctionExpr.analyze("y=x")
            FunctionExpr.analyze(BLOCK_TAKAGI)
            FunctionExpr.analyze(BLOCK_CANTOR)
        }
        corpus.forEachIndexed { idx, tex ->
            val t0 = System.nanoTime()
            val result = try {
                FunctionExpr.analyze(tex)
            } catch (t: Throwable) {
                throw AssertionError("#$idx analyze 抛异常：${preview(tex)}", t)
            }
            val ms = (System.nanoTime() - t0) / 1_000_000.0
            assertTrue(
                "#$idx analyze 耗时 ${"%.1f".format(ms)}ms（上限 200ms）：${preview(tex)}",
                ms < 200.0,
            )
            // 万一解析成功，求值也不许抛
            try {
                result?.fn?.invoke(0.5)
                result?.fn?.invoke(-0.5)
            } catch (t: Throwable) {
                throw AssertionError("#$idx 求值抛异常：${preview(tex)}", t)
            }
        }
    }

    /**
     * 200 条畸形语料：手写种子覆盖题卡点名的四类（缺分支 / 缺 & / 条件写错 / 嵌套），
     * 其余用固定种子对真实块做字符级突变（删 / 改 / 插），并保证每条仍含 cases 或 dist。
     */
    private fun malformedCorpus(): List<String> {
        val out = mutableListOf(
            // —— 缺分支 / 空 cases / 单分支 ——
            "y=\\begin{cases}",
            "y=\\begin{cases}\\end{cases}",
            "y=\\begin{cases}1, & x>0\\end{cases}",
            "y=\\begin{cases}1, & x>0,\\\\0, & \\end{cases}",
            "y=\\begin{cases}x^2\\end{cases}",
            "y=\\begin{cases}1,\\\\0,\\\\x\\end{cases}",
            // —— 缺 & / 缺换行 \\ ——
            "y=\\begin{cases}1 x>0\\\\0 x<0\\end{cases}",
            "y=\\begin{cases}1, x>0\\\\0, x<0\\end{cases}",
            "y=\\begin{cases}1, & x>0 , & x<1\\\\0, & x<0\\end{cases}",
            "y=\\begin{cases}1 & & x>0\\\\0, & x<0\\end{cases}",
            // —— 条件写错：半截比较、多变量、三角函数条件、区间集合 ——
            "y=\\begin{cases}1, & x=\\\\0, & x<0\\end{cases}",
            "y=\\begin{cases}1, & 2x>0\\\\0, & x*y<0\\end{cases}",
            "y=\\begin{cases}1, & \\sin x>0\\\\0, & x<0\\end{cases}",
            "y=\\begin{cases}1, & x>\\\\0, & x<0\\end{cases}",
            "y=\\begin{cases}1, & <0\\\\0, & x<0\\end{cases}",
            "y=\\begin{cases}1, & x\\in\\mathbb Q\\\\0, & x\\notin\\mathbb Q\\end{cases}",
            "y=\\begin{cases}1, & x\\ge 0\\le 1\\\\0, & x<-1\\end{cases}",
            "y=\\begin{cases}1, & |x<1\\\\0, & |x|\\ge1\\end{cases}",
            // —— 嵌套 / 深层递归 ——
            "y=" + "\\begin{cases}".repeat(20) + "x" + "\\end{cases}".repeat(20),
            "y=\\begin{cases}\\begin{cases}\\end{cases}",
            "y=\\begin{cases}1, & x>0\\\\\\begin{cases}2, & x<1\\end{cases}0, & x<0\\end{cases}",
            // —— dist 畸形 ——
            "y=\\operatorname{dist}(x)",
            "y=\\operatorname{dist}(x,",
            "y=\\operatorname{dist}(,\\mathbb Z)",
            "y=\\operatorname{dist}(2^n x,\\mathbb Z",
            "y=\\sum_{n=0}^{\\infty}\\operatorname{dist}(2^n x)",
            "y=\\operatorname{dist}(x,\\mathbb Z)+\\operatorname{dist}(x,\\mathbb Q)",
            "y=\\operatorname{dist}(x,\\mathbb Z,\\mathbb Q)",
            "y=dist(x)",
            "y=dist(x, Z)",
            "y=\\operatorname{dist}(\\operatorname{dist}(x))",
            // —— 括号不平衡 / 半截 / 超长 ——
            "y=\\begin{cases}1, & x>0\\\\0, & x<0",
            "y=\\begin{cases}" + "{".repeat(60) + "1, & x>0" + "}".repeat(60) + "\\end{cases}",
            "y=" + "\\begin{cases}1, & x>0\\\\".repeat(40) + "0, & x<0\\end{cases}",
            "y=" + "\\operatorname{dist}(2^n x,".repeat(40) + "\\mathbb Z)",
            "y=\\begin{cases}" + "x^2\\sin\\dfrac{1}{x^2}, & x\\ne0,\\\\".repeat(30) + "0, & x=0.\\end{cases}",
            // —— 合法但刁钻：不该崩（结果不限） ——
            "y=\\begin{cases}1, & x>0\\\\0, & x\\le0\\end{cases}",
            "y=\\operatorname{dist}(x,\\mathbb Z)",
        )

        val rnd = java.util.Random(0x0961A7E5L) // 固定种子：可复现
        val templates = listOf(BLOCK_CANTOR, BLOCK_G, BLOCK_H, BLOCK_PHI, BLOCK_DIST_ONLY)
        val alphabet = "\\{}()[]&,;.^_|<=>+*/ 0123456789xnpqsZKz\t\n"
        var guard = 0
        while (out.size < 200) {
            guard++
            if (guard > 20_000) throw AssertionError("畸形语料生成失败（无法凑满 200 条含 cases/dist 的输入）")
            val sb = StringBuilder(templates[rnd.nextInt(templates.size)])
            val muts = 1 + rnd.nextInt(4)
            repeat(muts) {
                if (sb.isEmpty()) return@repeat
                when (rnd.nextInt(3)) {
                    0 -> sb.deleteCharAt(rnd.nextInt(sb.length))
                    1 -> sb.setCharAt(rnd.nextInt(sb.length), alphabet[rnd.nextInt(alphabet.length)])
                    else -> sb.insert(rnd.nextInt(sb.length + 1), alphabet[rnd.nextInt(alphabet.length)])
                }
            }
            val s = sb.toString()
            if (s.contains("\\begin{cases}") || s.contains("dist")) out += s
        }
        return out
    }

    // ====================================================================
    // 辅助
    // ====================================================================

    /** 断言可画：analyze 非 null、建议视野合法 */
    private fun plot(tex: String): FunctionExpr.Analysis {
        val a = FunctionExpr.analyze(tex)
        assertNotNull("应识别为可画函数，实际 null（块：${preview(tex)}）", a)
        val r = a!!
        assertTrue(
            "建议视野应非空：${preview(tex)}（lo=${r.suggestLo}, hi=${r.suggestHi}）",
            r.suggestHi > r.suggestLo,
        )
        return r
    }

    /** 断言 a.fn(x) 与数学期望值一致（容差 1e-6，且必须有限） */
    private fun assertAt(a: FunctionExpr.Analysis, tex: String, x: Double, expected: Double, note: String) {
        val actual = a.fn(x)
        assertTrue(
            "$note：x=$x 期望 $expected，实际 $actual（块：${preview(tex)}）",
            actual.isFinite() && abs(actual - expected) <= TOL,
        )
    }

    /** 必须拒绝：analyze / compile / looksPlottable 三个公开入口口径一致 */
    private fun assertRejected(tex: String) {
        assertNull("analyze 必须拒绝（返回 null）：${preview(tex)}", FunctionExpr.analyze(tex))
        assertNull("compile 必须拒绝：${preview(tex)}", FunctionExpr.compile(tex))
        assertFalse("looksPlottable 必须为 false：${preview(tex)}", FunctionExpr.looksPlottable(tex))
    }

    private fun preview(tex: String): String {
        val oneLine = tex.replace('\n', ' ').replace('\t', ' ')
        return if (oneLine.length <= 120) oneLine else oneLine.take(120) + "…"
    }
}
