# 0.9.6 团队契约（分段函数 + dist 级数）

## 背景（用户原话）
> 「那这个呢？」（附 2026-12-05 13:31 导出的会话）

那条回答列了 12 个公式块：康托函数、Thomae、高木（Takagi）、Dirichlet、Conway 基 13、x²sin(1/x²)、x²sin(1/x)、平滑隆起 e^{-1/(1-x²)}、ζ 函数、Peano 曲线……
lead 实测：**12 个全部 analyze=null，界面上一个「看图像」都没有。**

数学上可分三类：
- **可以画**（一元实函数，只是写成分段/带 dist）：`g(x)=x²sin(1/x²)`、`h(x)=x²sin(1/x)`、`φ(x)=e^{-1/(1-x²)}`（|x|<1 外为 0）、
  `T(x)=Σ 2^-n·dist(2^n x, Z)`（Takagi）。
- **本来就不是 y=f(x)**：ζ(s)（复变量/乘积）、Peano 曲线（[0,1]→[0,1]²）、C'(x)=0（导数恒等式）、∫f=0（积分等式）。
- **不可计算**：Thomae（1/q 依赖既约分数）、Dirichlet（Q 上 1、其余 0）、Cantor（递归自引用）。

## 本轮目标
1. `\begin{cases}` 分段函数可画（2–4 分支，条件只允许简单的 x 比较）。
2. `\operatorname{dist}(A, \mathbb Z)` 可画（= |A - round(A)|），从而让 Takagi 级数可画。
3. 仍然拒绝上面「不可计算/非函数」的两类，宁可不出图也不画错。

## 硬约束
1. 纸面语言不变（无动画/彩色/圆角；触区 ≥48dp）。
2. 正则一律 `SafeRegex.of()`，字面量花括号转义（Android ICU）。
3. 不新增依赖，不改 build.gradle。
4. 子代理不跑 Gradle；只用 `bash tools/typecheck.sh` + `bash tools/kt-run.sh`（在 linux_bash 里跑）。
5. `tools/` 只读。

## 写作用域
| 域 | Agent | 文件 |
|---|---|---|
| F 引擎 | plot-piece | `ui/plot/FunctionExpr.kt`、`test/.../FunctionExprTest.kt` |
| G 回归 | plot-verify2 | `test/.../PlotRegression2Test.kt`（新建，只此一个） |

## 验收
- 上面 4 条目标表达式 analyze 非空且数值正确（容差 1e-6）。
- 8 条非目标表达式保持 null，不许误判。
- typecheck 0 error；137+ 既有单测不回退。
