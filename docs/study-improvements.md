# 学习模式与数据管理 · 0.9.4 完善记录

> 范围：错题本（筛选 / 批量 / 导出 / 复盘留档）、会话列表细节、备份与恢复、题卡解析兜底。
> 约束：不改 Room schema（version 4 冻结）、无动画无彩色、触区 ≥48dp、导出兼容 Android 10 以下。

---

## 1. 错题本（ui/study、data/repo/StudyRepository.kt）

### 1.1 四维筛选（原先只有「学科」一维）

`MistakeBookViewModel.Filter`：`subject` / `status`（全部·待复习·已掌握）/ `reason`（最近一次做错的错因）/ `sinceDays`（近 7 天）。

* 筛选在**内存**里做（`allQuestions + filter + recordsByQuestion` 三条流 combine），切换条件不发查询，也不影响列表滚动；
* 状态 chips 直接带计数（`statusCounts`），和当前其它筛选联动；
* 顶部统计改为「筛选：N 题 / 共 M 题 …」，避免筛选后和总统计打架；
* 错因来自流水表（`study_records`），题目本身没有错因字段 —— 因此不需要加列。

### 1.2 批量管理

管理模式下：全选 / 清空、批量导出、批量「标记已掌握」、批量删除（二次确认）。
删除用 `StudyRepository.deleteMany`，逐条删题目 + 流水；列表变动后自动把已删除项从选择集里剔除。

### 1.3 导出（新增）

`StudyExporter`：

* `buildMarkdown` / `buildJson` 是**纯函数**（可单测）：题目、选项、答案、解析、知识点、难度、错题次数、最近错题时间，附每次做错的流水表（时间 / 我选 / 正确 / 错因）；
* 抬头写入导出时间、当前筛选条件、题数分布 —— **看到的范围 = 导出的范围**；
* `save()` 落盘：Android 10+ 走 MediaStore 写「下载/ink-chat/」，先 `IS_PENDING=1` 再提交；10 以下写应用外部目录 `Android/data/<pkg>/files/exports/`（无存储权限要求）；
* 失败给中文原因（空间不足 / 下载目录不可写 / 写入被拒绝），并自动兜底到应用目录；
* 文件名 `ink-wrongbook-YYYYMMDD-HHmm.md|json`，多次导出不覆盖。

### 1.4 复盘留档（原先只在内存里，退出即丢）

`ReviewArchive`：把复盘正文落到应用私有目录 `filesDir/review/review-<时间戳>.md`，最多 30 份、超出删最旧；不做 Room 表。

* 生成复盘成功后**自动留档**，并提示「已留档到本地」；
* 列表页出现「复盘记录（N）」入口 → 记录列表（标题 / 时间 / 字数）→ 回看、删除；
* 读取失败（文件被外部删掉）给明确提示并刷新列表，不会白屏。

## 2. 会话列表（ui/sessions）

* 搜索结果上方补一行「搜索「X」：N 个对话」，搜索空态与结果数一致；
* 批量删除确认文案补「含置顶会话」「数量较多时可能几秒」；
* 单会话导出 / 批量导出补「正在导出…」提示，避免大库导出时界面像卡住；
* 置顶 / 普通分组用 `remember(list)` 缓存拆分，1000 会话滚动不重复计算。

## 3. 备份与恢复（data/backup/BackupManager.kt）

新增**一键备份到下载目录**（不需要用户选位置）：

* `exportToDownloads(versionName, versionCode, onProgress)`：合并 WAL → 先写 cache 临时包（报进度）→ 落「下载/ink-chat/」；返回 `Saved.Ok(文件名, 字节数, 落点)` 或 `Saved.Failed(原因)`；
* 打包复用 `writeZip`，SAF 导出（`export`）与一键备份同一套内容（manifest / db / settings / fonts）；
* 失败原因区分：空间不足、下载目录不可写、内容为空；MediaStore 写失败自动兜底到应用目录并注明落点。

恢复 `stageRestore` 增强：

* 校验 `manifest.app`（不是 ink-chat 的包 → 明确拒绝）、`format` 版本（更高版本 → 拒绝并说明当前支持版本）、数据库文件存在且非空；
* 解压总量上限 512MB（防压缩炸弹）、路径穿越检查保留；
* 可传 `onProgress` 显示「正在解压 / 正在校验 / 校验通过」；
* 启动收尾 `applyPendingRestore` 增加旧库回滚副本（`.before-restore`），成功后再删除。

> 设置页的按钮需要 C 接线：`BackupManager.exportToDownloads(...)` + `Saved`；见给 lead 的接口说明。

## 4. 学堂兜底（ui/study）

* `StudyCardParser` 全部正则改走 `SafeRegex.of`（真机 ICU 对未转义花括号会抛 `PatternSyntaxException`，那是 0.9.3 闪退根因之一）；
* `segments()` 外层加 try/catch：解析异常一律退化为普通 Markdown，**绝不吞正文、绝不空屏**；
* `StudyRepository.fingerprintOf` 的正则同步改 `SafeRegex`；
* 题卡解析失败已有「原样退回正文」分支（`CardBuilder.rawText()`），保留。

## 5. 自测

* 纯逻辑自测：`tools/kt-run.sh` 编译 `StudyModels.kt + StudyExporter.kt + 自测 main`，
  校验 Markdown 结构与 JSON 可解析（`python3 -m json.tool` 通过，2 题 / 2 条流水字段完整）；
* 全工程类型检查：`tools/typecheck.sh`（排除当时正被他人编辑的 `MainActivity.kt`、`ChatRepository.kt`、`DeepSeekApi.kt`）
  在 `ui/study/**`、`ui/sessions/**`、`data/repo/StudyRepository.kt`、`data/backup/**` 上 **0 error**。

## 6. 需真机验证

1. Android 10+ 导出后，文件管理器「下载/ink-chat/」里能看到 `.md`/`.json`，内容中文不乱码；
2. Android 9 及以下（若还有目标机）导出落到应用目录，提示文案正确；
3. 复盘生成后杀掉进程重开，「复盘记录」里仍能看到该条；
4. 备份 → 卸载重装 → 恢复：重启后数据、设置、字体都在；用非 ink-chat 的 zip 去恢复，应提示「不是静墨的备份」；
5. 1000+ 会话列表滚动与搜索的性能（分组缓存已加，仍需真机手感确认）。
