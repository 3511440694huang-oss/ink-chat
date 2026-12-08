# 函数图像引擎（0.9.4 重写）

> 涉及文件：`ui/plot/FunctionExpr.kt`（解析/求值）、`ui/plot/FunctionPlotDialog.kt`（弹窗与绘制）、
> `ui/plot/FunctionFinder.kt`（从回答里提取函数）、`ui/markdown/InkMarkdown.kt`（公式块入口）。
> 验证：`bash tools/typecheck.sh`（0 error）+ `bash tools/kt-run.sh …`（纯逻辑探针）。
> 单测：`app/src/test/java/com/ink/chat/ui/plot/FunctionExprTest.kt`（17 个用例，含 60+ 条求值 corpus）。

---

## 1. 为什么重写

v0.9.3 实测（Android 17 / SDK 37）暴露两类问题：

1. **闪退**：`FunctionExpr.latexToExpr` 里的 `Regex("_\\{[^}]*\\}")` 带未转义的 `}`。
   OpenJDK 容忍、Android 的 ICU 正则不容忍，直接抛 `PatternSyntaxException`，
   而它发生在 Compose 组合/绘制期间 → 整个 App 闪退（`/sdcard/Download/ink-crash-*.txt` 有 14 份）。
2. **画错 / 画不出**：`\dfrac`、`\sin^2 x`、`\arcsin`、`x²`、`√x`、U+2212 负号等一律解析失败或解析成别的函数
   （`x²` → `2x`、`x−2` → `2x`、`\log x` → 自然对数）。

现在：**零正则依赖**（唯一一处 `|x|` 配对走 `SafeRegex.of` 且已转义），所有解析路径 `try/catch`，
解析失败只会「没有图像入口」，不会崩。

---

## 2. 处理流程

```
原文 → normalize（全角/Unicode/上标下标）
     → rewritePlainLog（裸写 log_2）
     → splitTrailingDomain（拆 , x∈[0,1] / x>0）
     → stripDefinition（f(x)= / f'(x)= / y=；方程与不等式在此拒绝）
     → toPlain（LaTeX 命令 → 普通表达式）
     → Tokenizer → 递归下降 Parser → AST
     → 恰好 1 个自变量 + 采样自检有限值 → Analysis
```

`Analysis` = 求值函数 + 定义域 + 特征（三角/对数/指数/根式）+ 建议视野。

---

## 3. 支持矩阵

| 类别 | 支持写法 |
|---|---|
| 四则 / 幂 | `+ - * / ^`、`x^{1/2}`、`x^{-1}`、`2^{x+1}`、隐式乘法 `2x` `2(x+1)` `x(x+1)` `x\sin x` |
| 分式 | `\frac \dfrac \tfrac \cfrac`（含嵌套）、`\sqrt{\frac{x}{2}}` |
| 根式 | `\sqrt{x}`、`\sqrt[3]{x}`、`√x`、`∛x` |
| 绝对值 | `|x|`、`\left|x-1\right|`、`||x|-1|`、`\vert`、`\lvert…\rvert` |
| 三角 | `\sin \cos \tan \cot \sec \csc`、`\sin x`、`\sin 2x`、`\sin(2x)`、**后置幂** `\sin^2 x` |
| 反三角 | `\arcsin \arccos \arctan`、`\sin^{-1}x`、`\cos^{-1}x`、`\tan^{-1}x` |
| 指对 | `e^x`、`\exp(x)`、`\ln x`、`\lg x`、`\log x`（= log10，中文教材口径）、`\log_2 x`、`\log_{10} x` |
| 取整 | `\lfloor x\rfloor`、`\lceil x\rceil`、`floor/ceil/round/sign` |
| Unicode | `x²` `x³` `x⁻¹`、`−`(U+2212) `×` `÷` `≤` `π` `∞`、全角 `（）`、`∣` |
| 定义域后缀 | `f(x)=x^2, x\in[0,1]`、`x>0`、`0\le x\le 1`（拆出定义域，用于视野与绘制裁剪） |
| 分段函数（0.9.6） | `\begin{cases} expr & cond \\ … \end{cases}`：2–4 支，条件限 `x<a`、`x\le a`、`x>a`、`x\ge a`、`a\le x\le b`、`\|x\|<a`、`\|x\|\ge a`、`x\ne 0`、`x=0`；按序取首个命中，全不命中为 NaN |
| 到整数距离（0.9.6） | `\operatorname{dist}(A,\mathbb Z)` = `\|A-round(A)\|`，可嵌在 `\sum` 里（Takagi 函数） |

### 明确拒绝（返回 null，界面上不给入口）

* 方程 / 隐式方程：`x^2=4`、`x^2+y^2=1`、`y=x^2=4`（旧版会画成 `x^2*4`，已修）
* 不等式：`y<0`、`x\le 1`（顶层）
* 方程组 / 非简单分段：`\end{array}`、嵌套 `\begin{cases}`、条件含 p/q 等非 x 变量
* 求和/积分/极限：`\sum`、`\int`、`\lim`、`\prod`
* 多元函数：`x+y`、`x|y|`（自变量个数 ≠ 1）
* 纯常数：`1+1`、`y=\pi`、`log_2(8)`（没有自变量 → 不画水平线，保持与旧行为一致）
* 中文/散文混入：`y=x^2 的最小值`（`FunctionFinder` 会在中文处截断，所以回答里的这类式子仍可画）

---

## 4. 入口交互（回答用户「按钮太突兀」）

* **删掉**公式下方常驻的「▣ 看图像」描边按钮；
* 公式块**整块可点**（`heightIn(min = 48dp)` + 8dp 内边距，命中区达 48dp），
  右上角只留一个 12sp 的 `⊞` 灰记号（`Ink.Line`，无边框无底色）；
* 消息操作条仍保留「图像」项（多函数时用编号选择）；
* 一个消息里有多条可绘图函数时，弹窗顶部出现 `1 2 3…` 编号与「叠加」开关，灰度下用不同虚线区分。

## 5. 弹窗内的视野策略

* 打开时按特征给初始横轴：三角 `[-2π, 2π]`、对数 `[0.05, 12]`、指数 `[-4, 4]`、根式 `[-2, 10]`、其他 `[-6, 6]`；
  有定义域时直接用定义域；
* 纵轴始终按当前横轴窗口内的样本自动收口（2%–98% 分位 + 15% 余量），
  `tan x` / `1/x` 的渐近线不会把画面压成直线；
* 按钮：放大 / 缩小 / ← / → / 拟合（回到建议视野并重算纵轴）；
* 采样 720 点；非有限值、`|y|>1e7`、相邻跳变超过纵轴 1.5 倍处断开，分段函数与渐近线不连线；
* 无动画、无手势、无彩色（墨水屏约束）。

---

## 6. 回归基线（0.9.4 实测）

* 74 条真实公式探针：**63 条应画全部可画**，**11 条应拒绝全部拒绝**；
* JUnit `FunctionExprTest`：17 个用例全过，其中求值 corpus 60+ 条按数学定义断言（不只断言「解析成功」）；
* 全工程 `tools/typecheck.sh`：0 error。

### 仍需真机验证

1. 公式块「整块可点」与 `LazyColumn` 纵向滚动、`horizontalScroll` 横向滚动是否抢手势（点按才开图，拖动不误触）；
2. `⊞` 记号在纸白/反色两套主题、四个字号档下的可见度；
3. 叠加模式多条虚线的区分度（尤其 3 条以上）；
4. 弹窗在小屏（< 5 寸 / 320dp 宽）下 6 个按钮一行是否挤（当前 `InkType.Caption` + 10dp 内边距）。
