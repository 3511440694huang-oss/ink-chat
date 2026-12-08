# ink-chat 0.9.4 改造 · 团队契约（唯一口径，冲突以本文件为准）

> 目标版本 **0.9.4（versionCode 17）**。四条需求：①函数图像正确率与入口体验；②「一直显示思考」卡死；
> ③高版本 Android 闪退；④未完善功能补齐。
> 本文件 = 分工边界 + 硬约束 + 验证口径。任何人不得修改本文件（由 lead 维护）。

---

## 一、环境与验证（重要）

* 机器：arm64 Android + Debian(glibc) 运行时。**JVM/Gradle 只能在 `linux_bash` / `linux_session` 里跑**，
  Termux 的 `bash` 工具里没有 java。
* **禁止任何子代理直接跑 Gradle**（同一工程并发构建会抢锁，且全量构建 10–20 分钟）。
  构建只由 lead 执行。
* 子代理的验证手段（任选，均很快）：

```bash
# 1) 全工程 Kotlin 类型检查（约 1–2 分钟，必须 0 error）
bash tools/typecheck.sh

# 2) 纯逻辑自测（编译若干 .kt 并跑 main，不碰 AGP/aapt2）
bash tools/kt-run.sh /tmp/mychk com.ink.chat.plot.PlotCheckKt \
    app/src/main/java/com/ink/chat/ui/plot/FunctionExpr.kt /tmp/PlotCheck.kt
```

* 环境变量（lead 构建时使用，子代理无需设置）：
  `JAVA_HOME=/usr/lib/jvm/java-21-openjdk-arm64`、`GRADLE_USER_HOME=/storage/emulated/0/WORK/02-工具链/android-user-home`、
  `TMPDIR=/tmp`、`LD_PRELOAD=/root/unixfix.so`；
  aapt2 覆盖已写入 `$GRADLE_USER_HOME/gradle.properties`（`/root/aapt2-bin/aapt2` 包装脚本）。

---

## 二、硬约束（违反即回退）

1. **正则红线**：Android 的 java.util.regex 走 ICU，新版对未转义的 `}` 直接抛 `PatternSyntaxException`
   ——这就是 v0.9.3 的闪退根因（`FunctionExpr` 的 `Regex("_\\{[^}]*\\}")`）。
   * 所有正则**必须**经 `com.ink.chat.util.SafeRegex.of(...)` 构造；
   * 模式里出现花括号一律转义（`\{`、`\}`），字符类内也转义；
   * 新增/修改正则后，必须在本文件末尾「正则登记」里补一行。
2. **不做动画、不加彩色**：延续「纸面语言」——无 Animated、无涟漪、无彩色（含错误态），直角无阴影，
   分割线 1dp；触区 ≥ 48dp（`Ink.Touch`）；正文/标题字号不动（`InkType`）。
3. **不改依赖与构建配置**：`build.gradle.kts`、`settings.gradle.kts`、`gradle.properties`、
   `local.properties`、`keystore/`、`AndroidManifest.xml` 的 `uses-permission` 均不可动。
   确需改 manifest 组件属性，先找 lead。
4. **Room schema 冻结**：`InkDatabase.version` 保持 4，不得加表/加列（要加必须先写 Migration 并由 lead 批）。
5. **不留占位**：不写 `TODO()`、不写「暂不支持」的空实现；每条改动都要能说明「改了什么、怎么验证」。
6. **只改自己名下的文件**（见第三节）；需要别人文件配合时，发消息给 lead 或该 owner，不自己动。
7. 注释与文案用中文，风格对齐现有文件；对外文案沿用 `docs/软件框架.md` §3.5 口径（短句、句号结尾）。
8. 不改 README、docs/软件框架.md、docs/构建心得.md（lead 统一收尾）。

---

## 三、写作用域（disjoint，禁止越界）

| 代号 | 主题 | 可写文件 |
|---|---|---|
| **A** | 函数图像（解析 + 弹窗 + 入口） | `ui/plot/**`、`ui/markdown/InkMarkdown.kt`（仅公式块入口部分）、`app/src/test/java/com/ink/chat/ui/plot/**`、`docs/plot-engine.md` |
| **B** | 生成链路与网络健壮性 | `network/**`、`data/repo/ChatRepository.kt`、`data/repo/UploadManager.kt`、`ui/chat/**`、`ui/components/InkMessageBlock.kt`、`domain/model/ChatModels.kt` |
| **C** | 兼容性/闪退防御/设置与诊断 | `util/**`（含 `SafeRegex.kt` 以外的自有工具）、`App.kt`、`MainActivity.kt`、`data/datastore/**`、`data/room/**`、`data/fonts/**`、`data/transfer/**`、`ui/settings/**`、`ui/balance/**`、`docs/compat-audit.md` |
| **D** | 学习模式与数据管理完善 | `ui/study/**`、`ui/sessions/**`、`data/repo/StudyRepository.kt`、`data/backup/**`、`domain/model/StudyModels.kt`、`docs/study-improvements.md` |
| lead | 集成/构建/版本/文档 | `build.gradle.kts`(仅版本号)、`README.md`、`docs/软件框架.md`、`tools/**`、`util/SafeRegex.kt` |

> 冲突高发点提醒：`InkMessageBlock.kt` 只归 B；`InkMarkdown.kt` 只归 A；`SettingsScreen.kt` 只归 C；
> `ChatRepository.kt` 只归 B。**不要顺手改别人的文件**，需要联动发消息。

---

## 四、跨模块约定

### 4.1 函数图像入口（A 定义，B 调用）

* 删除公式块下方常驻的「▣ 看图像」按钮；改为**公式块整体可点**（触区含 8dp 内边距，≥48dp），
  右上角仅留一个 12sp 灰色空心小标记作提示（无边框、无底色）。
* 消息级入口继续走 `InkMessageBlock.ActionBar` 的「图像」项：A 提供
  `com.ink.chat.ui.plot.FunctionFinder.find(text): List<FunctionFinder.Found>`（签名不变）与
  `FunctionPlotDialog(label, tex, onDismiss)`（可**新增**可选参数，但旧调用必须还能编过）。
* 一个消息里有多条可绘图函数时，弹窗内用编号切换（无动画），支持叠加显示。

### 4.2 生成状态机（B 定义，UI 消费）

* 连接分相：`连接中` → `等待首字` → `接收中`；任何阶段都要能被「停止」取消。
* 硬超时：首包 45s、心跳静默 45s、整轮 10min；超时落 `failed` 并给「重试」。
* 孤儿修复：`status=sending` 但进程内无活动任务的消息（切后台被杀、线程卡死）在页面恢复时必须
  自动收敛为 `failed`（文案：`上次生成中断，可重试。`），**不允许永远转圈**。
* 文案口径：`正在思考…已等待 12秒` → 分相显示 `正在连接…` / `等待回答…` / `接收中…`，仍按 5 秒离散跳变。

### 4.3 正则

* 一切正则经 `SafeRegex.of()`；`util/SafeRegex.kt` 由 lead 维护，只增不改签名。
* 测试里新增 `RegexLintTest`（C 负责）：扫描 `app/src/main/java` 下所有 `Regex("...")` 字面量，
  发现未转义 `{`/`}` 即失败。

---

## 五、交付要求（每个任务完成时在 team_task 里写清）

1. 改了哪些文件、为什么；
2. 验证方式（typecheck 通过 + 自测输出/用例清单）；
3. 已知风险 / 未覆盖场景（尤其「需要在真机验证」的部分要单列）；
4. 新引入的正则（登记到附录）。

---

## 附录 · 正则登记（新增/修改必填）

| 文件 | 模式 | 用途 | 是否已转义花括号 |
|---|---|---|---|
| ui/plot/FunctionExpr.kt | 已无正则（改逐字符扫描）；仅 `\|([^|]{1,200})\|` | `\|x\|` → `abs(x)` 配对 | 是（经 SafeRegex.of） |
| ui/plot/FunctionFinder.kt | 已无正则（改逐字符扫描） | 从回答中提取 `f(x)=` / `y=` | — |
| util/JsonCleaner.kt | `,\s*([}\]])` | 去尾逗号 | 待 C 修 |
