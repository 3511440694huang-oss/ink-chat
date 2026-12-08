# 0.9.5 团队契约（函数图像入口 + 级数可画）

## 背景（用户原话）
> 「没有函数查看的按钮，我也没有办法查看，调用团队加快开发速度」

用户导出的会话里那条回答给的是 **Weierstrass 函数**：
`f(x)=\sum_{n=0}^{\infty}(1/2)^n\cos(13^n\pi x)`。
0.9.4 的 `FunctionExpr.analyze()` 对含 `\sum` 的式子直接返回 null → `MathBlockView` 既不显示
入口、也不可点。同时 0.9.4 把常驻按钮删成了 12sp 的 `⊞`（`Ink.Line` 最浅灰），可画图时也几乎看不见。

结论：**入口要「显式但克制」，不能靠一个几乎看不见的符号；级数要能画（有限项近似）。**

## 硬约束（违反即打回）
1. 纸面语言：无动画、无涟漪、无彩色（五级灰 `Ink.Ink/InkMid/Line/Mist/Paper`）、直角、1dp 线；
   可点元素触区 ≥ 48dp（`Ink.Touch`），视觉可以小。
2. 任何正则必须经 `com.ink.chat.util.SafeRegex.of()` 构造；字面量 `{` `}` `(` `)` 必须转义。
   （Android 是 ICU regex，未转义 `}` 会抛 PatternSyntaxException → 闪退。）
3. 不新增 Gradle 依赖，不改 `build.gradle.kts` / `libs.versions.toml`。
4. 只用项目现有 Compose BOM 2024.02.00 / Kotlin 2.0.21 可用的 API。
5. 子代理**不许跑 Gradle**；只用 `bash tools/typecheck.sh`（只读）与 `bash tools/kt-run.sh` 自测。
6. `tools/` 下脚本只读，任何人不得修改。
7. 不碰 `docs/` 以外的别人文件；写完自己那份文件即可。

## 写作用域（互斥）
| 域 | Agent | 文件 |
|---|---|---|
| A 入口 UI | plot-entry | `app/src/main/java/com/ink/chat/ui/markdown/InkMarkdown.kt` |
| B 解析引擎 | plot-engine | `app/src/main/java/com/ink/chat/ui/plot/FunctionExpr.kt`、`FunctionPlotDialog.kt`、`app/src/test/java/com/ink/chat/ui/plot/FunctionExprTest.kt` |
| C 回归 | plot-verify | `app/src/test/java/com/ink/chat/ui/plot/PlotRegressionTest.kt`（新建，只此一个文件） |
| D 审计 | plot-audit | `docs/plot-audit-095.md`（新建，只此一个文件） |

## 交付格式（每个 agent 必须给）
- 改了哪些文件（路径 + 行区间）
- 怎么验证的（命令 + 结果）
- 需要 lead 在真机验的点
- 剩余风险 / 没做的事
