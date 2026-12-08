# 0.9.5 全链路公式入口与手势可达性审计（D 路 / 只读）

> 审计员：plot-audit（D 路）｜任务卡：task-8｜契约：`docs/TEAM-CONTRACT-095.md`
> 产出范围：仅本文件。**未改任何源码、未改 `tools/`、未跑 Gradle。**

---

## 0. 快照、方法、必读前提

### 0.1 审计快照（重要）

工作区**没有 git**，且我审计期间 A（plot-entry）与 B（plot-engine）正在实时改文件，行号会漂移。本文件的基准：

| 项 | 值 |
|---|---|
| 快照时刻 | 2026-12-05 12:57（Asia/Shanghai） |
| `InkMarkdown.kt` | 我读到的 0.9.4 基线 = **533 行**；审计结束时已被 A 改到 **545 行**（`MathBlockView` 仍在 412 行起，新增入口行在 463–478） |
| `FunctionExpr.kt` | 0.9.4 基线 = **1034 行**（我在 12:49–12:52 用它跑通了全部探针）；12:57 已被 B 改到 **1074+ 行且当前不可编译**（`Sum`/`emitSum` 半成品） |
| 其他文件 | `FunctionFinder.kt` / `FunctionPlotDialog.kt` / `InkMessageBlock.kt` 未被改（mtime 11-01 / 12-01） |

**因此：本文所有"0.9.4 基线"结论，行号以 A/B 动手前的状态为准；判断 0.9.5 现状时以函数名 + 代码片段为准。**
B 的快照不可编译属编辑中间态，**不是缺陷**，不计入 P 级。

### 0.2 方法

1. `read` / `grep` 逐文件读源码（未凭记忆）。
2. 用契约允许的 `bash tools/kt-run.sh`（纯 Kotlin 编译运行，**不碰 AGP**）把 `MdParser` / `FunctionFinder` / `FunctionExpr` 真跑起来，用 20+ 组输入实测。
   - 探针文件全部放 `/tmp/audit/*.kt`（Debian 侧），**没有往仓库里加任何测试文件**。
   - 复现命令（任何人可重跑）：
     ```bash
     bash tools/kt-run.sh /tmp/o com.ink.chat.audit.MdCheckKt \
       app/src/main/java/com/ink/chat/ui/markdown/{MdModel,TexSymbols,TexBare,MdParser}.kt /tmp/audit/MdCheck.kt
     bash tools/kt-run.sh /tmp/o2 com.ink.chat.audit.PlotCheckKt \
       app/src/main/java/com/ink/chat/util/SafeRegex.kt \
       app/src/main/java/com/ink/chat/ui/plot/{FunctionExpr,FunctionFinder}.kt /tmp/audit/PlotCheck.kt
     ```
3. 灰度对比度用 WCAG 相对亮度公式算；字体字形覆盖用 `fc-query --format=%{charset}` 查内置 ttf。
4. Compose 手势结论的版本依据：`app/build.gradle.kts:69` → `compose-bom:2024.02.00`，在 Gradle 缓存中实测解析为 `androidx.compose.foundation:foundation-android:1.6.1`（`/storage/emulated/0/WORK/02-工具链/android-user-home/caches/modules-2/files-2.1/androidx.compose.foundation/foundation-android/1.6.1`）。

### 0.3 文件别名（下文证据里用）

| 别名 | 路径（`app/src/main/java/com/ink/chat/…` 前缀省略到 `ui/` 或 `util/`） |
|---|---|
| **MK** | `ui/markdown/InkMarkdown.kt` |
| **P** | `ui/markdown/MdParser.kt` |
| **TR** | `ui/markdown/TexRender.kt` |
| **F** | `ui/plot/FunctionFinder.kt` |
| **E** | `ui/plot/FunctionExpr.kt` |
| **D** | `ui/plot/FunctionPlotDialog.kt` |
| **M** | `ui/components/InkMessageBlock.kt` |
| **B** | `ui/components/InkBasics.kt` |
| **T** | `ui/theme/Ink.kt` |
| **TH** | `ui/theme/InkTheme.kt` |
| **CH** | `ui/chat/ChatHomeScreen.kt` |
| **S** | `ui/study/MistakeBookScreen.kt` |
| **CV** | `ui/study/StudyCardView.kt` |
| **EX** | `ui/study/StudyExporter.kt` |
| **SS** | `ui/sessions/SessionsScreen.kt` |
| **J** | `ui/components/InkJumpDialog.kt` |

---

## 1. Q1：块级公式到底在哪几处渲染？哪几处没有入口？

### 1.0 结论先行

- **块级公式全仓只有一条渲染链路**：`MdParser.parse()` → `MdBlock.MathBlock` → `MK:132` → `MathBlockView`（`MK:412`）。`TexRender`/`drawTexBox` 也只有 `MK:416`、`MK:459` 两个调用点（全仓 grep 确认）。
- 所以**凡是走 `MarkdownBody()` 的地方，自动继承入口**（题卡、错题本、复盘都走它）→ 这三处**不是缺口**。
- 真正的缺口在**"块级公式没有变成 `MdBlock.MathBlock`"**，以及**"拿到了 MathBlock 但分析/测量失败"**这两类。共 8 类，见 1.3。

### 1.1 继承入口的 4 条链（✅ 有入口）

| # | 场景 | 链路 | 证据 |
|---|---|---|---|
| 1 | 聊天正文 | `InkMarkdown` → `MarkdownBody` → `MathBlockView` | `M:254/268/276` → `MK:121-137` → `MK:132` |
| 2 | 学堂题卡（题干/解析/原文） | `StudyCardView` → `MarkdownBody` | `CV:130`（stem）、`CV:217`（解析）、`CV:123`（原文） |
| 3 | 错题本详情（题干/解析/原文） | `MistakeBookScreen` → `MarkdownBody` | `S:608`、`S:674`、`S:603` |
| 4 | 复盘正文 + 复盘留档回看 | `ReviewView` → `InkMarkdown` | `S:817`（`InkMarkdown(text = review.text …)`） |

> 结论：**"学堂题卡 / 错题本 / 复盘"没有独立缺口**，它们复用 `MathBlockView`，入口行为与聊天正文完全一致（含本章列出的所有失效条件）。

### 1.2 另有 1 条独立的"消息级"入口（半隐藏）

`InkMessageBlock` 的操作条里有一个文字按钮「图像」，只对 assistant 消息出现：

- 门禁 1：**必须先让 `selected == true`**，否则整个 `ActionBar` 不组合 → `M:100`（`if (selected) { … }`）；
- 门禁 2：`hasPlot = FunctionFinder.find(message.content).isNotEmpty()` → `M:110-111`；
- 门禁 3：`M:119-133` 若找到多条，先弹 `InkSelectDialog("画哪个函数？")`；一条则直接开图。

**这就是 0.9.4 用户"没有函数查看的按钮"的第二重原因**：入口藏在"点一下消息 → 出现操作条 → 点图像"里，而正文里那个唯一提示是 12sp 浅灰 `⊞`（见 Q5）。

### 1.3 有公式但**没有入口**的 8 类（这是 Q1 的答案）

| # | 情形 | 为什么没入口 | 证据 | 判断 |
|---|---|---|---|---|
| G1 | **`analyze()` 返回 null 的块**：级数/求和、积分、极限、分段 `\begin{cases}`、隐式方程 `x^2+y^2=1`、多元、不等式 | `plottable = analysis != null`，否则 `inkClickable(enabled=false)` 且不显示提示 | `MK:432-433`、`MK:447`、`MK:464`；`E:78`（vars≠1）、`E:336-338`（方程拒绝）；`FunctionExprTest.kt:182` 断言 `\sum` 必须为 null | **P0**（用户原例正是这个） |
| G2 | **`TexRender.measure()` 返回 null 的块** | 在 418 行**直接 return**，连 `⊞` 都不会渲染（"有公式但连提示都没有"，且退化成 Unicode 近似） | `MK:415-428`（`if (box == null) { Text(TexUnicode) ; return }`）；`TR:986-1000` | P1 |
| G3 | **` ```math ` / ` ```latex ` 围栏** | 代码围栏分支在公式分支**之前**，产出的是 `CodeBlock`，根本不是 `MathBlock` | `P:20-31`（先判 ```` ``` ````）→ 实测 `CodeBlock lang='math'`；`P:46` 的 `$$` 分支永远轮不到 | **P1** |
| G4 | **行内写法** `$…$` / `$$…$$`（段中）/ `\(…\)` / `\[…\]`（段中） | 走 `MdInline.Math` → `TexUnicode.toUnicode` 近似，**只有 Unicode 文本，没有盒子、没有入口** | `P:226-251`、`P:177-195`；`MK:518-523`、`MK:390`、`MK:421` | P2（设计即如此，但用户会以为"公式在呢为什么点不了"） |
| G5 | **引用块 / 列表项 / 标题 / 表格单元格**里的公式 | 这些 block 都只做 `parseInline`（→ G4），表格还额外走 `cellToDisplayText` | `P:106-114`（引用）、`P:129-140`（列表）、`P:98-103`（标题）、`P:117-126`（表格）；`MK:384-392` | P2 |
| G6 | **题卡/错题本的选项**（`A. $x^2$`） | 选项是 `InlineRichText` → `parseInline` → 行内公式 | `CV:297`、`S:636`、`MK:141-152` | P2 |
| G7 | **超长回答**：`> 40000` 字符整篇降级纯文本；`> 20000` 字符消息级 finder 直接放弃 | 降级分支只 `Text(text)`，**完全不解析 Markdown** | `MK:61`（`MAX_MD_CHARS = 40000`）、`MK:77-86`；`F:21`（`text.length > 20000 → emptyList()`） | **P1** |
| G8 | **`$$` 块 tex 带围栏残留** | 残留使 `analyze()` 必为 null → 归入 G1；同时渲染层把 `$$` 当普通字符画出来 | 见 Q2 的 C / M 两条；`TR:112`（未知单字符 `else -> Tok.Ch`） | **P1** |

### 1.4 导出 / 搜索 / 分享 / 编辑预览：逐条说明

| 场景 | 存不存在 | 有没有入口 | 证据 / 说明 |
|---|---|---|---|
| 错题本导出（md / json） | 存在 | **天然没有**（产物是文件） | `EX:50-102`（`buildMarkdown`）、`EX:252`（`oneLine` 把 `\n` 压成空格 → 多行 `$$` 块/`aligned` 在外部渲染器里会走形）；`EX:104+`（`buildJson` 保留原样） |
| 会话导出 / 备份 | 存在 | **天然没有** | `Transfer.kt:55`（gson）、`Transfer.kt:105-109`（`静墨-…json`）；内容原样带 `\n` 转义，公式不丢 |
| 搜索结果 | 存在，但**只显示纯文本摘要** | 没有，也不该有 | `SS:364`（`text = row.preview`，普通 `Text`）；`ChatModels.kt:61` 注释"搜索模式 = 首个命中片段" |
| 分享 / 分享卡片 | **0.9.5 不存在该功能** | — | 全仓 grep `ACTION_SEND` / `createChooser` **零命中**；唯一的 `Intent` 用法是 `SettingsScreen.kt:123` 跳系统设置 |
| 编辑预览（输入框 Markdown 预览） | **不存在** | — | 全仓 grep "预览" 只命中 `InkPromptDialogs.kt:173`（模板单行预览）、列表摘要；输入区只有 `MathKeyboard` 插 LaTeX，无预览 |
| 跳转弹窗（消息摘要列表） | 存在 | 没有 | `J:84-88`（`summary()` 压成单行 24 字，普通 `Text`）→ 公式在那里显示成裸 `$$\frac…` |

---

## 2. Q2：`MdParser` 产出 `MathBlock` 的所有分支 + 围栏残留

### 2.1 全分支清单（`P:11-158` 的 `when` 顺序即优先级）

| # | 触发条件 | 代码位置 | 产出 | 实测 tex 干净？ |
|---|---|---|---|---|
| B0 | 行首 ```` ``` ```` 或 `~~~`（**在公式之前判定**） | `P:20-31` | `CodeBlock(lang, code)` | 不是 MathBlock（含 ```` ```math ````） |
| B1 | 独占行 `$$` … 直到下一个**trim 后严格等于** `$$` 的行 | `P:34-44` | `MathBlock(tex=内部内容)` | ✅ 干净（探针 A、N：关闭行带尾空格也 OK） |
| B2 | 单行 `$$…$$`（`startsWith && endsWith && length>4`） | `P:46-49` | `MathBlock(removeSurrounding("$$"))` | ✅ 干净（探针 B） / ❌ 见 R2 |
| B3 | 独占行 `\[` … 直到某行 `contains("\]")` | `P:52-75` | `MathBlock` | ✅ 干净；**且关闭行尾随内容会回填**（`P:66-71`） |
| B4 | 单行 `\[…\]` | `P:53-57` | `MathBlock` | ✅ 干净（探针 G） |
| B5 | 裸 `\begin{…` … 到含 `\end{` 的行 | `P:79-89` | `MathBlock`（含 `\begin`/`\end`） | ✅ 干净，但 analyze 必拒（探针 H/O） |

`isBlockStart()`（`P:407-416`）与上表逐条对齐，段落收集不会把公式起始行吞进段落。

### 2.2 **残留 A（R1）**：`$$` 关闭行带尾随内容 → tex 混进 `$$`

- **证据（代码）**：`P:37` `while (i < lines.size && lines[i].trim() != "$$")` —— 严格相等判定，且关闭后**没有**"尾随内容回填"（对比 `P:66-71` 的 `\[` 分支已经做了这件事，M5.8 修过）。
- **证据（实测）**：
  ```
  输入: $$\nf(x)=x^2\n$$ 所以最小值是 0，继续。
  输出: MathBlock len=24 dirty=true tex=<<<f(x)=x^2\n$$ 所以最小值是 0，继续。>>>
  分析: FunctionExpr.analyze(...) = null
  ```
- **影响**：公式块上屏后**多画出一行 `$$ 所以最小值是 0，继续。`**（`TR:112` 把 `$` 当普通字符），并且入口消失（analyze=null）。既脏又点不了。
- **建议（给 P 的 owner，A/B 都可改，但 `MdParser` 不在任何人的写作用域里 → 需 lead 指派）**：把 `P:66-71` 的回填逻辑镜像到 `P:34-44`：关闭判定改为 `contains("$$")`，取 `substringBefore("$$")` 追加、`substringAfter("$$")` 回填到 `lines[i]` 且**不** `i++`。
- **风险等级：P1**

### 2.3 **残留 B（R2）**：一行里出现两组 `$$…$$`

- **证据**：`P:46-49` 用 `removeSurrounding("$$")` 只剥最外一层。
- **实测**：`$$a=x$$ 和 $$b=x^2$$` → `MathBlock len=15 dirty=true tex=<<<a=x$$ 和 $$b=x^2>>>`，`analyze = null`。
- **影响**：同 R1（屏上出现 `$$`，无入口）。这类写法在模型"公式与解释混排"时偶发。
- **建议**：`startsWith("$$") && endsWith("$$")` 且内部仍 `contains("$$")` 时，不要整体当 MathBlock，回退成段落（让 `parseInline` 的 `$$` 行内分支去处理，`P:226-234`）。
- **风险等级：P1**（同类问题合并修 R1 时一起处理更省事）

### 2.4 **残留 C（R3）**：未闭合 `$$`（流式期间）会把后文吞进 tex

- **证据**：`P:37-43` 找不到关闭行就一直 `i++` 到 EOF，然后无条件 `MathBlock`。
- **实测**：`说明如下：\n$$\nf(x)=x^2`（无关闭）→ `MathBlock tex=f(x)=x^2`（干净，可接受）。
  但若后文有解释：`$$\nf(x)=x^2\n所以最小值是 0` → tex 变成 `f(x)=x^2\n所以最小值是 0`（含中文，`analyze` 必 null，且 `TR` 会把中文画进公式盒）。
- **影响**：流式过程中那一帧渲染明显异常 + 突然"没入口"；正文行消失（被吞进公式块）。
- **建议**：`$$` 分支设一个上限（例如 200 行 / 4000 字符）后放弃当 MathBlock，退回段落。
- **风险等级：P2**（流式瞬态，稳定后一般自愈；但若模型漏写关闭则永久生效）

### 2.5 **明确的"不是分支"**：` ```math ` / ` ```latex ` / ` ```tex `

- 契约背景里把 ` ```math ` 列为可能产出 MathBlock 的分支——**实测结论是：不会**。
- 证据：`P:20-31` 的围栏分支在 `P:34` 的 `$$` 分支之前无条件命中；`blocks += MdBlock.CodeBlock(lang, …)`。
- 实测输出：`CodeBlock lang='math'` / `CodeBlock lang='latex'`。
- 影响链：代码块渲染器（`MK:267-304`）只有「复制」按钮，**没有任何绘图入口** → 属于 G3。
- 顺带一提：`FunctionFinder` **不认围栏**（它扫原始文本），所以 ` ```math ` 里的函数仍能被消息级「图像」按钮抓到（实测 `find("```math\nf(x)=x^2\n```") = 1 条`）——这是 G3 唯一的补救路径，但要求用户先点消息选中。
- **风险等级：P1**（DeepSeek 用围栏输出公式并不罕见）

---

## 3. Q3：`FunctionFinder` 收集 series 会不会把不可画的式子塞进去？

### 3.1 收集算法（`F:20-66`）

逐字符扫描 `text`，只认两种形态：`<单字母>(')* (x) = …`（`F:36-41`）和 `y = …`（`F:42-48`）；
从 `=` 后调用 `readMathRun()`（`F:76-104`）取"数学字符连续段"：遇换行/中文/`。`/`&` 等**不在白名单的字符**就截断；
然后 `trimEdges()`（`F:110-115`）去首尾游离标点，**`FunctionExpr.analyze(trimmed) != null` 才收**（`F:59`）；
去重（按去空格的表达式，`F:60-61`），上限 `MAX_ITEMS = 8`（`F:17`）、单条 `MAX_EXPR = 160`（`F:18`）。

### 3.2 结论：**不会把不可画的塞进 series** ✅

- 双保险：`F:59` 先过 `analyze()`；`D:94-98` 打开弹窗时**再** `analyze()` 一次（`plotted`），拿不到的曲线会被丢掉。
- `analyze()` 内部还有 `probeFinite()` 采样自检（`E:80`、`E:1004-1014`），`\ln(-1)` 这类"采样全非有限"的式子也会被拒。
- 实测：`f(x)=\begin{cases}…`、`x^2+y^2=1`、`y=\sqrt{-x^2-1}`、威尔斯拉斯级数 → `find` 均为 0 条。

### 3.3 但 series 机制**整体是死代码**（真问题）

- `FunctionPlotDialog` 的 `series` / `initialIndex` 参数（`D:65-67`）在 `D:69-71`、`D:91-93`、`D:128-175`（编号切换 + 「叠加」）、`D:208-214`（"共 N 条可绘图函数"）里被使用；
- **全仓 grep `series = ` 零命中**，唯二调用点都没传：
  - `MK:483` `FunctionPlotDialog(label = label, tex = b.tex, onDismiss = …)`
  - `M:137` `FunctionPlotDialog(label = f.label, tex = f.tex, onDismiss = …)`
- 后果：`all.size` 恒为 1 → **「叠加」按钮、编号切换、"共 N 条"提示永远不会出现**；多函数只能靠 `M:119-133` 的 `InkSelectDialog` 一个个点。
- **建议**：要么把 `FunctionFinder.find(message.content)` 传进 `series`（`M:137` 顺手就能做，`Found` 已通过 analyze 过滤，无空白风险），要么删掉这段 UI 免得误导后续维护。
- **风险等级：P2**（不影响功能，但"多函数对比"这个产品意图没落地）

### 3.4 真正的"空白图"残余风险（analyze 过了，但画不出东西）

两条叠加导致：

1. `probeFinite()` 只要**任意一个**探针有限就放行（`E:1004-1014`），不要求"可见区间内有足够采样"；
2. 弹窗的 `fitYRange()` 在有限样本 `< 4` 时**返回 null**（`D:278-306`），`PlotCanvas` 于是兜底 `[-1.0, 1.0]`（`D:342`），曲线采样只有 1–2 个点 → `path.moveTo` 之后没有 `lineTo`，**画面上什么都没有**。

- **实测**：`y=\sqrt{1-100000000x^2}` → `analyze = OK`，`suggestRange = [-2.0, 10.0]`；但在 `[-2,10]` 上以 480 点采样时只有 `x≈0` 附近 1–2 个有限点 → `fitYRange = null` → 空白画布。
- 现实世界对应：尖峰函数（`e^{-10000x^2}` 类）、`suggestRange` 与定义域错位的根式/对数量。
- **建议**：`fitYRange` 返回 null 时，别用 `[-1,1]`，改用"围绕有限样本的 y 值做自适应窗口"；或在 `analyze` 里把 `probeFinite` 加强为"在 `suggestRange` 内至少 N 个有限样本"。
- **风险等级：P2**

### 3.5 `FunctionFinder` 的 6 个漏检（实测，直接影响"点不出图"）

| # | 输入 | 结果 | 根因 |
|---|---|---|---|
| L1 | `所以 \(f(x)=x^2\) 是函数` | **0 条** | `readMathRun` 把 `\)` 当成反斜杠命令吞进 run（`F:84-94`），`trimEdges` 只去 `,;:.`（`F:110-115`）→ `analyze("x^2\)")` = null |
| L2 | `所以 \[f(x)=x^2\] 是函数` | **0 条** | 同 L1（吞 `\]`） |
| L3 | `f(x)=x^2\\`（LaTeX 换行结尾） | **0 条** | 同上，run 带上 `\\` |
| L4 | `设y=x^2`（中文紧邻、无空格） | **0 条** | `F:27` 的 `isInsideWord()`（`F:69-73`）把前面的**汉字**当"词内字符"（`Char.isLetter()` 对 CJK 为 true） |
| L5 | `y_1=x^2` | **0 条** | 只认 `y=` / `(x)=`（`F:36-48`） |
| L6 | 表达式 >160 字（长级数展开、长多项式） | **0 条** | `F:55` 直接丢弃 |

- 对照：`$…$` 包裹**正常**（`$` 不在操作符白名单里 → 截断），所以 `所以 $f(x)=x^2$ 是函数` = 1 条。
- **影响**：DeepSeek 的数学回答里 `\(…\)` / `\[…\]` 非常常见，一旦整条消息都用这种定界符，**消息级「图像」按钮彻底不出现**；块级入口能否救场取决于模型有没有写成 `$$` 独占块。
- **建议**：`readMathRun` 遇到 `\)`/`\]`/`\\` 时截断（而不是当命令吞掉）；`isInsideWord` 只对 ASCII 字母数字生效（`p.code < 128 && p.isLetterOrDigit()`）。
- **风险等级：P0（L1/L2）/ P1（L3）/ P1（L4）/ P2（L5/L6）**

---

## 4. Q4：`inkClickable` × `LazyColumn` × `horizontalScroll` 三层嵌套会不会互相吃手势？

### 4.1 实际嵌套（0.9.4 基线 / 0.9.5 现状）

```
LazyColumn(flingBehavior = noFling)                      CH:230-232
└─ InkMessageBlock: Column.inkClickable(选中消息)          M:85
   └─ MarkdownBody → MathBlockView
      └─ Box(fillMaxWidth, heightIn(48dp), inkClickable)   MK:443-447  ← 0.9.4/MK:436-441
         └─ Box(horizontalScroll)                          MK:450       ← 0.9.4/MK:446
            └─ Canvas(size = 公式盒)
      └─ (0.9.5 新增) Box(fillMaxWidth, height(48dp), inkClickable)   MK:465-469
```

错题本详情里同理多一层 `verticalScroll`（`S:583`），复盘正文是 `verticalScroll`（`S:805-817`）。

### 4.2 Compose 手势优先级判断依据（不是猜）

以 `foundation-android:1.6.1`（`app/build.gradle.kts:69` → BOM 2024.02.00 实测解析）为准：

1. **三趟分发**：`PointerEventPass.Initial`（父→子）、`Main`（子→父）、`Final`（父→子）。
2. `Modifier.clickable` 与所有 `scrollable`（`LazyColumn`、`horizontalScroll`、`verticalScroll` 的底层）都在 **Main 趟**处理 → **内层节点先看到事件**，外层后看到。
3. `clickable`：`PressGestureScope` 等到抬起才判定；期间**任何一个 change 被别处消费**，这次点击就取消。
4. `scrollable`：只有在**自己朝向**上的位移超过 `ViewConfiguration.touchSlop`（≈8dp）时才 claim 并消费后续 change。
5. `B:48-56` 的 `inkClickable` 就是 `clickable(interactionSource, indication = null, enabled, onClick)` —— 没有自定义 pointerInput，行为完全按上面第 2–4 条走。

### 4.3 结论与四种失效模式

**结论：纯"点一下"不会被滚动容器吃掉**（内层先拿到、没超 slop、up 未被消费 → 点击成立）。0.9.4 的"点不出图"**主要不是手势问题**，是 Q1/Q2/Q5 的入口缺失和不可见。但下面四种情况确实存在：

| # | 失效模式 | 机制 | 证据 | 等级 |
|---|---|---|---|---|
| H1 | **抖动导致点了没反应** | 墨水屏手指微动 > `touchSlop`(8dp) → `clickable` 取消；同时 `LazyColumn` 会把这 8dp 当真滚动 | `B:48-56`（是标准 clickable）；`CH:230-232` | P2 |
| H2 | **想滚动反而弹图** | `CH:231` 用了 `flingBehavior = rememberNoFlingBehavior()`（`B:309-313`，`performFling → 0f`）→ 没有惯性、必须持续拖；用户对"滚一点"做的小幅（<8dp）推动，抬起时被判为 click | `B:309-313`、`CH:230-232` | P2 |
| H3 | **斜拖被内层横向滚动抢走** | `horizontalScroll` 在 Main 趟**先于** `LazyColumn` 看到事件；斜向拖动时它先越过自己的 slop 就 claim → 页面不滚（用户以为卡住），且这次手势不会变成点击 | `MK:450`、`MK:443-447` | P2 |
| H4 | **整块全宽可点，吃掉"点消息选中"** | 公式区是 `fillMaxWidth()` + 48dp 高 + `inkClickable` → 该行任何位置（含右侧大片空白）的点击都被子级消费，**永远选不中消息 → 操作条和「图像」按钮出不来** | `MK:443-447`（`fillMaxWidth` + `inkClickable`）vs `M:85`（父级选中 clickable）、`M:100`（选中才出操作条） | **P1** |

补充（不影响手势，但同源）：

- **H5**：`selectionMode` 打开时父级 `inkClickable(enabled = !selectionMode)` 被禁用（`M:85`），但公式块的内层 `inkClickable` **没有跟着禁用**（`MK:447`）→ 文本选择模式下点公式仍会弹窗，和"长按拖选"打架。**P2**，建议 `enabled = plottable && !selectionMode`。
- **H6**：`FunctionPlotDialog` 是 `Dialog`，但组合在 LazyColumn 的 item 内部（`MK:481-484`、`M:136-138`），item 被回收/刷新时弹窗跟着消失（如流式新消息把该条挤出屏幕）。**P2**，建议把弹窗状态提到 screen 层。

### 4.4 建议（给 A，不代为修改）

1. **不要整块全宽可点**。保留"公式区可点"作为 bonus，但把**唯一的显式入口**做成右侧 48dp 的固定小按钮（0.9.5 已往这个方向走，但现在是"整行 48dp 全宽可点 + 文字靠右"，H4 依旧存在）。
2. 0.9.5 把入口行挪到 `horizontalScroll` **外面**（`MK:463` 注释 + `MK:465`）是对的方向 → 同时缓解 H3。
3. 48dp 触区内加**按下态**（1dp 反色描边或反色填充，`InkTheme` 无涟漪约束下允许静态反馈），用来对抗 H1：让用户确认"我点到了"。
4. 若保留 H4 的整块可点，至少把高度 `heightIn(min = 48dp)` 收窄成 `heightIn(min = 48dp)` 但 `widthIn(max = 公式宽 + 48dp)`，避免吃掉右侧空白。
5. `selectionMode` 时禁用公式块点击（H5）。

---

## 5. Q5：12sp `⊞` + `Ink.Line` 在墨水屏上等于不可见

### 5.1 数值（WCAG，纸白 / 反色双主题）

| 令牌 | 十六进制 | 纸白底 #FFFFFF | 反色底 #000000 | 16 级灰量化 |
|---|---|---|---|---|
| `Ink.Ink` | `#000000` / `#FFFFFF` | **21.00 : 1** | 21.00 : 1 | 0 / 15 |
| `Ink.InkDeep` | `#2B2B2B` / `#D4D4D4` | 14.16 : 1 | 14.17 : 1 | 3 / 12 |
| `Ink.InkMid` | `#6E6E6E` / `#919191` | **5.10 : 1** | 6.66 : 1 | 6 / 9 |
| `Ink.Line` | `#B8B8B8` / `#474747` | **1.98 : 1** | 2.26 : 1 | 11 / 4 |
| `Ink.Mist` | `#F2F2F2` / `#0D0D0D` | 1.12 : 1 | 1.08 : 1 | 14 / 1 |

（色值出处：`T:32-49`；对比度按 WCAG 2.1 相对亮度公式计算。）

### 5.2 结论：**等于不可见**，且是三重叠加

1. **对比度不够**：小字需 ≥4.5:1（大字号 ≥18pt 才放宽到 3:1）。`Ink.Line` = **1.98:1**，差 2.3 倍 → 连"大字号"的 3:1 都够不上。
2. **语义用错**：`Ink.Line` 在令牌表里的定义就是"1dp 分割线、次级边框"（`T:25`），**它从来不是文字色**。整个 app 里没有第二处把 `Ink.Line` 当文字色用 → 这行代码是孤例（`MK:465` 0.9.4 版）。
3. **字号被二次缩小**：`InkTheme` 默认 `fontScale = 0.9f`（`TH:33`），并用 `Density(density, fontScale * 0.9)` 全局缩放 sp（`TH:41-43`）→ **12sp 实际只有 10.8sp**；用户选 0.85 档时只剩 **10.2sp**。10sp 的 `⊞`（内部是 1px 级细线）在 16 级灰的墨水屏上经过抗锯齿后，笔画灰度会被抬到 ≈`#D8D8D8`（≈1.3:1），**物理上就是没有**。
4. 附：`⊞` 是 U+229E。内置 `noto_sans_math.ttf` **有**该字形（`fc-query` 实测 YES），内置 `noto_sans.ttf` **没有**（实测 NO）；而 `MK:461-466` 的 `Text` **没有指定 `fontFamily`** → 走用户导入字体/系统回退。回退失败时会出现"豆腐块"，那比浅灰更显眼。行内公式是显式指定 `MathFontFamily` 的（`MK:520`），这里应当一致。

### 5.3 推荐数值（可直接拍板）

| 方案 | 字号 | 颜色 | 实测对比度 | 说明 |
|---|---|---|---|---|
| **推荐** | **15.sp**（`InkType.Alt`） | `Ink.InkMid`（`#6E6E6E` / `#919191`） | **5.10 / 6.66 : 1** | 满足 WCAG AA 小字；不新增第 6 级灰，不违反五级灰硬约束 |
| 底线 | **13.sp**（`InkType.Caption`） | `Ink.InkMid` | 5.10 : 1 | 0.9 缩放后 11.7sp，墨水屏仍可读 |
| 想更"克制" | 15.sp | `Ink.InkMid` + **不加边框** | 5.10 : 1 | 靠字号和白空间取得层级，不要靠降灰度 |
| ❌ 禁止 | 12.sp 及以下 | `Ink.Line` | 1.98 : 1 | 本次事故原样 |
| ❌ 禁止 | 任意 | 新增第 6 级灰（如 `#8A8A8A`=3.48:1） | — | 违反五级灰硬约束，且仍不过 AA |

其他必须项：

- 若保留 `⊞` 字形：显式 `fontFamily = MathFontFamily`（`MK:520` 已有先例）；`⊞` 与文字之间用**全角空格**或 4dp `Spacer`，别用半角空格。
- 触区 48dp 已满足（`MK:468` `height(Ink.Touch)`、`T:83` `Touch = 48.dp`），视觉可以小、触区不能小 —— 这条符合契约。
- **0.9.5 现状核对**：A 已改成 `"⊞ 看图像"` + `11.sp` + `Ink.InkMid`（`MK:472-476`）→ 对比度达标（5.10:1），但 **11sp 在 0.9 缩放下只有 9.9sp，仍低于全 app 最小令牌 13sp**。建议 lead 要求 A 提到 **13sp（最低）/ 15sp（推荐）**。

---

## 6. Q6：「用户点不出图」的可复现路径（10 条，按可能性排序）

> 每条都给了可复现的输入形态。前 5 条是我在探针里**实跑复现**过的。

| # | 路径 | 复现输入 | 实测 / 证据 | 可能性 |
|---|---|---|---|---|
| **R1** | **级数/求和/积分/极限/分段/隐式/多元 → `analyze()` 返回 null → 无入口**（用户原例） | `$$f(x)=\sum_{n=0}^{\infty}(1/2)^n\cos(13^n\pi x)$$` | `find = 0`；`E:392+` `REJECT_COMMANDS`；`FunctionExprTest.kt:182` 断言必须 null；入口判定 `MK:432-433` | ★★★★★（用户就是这么撞上的） |
| **R2** | **`\(…\)` / `\[…\]` / `\\` 包裹 → finder 吞掉闭合符 → 消息级「图像」也不出现** | `所以 \(f(x)=x^2\) 是函数`、`f(x)=x^2\\` | 实测 `find = 0`（对照 `$…$` = 1 条）；`F:84-94` + `F:110-115` | ★★★★★（DeepSeek 数学回答常用这套定界符） |
| **R3** | **公式只出现在行内**（`$…$` 在段中/列表/引用/表格/题卡选项）→ 只有 Unicode 近似、无盒子、无入口 | `- $f(x)=x^2$ 在列表里`、表格单元格 `$y=x^2$` | `P:129-140`、`P:106-114`、`MK:384-392`；`MK:518-523` | ★★★★☆ |
| **R4** | **公式写在 ` ```math ` / ` ```latex ` 围栏里** → 变成代码块，块级入口不存在 | ```` ```math\nf(x)=x^2\n``` ```` | 实测 `CodeBlock lang='math'`；`P:20-31` 优先于 `P:46` | ★★★☆☆ |
| **R5** | **`$$` 关闭行带尾随内容** → tex 带 `$$` 残留 → 既无入口又渲染出 `$$ …` | `$$\nf(x)=x^2\n$$ 所以最小值是 0` | 实测 `dirty=true`、`analyze=null`；`P:37` | ★★★☆☆ |
| **R6** | **长回答**：>20000 字符消息级 finder 放弃；>40000 字符整篇降级纯文本（公式连排版都没了） | 一条 3 万字的推导 | `F:21`、`MK:61`（40000）、`MK:77-86` | ★★★☆☆（长推导/长代码混合时） |
| **R7** | **有入口但看不见** → 用户主观上"没有按钮"（0.9.4 原话） | 正常可画公式 `$$y=x^2$$` | 12sp→10.8sp + `Ink.Line` 1.98:1（Q5 全部证据） | ★★★★☆（这是 0.9.4 用户反馈的直接解释） |
| **R8** | **消息级入口需要"先选中消息"**，而选中态本身没有可见提示 | 点正文空白处 | `M:100`（`if (selected)`）、`M:110-111`、`CH:244-248`；且公式块整块可点会吃掉这个点击（H4） | ★★★☆☆ |
| **R9** | **手势抖动/无惯性滚动导致点击被判为拖动、或反向误触** | 墨水屏上轻点公式、或用小幅度推屏 | H1/H2/H3（Q4.3）；`B:309-313`、`MK:443-447`、`MK:450` | ★★☆☆☆ |
| **R10** | **流式中点「图像」时函数列表变空** → 弹出 0 选项的「画哪个函数？」选择框 | 生成中先点消息选中再点「图像」 | `M:119-133`：`found` 在点击时**重算**，若此刻 `size==1` 之外还有 `size==0` 的分支被 else 吃进 → 空 `InkSelectDialog` | ★☆☆☆☆ |

> R10 细节：`M:120` 只在 `found.size == 1` 时直开，其余（含 0 条）都走 `M:124` 的 `InkSelectDialog(options = found.map { it.label })` = 空列表。虽然 `hasPlot` 之前为 true 才显示按钮，但流式内容在两次组合间会变，**存在"按钮还在、内容已变"的窗口**。

---

## 7. 给 lead 的必修清单

### P0（阻断用户目标，0.9.5 必须闭环）

| # | 问题 | 位置 | 谁负责 / 状态 | 验收标准（真机） |
|---|---|---|---|---|
| **P0-1** | 级数/求和一律不可画 → 用户原例（威尔斯拉斯函数）点不出图 | `E:392+` `REJECT_COMMANDS`、`E:78`；入口 `MK:432` | **B 正在做**（已见 `Sum`/`emitSum`/`approxNote`），lead 验 | `analyze` 对 `f(x)=\sum_{n=0}^{\infty}(1/2)^n\cos(13^n\pi x)` 返回非空；弹窗出曲线；有限项说明可见 |
| **P0-2** | 入口视觉不可见：`Ink.Line`(1.98:1) + 12sp（实际 10.8sp） | 0.9.4 `MK:460-466`；`T:73-75`；`TH:33` | **A 已改为 11sp + InkMid**，需 lead 拍板字号 | 15sp（推荐）/ ≥13sp（底线）+ `Ink.InkMid`；`⊞` 指定 `MathFontFamily`；真机 5 秒内能找到入口 |
| **P0-3** | `\(…\)` / `\[…\]` / `\\` 结尾 → `FunctionFinder` 吞闭合符 → 消息级「图像」完全失效 | `F:84-94`、`F:110-115` | **无人认领**（`FunctionFinder.kt` 不在 A/B 写作用域，task-8 禁改源码）→ 需 lead 指派或开新卡 | `find("所以 \(f(x)=x^2\) 是函数").size == 1`；`find("\[f(x)=x^2\]")` 同理 |

### P1（明显缺陷，建议 0.9.5 内修）

| # | 问题 | 位置 | 备注 |
|---|---|---|---|
| P1-1 | `$$` 关闭行带尾随内容 → tex 残留 `$$`，既脏又无入口 | `P:37`（缺回填） | 把 `P:66-71` 的 `\[` 回填逻辑镜像过来；`MdParser.kt` 不在任何写作用域 → 需指派 |
| P1-2 | 一行两组 `$$…$$` → `removeSurrounding` 只剥外层 | `P:46-49` | 内部仍含 `$$` 时退回段落 |
| P1-3 | ` ```math ` / ` ```latex ` 围栏无块级入口 | `P:20-31` | 可选：lang ∈ {math,latex,tex} 时产出 `MathBlock` |
| P1-4 | 长回答双入口全灭：>20000 finder 放弃、>40000 整篇降级纯文本 | `F:21`、`MK:61` | 至少把 `MAX_MD_CHARS` 与 finder 上限解耦 |
| P1-5 | 中文紧邻 `设y=x^2` 漏检（`Char.isLetter()` 对 CJK 为 true） | `F:27`、`F:69-73` | 改成 `p.code < 128 && p.isLetterOrDigit()` |
| P1-6 | 消息级「图像」藏在"先选中消息"之后，无任何可见提示 | `M:100`、`CH:244-248` | 至少给 assistant 消息一个常驻极轻的文字入口 |
| P1-7 | 公式区整块 48dp 全宽可点，吃掉"点消息选中" | `MK:443-447` | 收窄可点宽度，或把显式按钮独占触区 |
| P1-8 | `TexRender` 失败时在 `MK:418` 直接 return → 连提示都没有（G2） | `MK:415-428`、`TR:986-1000` | 降级时也保留入口（或至少给"不可排版"提示） |

### P2（记录在案，不阻塞）

`series` 死代码（`D:65-67` vs `MK:483`/`M:137`）｜空白画布兜底 `[-1,1]`（`D:342`、`D:278-306`）｜选项/表格/引用/列表里的公式无入口（G4–G6）｜搜索结果与跳转弹窗显示裸 LaTeX（`SS:364`、`J:84-88`）｜错题本导出 `oneLine` 压平多行公式（`EX:252`）｜`selectionMode` 下公式块仍可点（H5）｜`Dialog` 放在 LazyColumn item 内（H6）。

---

## 8. 剩余风险 / 我没做的事

- **没跑 Gradle**（契约禁止）；`tools/typecheck.sh` 也没跑——因为审计期间 B 的文件处于不可编译中间态，跑了只会得到噪声。`kt-run.sh` 的单文件探针不受影响。
- **真机渲染没验**：`TexRender` 对含 `$` 的脏 tex 究竟画成"字面 `$$`"还是走 Unicode 回退，需要 A/B 在真机看一眼（`TR:112` 的 `else -> Tok.Ch(c)` 说明是字面渲染，但我没有实机确认）。
- **手势结论是机制推导 + 版本核对**，没有真机 `adb shell input` 压测；`H2/H3` 两个"误触/抢手势"属于概率行为，建议真机用手指验证一次再定稿。
- 行号会随 A/B 继续改动漂移，**请以函数名 + 代码片段为锚**（本文已同时给出 0.9.4 基线行号与 0.9.5 现状行号）。
- 我只写了本文件；`/tmp/audit/*.kt` 探针在 Debian 私有目录，不在仓库内。
