# ink-chat 资产审计（0.9.7 轮 · 路 A）

> 审计员：asset-audit（只读；未改代码、未 git、未跑 Gradle、未发布）
> 唯一写入：本文件 `docs/asset-audit-097.md`
> 依据：`docs/TEAM-CONTRACT-097.md` §A 资产审计（A 路线写作用域仅此文件）
> **本版取代 01:05 版**：上一版有两处结论需要更正（见 §一.4），其余保留其可复核数据。

---

## 一、审计快照

### 1.1 基本事实

| 项 | 值（2026-12-09 01:10–01:20 CST 实测） |
|---|---|
| 审计时间 | 2026-12-09 00:37 → 01:20 CST（`date -Is` = 2026-12-08T17:16Z 附近） |
| 工作目录 | `/storage/emulated/0/WORK/01-开发项目/静墨/ink-chat` |
| **当前 HEAD 版本** | **versionName `0.9.7` / versionCode `20`**（`app/build.gradle.kts:16-17`） |
| 契约写的基线 | `0.9.6` / `19`（`docs/TEAM-CONTRACT-097.md:11`，**已过期**） |
| 0.9.6 产物 | `/sdcard/Download/DSH-Go/03-ink-chat/ink-chat-v0.9.6-release.apk`，13,671,254 B |
| 0.9.7 产物 | 同目录 `ink-chat-v0.9.7-release.apk`，**13,720,429 B**，sha256 `809164b7…484940b3d`（构建 01:15:39 / 交付 01:16:04；`app/build/outputs/apk/release/app-release.apk` 同哈希） |
| 远程仓库 | `3511440694huang-oss/ink-chat`（public，MIT，默认分支 `main`） |
| 工程是否 git 仓库 | **否**：无 `.git`（只有 `.gitignore`），`ls .git` → No such file or directory |
| GitHub API 用量 | 本轮 4 次匿名调用，开工时 `remaining=13/60`（此前已被其他代理用掉 47） |

### 1.2 本地版本链（实测，全部同一签名证书）

`0.9.2(vc15) → 0.9.3(16) → 0.9.4(17) → 0.9.5(18) → 0.9.6(19) → 0.9.7(20)`

### 1.3 可复核命令（本报告所有数字均出自这些命令）

```bash
# —— GitHub（匿名，省着用：本轮只用 releases / tags / repo / rate_limit 各 1 次）
curl -s -H 'User-Agent: asset-audit-097' \
  'https://api.github.com/repos/3511440694huang-oss/ink-chat/releases?per_page=100' | python3 -m json.tool
curl -s 'https://api.github.com/repos/3511440694huang-oss/ink-chat/tags?per_page=100'
curl -s 'https://api.github.com/repos/3511440694huang-oss/ink-chat'
curl -s 'https://api.github.com/rate_limit'

# —— 本地资产
cat 发布/SHA256SUMS.txt
find /storage/emulated/0/Download -iname '*ink-chat*.apk' -printf '%s\t%p\n'
sha256sum /sdcard/Download/DSH-Go/03-ink-chat/*.apk
ls -A 发布/          # 只有 SHA256SUMS.txt + 宣传页/

# —— APK 元信息（/storage 是 noexec，先复制到 Debian /tmp）
cp <sdk>/build-tools/36.0.0/aapt2 /tmp/audit-bin/aapt2-36 && chmod +x /tmp/audit-bin/aapt2-36
/tmp/audit-bin/aapt2-36 dump badging <apk> | head -1

# —— 签名（本轮 Debian 里有 OpenJDK 21，apksigner 可直接用）
java -jar <sdk>/build-tools/36.0.0/lib/apksigner.jar verify --print-certs --verbose <apk>
openssl pkcs12 -in keystore/debug.keystore -nokeys -passin pass:android | openssl x509 -noout -fingerprint -sha256

# —— 交叉验证远端资产
curl -sSL -o /tmp/v093.apk https://github.com/.../releases/download/v0.9.3/ink-chat-v0.9.3-release.apk
sha256sum /tmp/v093.apk && java -jar apksigner.jar verify --print-certs /tmp/v093.apk

# —— 产物里到底有没有 0.9.7 的功能（dex 字符串）
python3 -c 'import zipfile;z=zipfile.ZipFile("<apk>");b=b"".join(z.read(n) for n in z.namelist() if n.endswith(".dex"));print(b.count(b"providers_json"),b.count(b"ChatRequestBuilder"))'
```

### 1.4 相对 01:05 版的更正（重要）

| # | 上一版结论 | 本轮实测 | 性质 |
|---|---|---|---|
| 1 | 「0.9.4/0.9.5 本机无副本，全盘只剩 0.9.6 一个 APK」 | **错**。0.9.2-diag / 0.9.3 / 0.9.4 / 0.9.5 全在 `10-备份与迁移/待删除-20261205/旧版本APK/03-ink-chat/`，本轮已逐个 sha256 复核 | 上一版搜索路径不全（`find /sdcard` 未跟随符号链接，返回空） |
| 2 | 「本机没有 Java，apksigner 不可用；aapt2 x86-64 无法执行」 | **错**。Debian 运行时 `/usr/bin/java` = OpenJDK 21，`apksigner.jar` 直接可用；`aapt2` 36.0.0 为 **x86-64 PIE**，在本运行时经 x86-64 模拟可执行（输出版本 `aapt 2.20-13193326`） | 上一版误用宿主 Termux（Bionic）shell |
| 3 | 基线 0.9.6/vc19、`app/build/outputs` 不存在 | 现已 **0.9.7/vc20**，`app/build/outputs/apk/release/app-release.apk` 已存在（13,720,429 B，哈希 = 交付副本） | 本轮开发已推进，属状态更新非错误 |

> 工具链细节（供以后复现）：`/storage` 为 **noexec**，必须把 aapt2 复制到 `/tmp` 再执行。`build-tools/36.0.0/aapt2` 是 x86-64 ELF（`ET_DYN`），`build-tools/35.0.0/aapt2` 是 aarch64 但是 **non-PIE/被内核 EACCES 拒绝**（`execve failed: EACCES`）。工程 `build.sh` 用 `/root/aapt2-bin/aapt2` 包装脚本（321 B + `aapt2.real` 6.4 MB，x86-64 + `unixfix.so` preload），与上述机制一致，**构建环境无需改动**。

### 1.5 审计期间的状态变化（并发开发，必读）

本轮开发仍在跑，审计窗口内 0.9.7 产物被**重建过一次**；本报告所有数字对应 **01:16:04 的最终快照**：

| 时间 | 事件 | 0.9.7 sha256 |
|---|---|---|
| 01:03:39 / 01:04:11 | 首次构建 + 交付 | `7d4311d0…b4fb9a7e9`（13,720,425 B） |
| 01:11 / 01:12 | `DeepSeekApi.kt`、`SettingsRepository.kt` 收尾修改 | — |
| 01:15:39 / 01:16:04 | 重构建 + 重交付 | **`809164b7…484940b3d`（13,720,429 B）** |
| 01:16 | `发布/SHA256SUMS.txt` 的 0.9.7 行同步成新值 | ✅ 与产物一致 |

→ **产物必须跟着源码走**：01:03 的包已因 01:11/01:12 的源码改动作废，`SHA256SUMS` 里的旧值也被替换。任何 01:16 之后的再改码/再构建都会让本报告的 sha256、体积、dex 探针数据失效，发布终检必须重跑（§七 #2）。

---

## 二、GitHub releases / tags

### 2.1 仓库状态

| 字段 | 值 | 含义 |
|---|---|---|
| created_at | 2026-09-12T17:34:29Z | 建仓 |
| **pushed_at** | **2026-11-01T14:36:17Z** | 代码最后一次推送 = v0.9.3 发布当天 |
| default_branch / size | `main` / 4,511 KB | — |
| stars / open_issues | 1 / 0 | 无反馈遗留 |

### 2.2 releases（共 4 个，全部 `draft=false`、`prerelease=false`）

| tag | 名称 | 发布日（UTC） | draft | pre | asset | size (B) | digest (sha256) | 下载 |
|---|---|---|---|---|---|---|---|---|
| **v0.9.3** | v0.9.3 · 公式渲染补全 · 学习模式「学堂」 | 2026-11-01T14:35:40Z | false | false | `ink-chat-v0.9.3-release.apk` | 13,572,952 | `6ae24200410f…f5d71512a` | 3 |
| v0.8.1 | v0.8.1 | 2026-09-25T12:32:51Z | false | false | `ink-chat-v0.8.1-release.apk` | 12,638,746 | `979a418ab377…ab2392` | 7 |
| v0.8.0 | ink-chat v0.8.0 — 细节增强集（M5.7） | 2026-09-25T09:30:40Z | false | false | `ink-chat-v0.8.0-release.apk` | 12,638,750 | `9ab7ae197aef…1318d3c3` | 2 |
| v0.7.1 | v0.7.1 — 用量统计（缓存命中率 / 花费估算）与 LaTeX 渲染修复 | 2026-09-12T17:46:04Z | false | false | `ink-chat-v0.7.1-release.apk` | 12,605,988 | `ea18a00e47b9…f060061222` | 3 |

**tags（4 个，与 release 一一对应，无孤儿 tag）**：`v0.9.3 → bd09aa3b38b3`、`v0.8.1 → 4b768f3e307e`、`v0.8.0 → 32c408328817`、`v0.7.1 → 99d0665c588c`。

**线上缺什么**：v0.9.4 / v0.9.5 / v0.9.6 / v0.9.7 **既无 tag、也无 release、源码也没有**（`pushed_at` 停在 11-01）。每个 release 只有 1 个 APK 资产，**没有 SHA256SUMS、没有安装说明**。

> 局限：匿名 API 不返回 draft release；若远端存在草稿本报告看不到（公开页同样不可见），结论以「公开可见 release」为准。

### 2.3 远端 digest 可信度抽验（本轮亲自下载 v0.9.3）

| 项 | GitHub 声明 | 实测 | 判定 |
|---|---|---|---|
| size | 13,572,952 | 13,572,952 | ✅ |
| sha256 | `6ae24200…f5d71512a` | `6ae24200410fe52a3c452af5c4a320d408c9b181d05dce042ddd454f5d71512a` | ✅ |
| 签名证书 SHA-256 | — | `1dde9d98…45bcbd`（与本地 0.9.6/0.9.7 相同） | ✅ 签名链连续 |

→ GitHub `digest` 可作可信基准；下载件未写入工程与 `发布/`（落在 `/tmp/v093.apk`）。

---

## 三、发布资产对照表

### 3.1 `发布/SHA256SUMS.txt` 概况

15 行 = **13 条记录 + 2 条注释**（0.9.3 / 0.9.4-0.9.5 的说明行），1,376 B，无 BOM、LF、末行有换行，13 条全部符合 `^[0-9a-f]{64}  <文件名>$`，**无格式错误**。
⚠️ 文件 mtime 仍是 `2026-12-05 14:02:57 +0800`，但内容在 01:05 与 01:16 两次被改动（0.9.7 行从 `7d4311d0…` 换成 `809164b7…`）——**按时间戳判断新旧会误判**，核对时只认内容。

### 3.2 全量对照（★ = 清单有记录；APK 位置 L1=交付目录 L2=待删除隔离区）

| 版本 | vc | SHA256SUMS | 本地 APK | 实测 sha256（前 12） | 与清单 | GitHub digest | 结论 |
|---|---|---|---|---|---|---|---|
| 0.2.0 | — | ★ | — | — | 无法复核 | ✗ | ⚠️ 只有历史记账 |
| 0.3.1 | — | ★ | — | — | 无法复核 | ✗ | ⚠️ 同上 |
| 0.4.1 | — | ★ | — | — | 无法复核 | ✗ | ⚠️ 同上 |
| 0.5.0 | — | ★ | — | — | 无法复核 | ✗ | ⚠️ 同上 |
| 0.6.0 | — | ★ | — | — | 无法复核 | ✗ | ⚠️ 同上 |
| 0.7.1 | — | ★ | — | — | 间接一致 | ✅ `ea18a00e…` | ✅ 双端一致（无本地副本） |
| 0.8.0 | — | ★ | — | — | 间接一致 | ✅ `9ab7ae19…` | ✅ 双端一致 |
| 0.8.1 | — | ★ | — | — | 间接一致 | ✅ `979a418a…` | ✅ 双端一致 |
| 0.9.2-diag | **15** | ✗ **缺** | L2 13,572,957 B | `046a5b8d0d13` | — | ✗ | ⚠️ 有产物无清单行（诊断包，非 release） |
| 0.9.3 | **16** | ★ | L2 13,572,952 B | `6ae24200410f` | ✅ | ✅ 同值 | ✅ 三方一致 |
| 0.9.4 | **17** | ★ | L2 13,654,870 B | `0a5e23826923` | ✅ | ✗ 无 release | ✅ **本轮首次实证** |
| 0.9.5 | **18** | ★ | L2 13,671,248 B | `b632e8e63ba3` | ✅ | ✗ 无 release | ✅ **本轮首次实证** |
| 0.9.6 | **19** | ★ | L1 13,671,254 B | `08011f98d2be` | ✅ | ✗ 无 release | ✅ |
| **0.9.7** | **20** | ★ | L1 13,720,429 B | `809164b7be7e` | ✅ | ✗ 无 release | ✅（= `app/build/outputs` 产物；01:15 重构建） |

### 3.3 覆盖与缺口量化

| 维度 | 数量 | 明细 |
|---|---|---|
| SHA256SUMS 覆盖版本 | **13** | 0.2.0 / 0.3.1 / 0.4.1 / 0.5.0 / 0.6.0 / 0.7.1 / 0.8.0 / 0.8.1 / 0.9.3 / 0.9.4 / 0.9.5 / 0.9.6 / 0.9.7 |
| 本地 APK 实测复核通过 | **5** | 0.9.3 / 0.9.4 / 0.9.5 / 0.9.6 / 0.9.7（**哈希全部一致**） |
| 仅靠 GitHub digest 间接一致 | **3** | 0.7.1 / 0.8.0 / 0.8.1 |
| 完全无法复核 | **5** | 0.2.0 / 0.3.1 / 0.4.1 / 0.5.0 / 0.6.0（无 APK、无 release） |
| **哈希对不上** | **0** | 能同时拿到「APK + 清单值」的 5 个版本全部一致 |
| 清单缺行 | **1 已知** | `0.9.2-diag`（vc15，本地有产物）；另有 vc13/14（版本名未知，按序推断为 0.9.0/0.9.1）**清单/Release/APK 三无** |
| 本地 APK 总量 | **6 个** | 交付区 2 个（0.9.6、0.9.7）+ 待删除区 4 个（0.9.2-diag、0.9.3、0.9.4、0.9.5） |
| `发布/` 目录 | **无 APK** | 仅 `SHA256SUMS.txt` + `宣传页/{ink-chat-promo.html, 使用说明.md}` ✅ 与任务假设一致 |
| `app/build/outputs` | **有 APK** | `apk/release/app-release.apk` 13,720,429 B，`output-metadata.json` = vc20 / 0.9.7 ✅ |

> ⚠️ 归档风险：0.9.2–0.9.5 四个历史 APK 位于 `10-备份与迁移/待删除-20261205/`，该目录 `清单.md:106-109` 明确标注「旧版本包」。这套目录一旦被清理，**本机唯一的历史副本就没了**（远端也没有 0.9.4–0.9.6）。

---

## 四、APK 元信息

### 4.1 badging（aapt2 2.20-13193326）

| 字段 | 0.9.6 | 0.9.7 | 构建配置（`app/build.gradle.kts`） | 判定 |
|---|---|---|---|---|
| package | `com.ink.chat` | `com.ink.chat` | `applicationId`（:13） | ✅ |
| versionName | `0.9.6` | **`0.9.7`** | `"0.9.7"`（:17） | ✅ |
| versionCode | `19` | **`20`** | `20`（:16） | ✅ |
| minSdkVersion | `23` | `23` | `minSdk = 23`（:14） | ✅ |
| targetSdkVersion | `34` | `34` | `targetSdk = 34`（:15） | ✅ |
| compileSdkVersion | `36`（platformBuild 36） | `36` | `compileSdk = 36`（:10） | ✅ |
| 应用名 / 入口 | `静墨` / `com.ink.chat.MainActivity` | 同左 | — | ✅ |
| native-code | arm64-v8a / armeabi-v7a / x86 / x86_64 | 同左 | — | 四 ABI 打包（体积主因，见 P2） |
| debuggable | 无标记 | 无标记 | release | ✅ 非调试包 |

### 4.2 签名（apksigner 实证，非推测）

| 项 | 结果 |
|---|---|
| 验签 | `Verifies` ✅（0.9.6、0.9.7、0.9.3 三个包均通过） |
| 方案 | v1 (JAR) `true`、**v2 `true`**、v3 `false`、v3.1 `false`、v4 `false`；signers = 1 |
| 证书主体 | `C=US, O=Android, CN=Android Debug`（**debug 证书**） |
| 证书 SHA-256 | `1D:DE:9D:98:0F:62:B7:15:F2:9C:20:B4:21:06:3F:1D:3D:79:60:85:AD:F7:DE:7E:99:07:DD:16:D8:45:BC:BD` |
| 证书 SHA-1 | `D5:9B:B1:08:84:3E:0E:F0:66:15:CA:90:8F:A8:68:37:AE:73:4C:3F` |
| 公钥 | RSA 2048，key SHA-256 `6e7299717a18…c2731389` |
| 有效期 | 2026-07-02 → 2056-06-24 |
| 与工程 keystore | **一致**：`keystore/debug.keystore`（PKCS#12，口令 `android`，别名 `androiddebugkey`，见 `app/build.gradle.kts:26-31`）的证书指纹与 APK 完全相同 |
| 跨版本连续性 | **0.9.2 / 0.9.3 / 0.9.4 / 0.9.5 / 0.9.6 / 0.9.7 六包同一证书**（逐个 `apksigner --print-certs` 实测），可直接覆盖安装、数据保留 |
| 关键风险 | release 与 debug 共用同一把仓库内 debug 证书；私钥与口令随仓库分发；只有 v1+v2、**无 v3** |

### 4.3 产物与源码一致性（dex 抽验）

| 字符串探针 | 0.9.6 APK | 0.9.7 APK |
|---|---|---|
| `providers_json` | 0 | **1** |
| `active_provider_id` | 0 | **1** |
| `normalizeBaseUrl` | 0 | **1** |
| `ChatRequestBuilder` | 0 | **7** |
| `reasoning_effort` | 1 | 3 |

→ 交付的 0.9.7 APK **确实包含**自定义供应商代码（不是改版本号重打旧包）；且 `app/build/outputs/apk/release/app-release.apk` 与之 sha256 完全相同。

---

## 五、文档与代码一致性抽查（只列关键）

| # | 位置 | 文档写的 | 事实 | 判定 |
|---|---|---|---|---|
| 1 | `README.md:75` | 「在 Releases 下载最新 APK」 | Releases 最新 = **v0.9.3 / vc16**；README:7 自称 **0.9.7 / vc20** | ❌ **用户按 README 只能装到落后 4 版的旧包** |
| 2 | `README.md:16, 42-48` | 0.9.7 起支持自定义 OpenAI 兼容供应商、四档思考强度 | 0.9.7 代码/产物均已具备（§4.3）；但线上 v0.9.3 **没有**这些功能 | ❌ 描述与「可下载物」不符 |
| 3 | `docs/软件框架.md:71`、`:1029` | 思考强度「三档（low/high/max），默认 low」 | 代码 `ThinkLevel.kt:7-12` = **四档**（关闭/低/高/最大），README:35 也是四档 | ⚠️ 文档落后一档 |
| 4 | `docs/软件框架.md:1016` | M5 验收「联网请求走 `/responses`」 | `docs/DeepSeekAPI接入.md:23,28` 记载 `/responses` 已于 2026-09-10 下线，改走 `/anthropic/v1/messages` | ❌ **文档与实现相反** |
| 5 | `docs/软件框架.md:1015-1017` | M0–M4 ✅，**M5/M6 未收尾** | 已知至少 11 个版本号（vc10→20）走过 0.7.1→0.9.7 | ❌ 里程碑停在 v0.6.0 口径 |
| 6 | `docs/软件框架.md:1220-1225` 附录 D | 版本变更记录只到 **v2.0（2026-09）** | 0.7.1–0.9.7 零记录 | ❌ 严重滞后 |
| 7 | `docs/软件框架.md:982-985` | 产物名 `DeepSeek墨屏-v1.0.0-release.apk`；三件套；体积 ≤ 12MB | 实际 `ink-chat-v0.9.7-release.apk`；GitHub release 只有 APK；13.72 MB（超 1.72 MB，`isMinifyEnabled=false`） | ❌ 命名/三件套/预算三项不符 |
| 8 | `docs/软件框架.md:199-206` | 发布节奏 v1.0/v1.1/v1.2 | 实际按 0.7.x–0.9.x 滚动发布 | ⚠️ 口径过期 |
| 9 | `docs/软件框架.md:3` | 「版本 v2.0 · 2026-09」 | 文档主体仍是 9 月开工版 | ⚠️ 文档自身版本未升 |
| 10 | `发布/宣传页/使用说明.md:52` | v0.9.7（APK 13.1 MB；vc20） | 与产物一致 | ✅ 已同步（上轮过期项已修） |
| 11 | `/sdcard/.../03-ink-chat/README.md` | 「当前最新版本 0.9.6」「当前唯一留存的交付包」「合计约 14M」 | 同目录已有 0.9.7；0.9.2–0.9.5 在待删除区 | ❌ 交付区索引过期 |
| 12 | `docs/TEAM-CONTRACT-097.md:11` | 基线 v0.9.6 / vc19 | 现已 0.9.7 / vc20 | ⚠️ 历史契约，可留档 |
| 13 | `README.md:5,72` | minSdk 23 / targetSdk 34 / SDK 36 / Gradle 8.11.1 | APK 实测 23/34/36；`toolchain/gradle-8.11.1` 存在 | ✅ 一致 |
| 14 | 契约「164 单测」 | 164 | `grep -c '@Test'` = **184**（新增 20 条） | ✅ 只增不减 |

**其它确认项**：`app/build/outputs` **有** 0.9.7 APK（上一版判「不存在」已过时）；`发布/` **只有** 校验和与宣传页、无 APK；工程**无 `.git`**。

---

## 六、P0 / P1 / P2 结论

### P0（对外产物不可信 / 数据会丢）

1. **线上最新 Release 停在 v0.9.3（2026-11-01，vc16），落后 4 个版本**；源码与 tag 同样停在 0.9.3。README 与交付说明都把「最新」指向它，用户装到的是没有分段函数、没有自定义供应商的旧包。
2. **0.9.2–0.9.5 四个历史 APK 躺在「待删除-20261205/旧版本APK」隔离区**，`清单.md:106-109` 写着「旧版本包」。它们是目前**唯一**的 0.9.4/0.9.5 实体（远端没有），一旦清理即永久丢失。

### P1（发布规范与可追溯性）

3. `SHA256SUMS.txt` 缺 `0.9.2-diag`（vc15）行；vc13/14（版本名未知，按序推断 0.9.0/0.9.1）**清单、Release、APK 三无**，版本链存在 2 个空洞。
4. 0.2.0–0.6.0 共 5 条校验和**已无法复核**（无 APK、无 release），属「有账无物」。
5. GitHub 4 个 release **只上传 APK**，没有 `SHA256SUMS.txt`、没有安装说明——违反 `软件框架.md:983` 的「发布三件套」。
6. **release 用仓库内 debug 证书**（口令 `android` 明文写在 `app/build.gradle.kts:28-30`），且无 v3 签名；升级连续性完全依赖这把随仓库分发的私钥。

### P2（文档与体积）

7. `软件框架.md` 四处口径过期：附录 D 停在 v2.0、里程碑 M5/M6 未收尾、思考「三档」、`/responses` 端点（已下线）；§2.3/§5.4 命名与预算也与现实不符。
8. 交付区 `03-ink-chat/README.md` 仍写「0.9.6 / 唯一留存 / 约 14M」。
9. 体积 13.72 MB **超 §5.4 的 12MB 预算**且 R8 未开（四 ABI 打包是主因）。
10. `SHA256SUMS.txt` mtime 停在 12-05（内容已含 0.9.7），按时间排序会误判新旧。

---

## 七、建议动作（发布前必须补，按顺序）

| # | 动作 | 判据 | 责任 |
|---|---|---|---|
| 1 | **先把 0.9.2–0.9.5 移出待删除区**（或确认归档到 `旧版本APK/` 正式目录），再谈清理 | `清单.md` 更新为「已归档」 | 用户/lead |
| 2 | 对 0.9.7 做发布终检：**代码冻结后重构建**，再跑 `aapt2 dump badging` 四项 + `apksigner verify` + sha256（本报告 §4 已给基准值） | vc20 / 0.9.7 / 23 / 34；`Verifies`；`809164b7…`（01:16 快照，旧 `7d4311d0…` 已作废） | lead |
| 3 | 补 `发布/SHA256SUMS.txt`：加 `0.9.2-diag` 行，注明 vc13/14（0.9.0/0.9.1）无产物 | 14 条记录 + 注释 | lead |
| 4 | 修 `README.md`：安装段落改成「0.9.7 Release 发布后下载」，或在 Release 未发前明确写「当前线上为 0.9.3」 | 不再指向落后版本 | lead |
| 5 | 修 `docs/软件框架.md`：附录 D 补 0.7.1–0.9.7、M5/M6 收尾、思考四档、`/responses`→Anthropic 端点、产物命名与 12MB 预算 | 5 处口径一致 | lead |
| 6 | 修交付区 `03-ink-chat/README.md`（0.9.7、6 个文件、约 27M） | — | lead |
| 7 | **发 GitHub Release v0.9.7**：push 源码 + tag `v0.9.7`，Release 上传 **APK + SHA256SUMS.txt + 使用说明**，正文写 vc / minSdk / sha256 前 12 位 | 资产 ≥ 3 个；`pushed_at` 变当日 | lead（需用户 token 授权） |
| 8 | （建议，非阻断）独立 release keystore + v3 签名；体积超预算则二选一：开 R8 或修订预算 | — | 用户决策 |

**是否建议发 0.9.7 Release：建议发，且只发 0.9.7 一个，不为 0.9.4/0.9.5/0.9.6 补历史 Release。** 理由：0.9.7 是当前 HEAD、产物齐备（vc20、签名连续、dex 含新功能），一次补齐「源码 + tag + APK + 校验和 + 说明」即可覆盖 4 个版本的功能差；历史版本补发等于重编旧代码，风险高收益低——只要在 Release 正文与 `SHA256SUMS.txt` 注释里**如实声明** 0.9.4/0.9.5 无 release、0.9.3 以 GitHub digest 为准即可。

---

## 八、一句话结论

线上只有 **v0.9.3（vc16，2026-11-01）**，本地已是 **0.9.7（vc20）**，相差 4 个版本且远端连源码/tag 都没有；本地 6 个 APK 的版本链 vc15→20 完整、**哈希与 `SHA256SUMS.txt` 零冲突**、六个包**同一签名证书**（debug 证书、仅 v1+v2），0.9.7 产物经 dex 抽验确实包含自定义供应商代码；主要风险不在产物真伪，而在**线上长期停滞 + 历史包被放在待删除区 + release 用随仓库分发的 debug 私钥**。建议立即补齐 0.9.7 的源码/tag/Release 三件套，并先保住待删除区的 0.9.2–0.9.5。

---

> 本审计**未执行**任何发布动作，**未修改**任何代码、文档（除本文件）、`发布/` 或 `待删除区`；网络仅访问 GitHub 公开 API 与 release 下载（落到 `/tmp`），工具仅复制 aapt2 到 `/tmp/audit-bin`。
