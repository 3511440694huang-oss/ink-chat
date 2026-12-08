# 0.9.7 思考等级核验报告（think-verify）

> 只读核验：**未修改任何代码**，唯一写入文件是本报告。
> 未启动 App、未发送消息、未触碰登录 / 支付；未跑 Gradle 与单测（契约要求子代理不用 Gradle，本轮连 `tools/typecheck.sh` 也未跑，见附录 A）。

## 0. 核对时点与证据基准

- 核对窗口：**2026-12-09 00:37–00:54 CST**；最终证据快照 **00:53:18 CST**（下文所有行号以它为准）。
- 期间 provider-core 正在连续改写 `DeepSeekApi` / `ChatRequestBuilder` / `ChatRepository` / `SettingsStore` / `SettingsRepository` / `AppModule`，provider-ui 同时在改 `SettingsScreen` / `SettingsViewModel`。审计开始时（00:37）读到的是 **0.9.6 基线**（`doChat` 内联装配、无条件写 `thinking`、`ChatRepository` 直传 `apiKey`）；00:44–00:53 被整体替换为 0.9.7 形态。
- **审计窗口内 provider-core 顺手修掉了本报告初稿发现的 4 个问题**（详见附录 C），下面各节描述的是**修复后**的最终状态，并在附录 C 保留"曾经不成立"的时间线，避免 lead 误判为"从未有问题"。
- 快照哈希（sha256 前 12 位，均为 `app/src/main/java/com/ink/chat/` 下文件）：

| 文件 | sha256(12) | 行数 |
|---|---|---|
| `domain/model/ThinkLevel.kt` | `28cfc0022e49` | 11 |
| `data/datastore/SettingsStore.kt` | `ae239456a54d` | 187 |
| `data/repo/SettingsRepository.kt` | `f805fb03d96b` | 321 |
| `data/repo/ChatRepository.kt` | `9d82a6191dd6` | 745 |
| `network/DeepSeekApi.kt` | `1056e7da6181` | 703 |
| `network/ChatRequestBuilder.kt` | `691b13bdb5d7` | 57 |
| `ui/settings/SettingsViewModel.kt` | `a6ee54402e84` | 524 |
| `ui/settings/SettingsScreen.kt` | `606b605350e4` | 662 |
| `ui/chat/ChatHomeScreen.kt` | `c9c6c51018a6` | 615 |
| `ui/chat/ChatViewModel.kt` | `28ba51e8d1d8` | 443 |
| `ui/components/InkDialog.kt` | `8848369d0936` | 253 |
| `data/backup/BackupManager.kt` | `cd99b95de3a5` | 429 |
| `di/AppModule.kt` | `305826be1973` | 68 |
| `app/src/test/.../ChatRequestBuilderTest.kt` | `5ad9369c9408` | 176 |

## 1. 链路总表（逐跳核对）

| # | 层 | 文件:行 | 行为 | 证据 / 判定 |
|---|---|---|---|---|
| 0 | 枚举 | `domain/model/ThinkLevel.kt:7-12` | `OFF("关闭", null)` / `LOW("低","low")` / `HIGH("高","high")` / `MAX("最大","max")` | 四档与 effort 字面量一一对应 ✓ |
| 1 | 设置页行 | `SettingsScreen.kt:175-179` | `val tl = vm.thinkLevelOf(settings)`；`SettingRow("思考强度", thinkRowValue(tl, isOfficial, activeProvider?.supportsReasoning ?: true))` | 值由仓库反解，非本地状态 ✓ |
| 2 | 设置页对话框 | `SettingsScreen.kt:334-348`（`:341` 选中项、`:343` 写入） | `options = ThinkLevel.values().map{...}`（**4 项**，LOW 追加「（默认）」）；`selectedIndex = vm.thinkLevelOf(settings).ordinal`；`onSelect -> vm.setThinkLevel(ThinkLevel.values()[index])` | 四档齐全；`values()` 与 `ordinal` 同源，不会错位 ✓ |
| 3 | 选中回显 | `ui/components/InkDialog.kt:85-99` | `selected = index == selectedIndex`；选中行 `background(Ink.Ink)` + `color(Ink.Paper)` + SemiBold | 反色回显 ✓（14+14dp padding + 19sp ≈ 53dp ≥ 48dp ✓） |
| 4 | 对话页入口（第二条路） | `ChatHomeScreen.kt:348-350` / `457-468` | chip `"思考 · " + vm.thinkLevelOf(settings).label`，`selected = settings.thinkingEnabled`；面板同样 `ThinkLevel.values()` + `ordinal` + `vm.setThinkLevel` | 与设置页共用同一映射，无第二套语义 ✓ |
| 5 | ViewModel | `SettingsViewModel.kt:99` / `113-115`；`ChatViewModel.kt:392` / `375-377` | `thinkLevelOf(s) = repo.thinkLevelOf(s)`；`setThinkLevel(l) -> viewModelScope.launch { repo.setThinkLevel(l) }` | 纯转发，无二次加工 ✓ |
| 6 | Repository 映射 | `SettingsRepository.kt:50-55` | `ThinkLevel.OFF -> store.setThinking(false, "low")`（`:52`）；其它 `-> store.setThinking(true, level.effort ?: "low")`（`:53`） | 关闭档写 `thinking=false`；低/高/最大分别写 `low/high/max` ✓ |
| 7 | 反解（回显） | `SettingsRepository.kt:57-62` | `!thinkingEnabled -> OFF`；`effort=="high" -> HIGH`；`"max" -> MAX`；`else -> LOW` | 与写入互为逆映射 ✓（未知值归 LOW，见 §7-⑦） |
| 8 | DataStore 键 | `SettingsStore.kt:51-52` | `EFFORT = stringPreferencesKey("effort")`、`THINKING = booleanPreferencesKey("thinking_enabled")` | 键名与 `软件框架.md:708-709` 一致 ✓ |
| 9 | 默认值 | `SettingsStore.kt:21-22` 与 `:80-81` | `effort = "low"`、`thinkingEnabled = true`（构造默认 + 读取兜底两处都写） | 与文档「默认 low / 总开关默认开」一致 ✓ |
| 10 | 写入 | `SettingsStore.kt:112-115` | `setThinking(enabled, effort)` 同一次 `edit` 写两个键 | 原子写，不会出现「开关改了、强度没改」中间态 ✓ |
| 11 | 单例共享 | `di/AppModule.kt:46` / `:60-61` | `single { SettingsStore(androidContext()) }` 被两 Repository 共用；`ChatRepository(get()×7)` 与 `SettingsRepository(get()×4)` 同源 | DataStore 唯一实例 → UI 写入后下一次 `settings.current()` 必见 ✓ |
| 12 | 生成链路取设置 | `ChatRepository.kt:147-149`（send）、`:195-196`（regenerate） | `val s = settings.current()` + `val provider = providerRepo.activeProvider()` + Key 取自供应商 | 设置在一次发送开始时快照（见 §7-⑧） |
| 13 | 传参 | `ChatRepository.kt:540-558` | `thinkingEnabled = s.thinkingEnabled`（`:545`）、`effort = s.effort`（`:546`）、`baseUrl`（`:547`）、`officialThinking = provider.isBuiltin`（`:548`）、`supportsReasoning = provider.supportsReasoning`（`:549`） | 四档 + 供应商能力位全部进入请求 ✓ |
| 14 | 请求体装配（纯函数） | `network/ChatRequestBuilder.kt:22-49` | 官方（`:38-45`）：**始终**写 `thinking.type = enabled/disabled`，仅开档写 `reasoning_effort`；自定义（`:46-48`）：仅 `supportsReasoning && thinkingEnabled` 写 effort，从不写 `thinking`；`addEffort`（`:51-56`）做 `low/high/max` 白名单，脏值回落 `low` | 与契约表 `docs/TEAM-CONTRACT-097.md:161-165` 逐行一致 ✓ |
| 15 | 网络层（chat） | `DeepSeekApi.kt:111-124`（签名）、`:374-407`（`doChat`） | `ChatRequestBuilder.build(...)`（`:390`）；URL `"${baseUrl.trimEnd('/')}/chat/completions"`（`:399`/`:402`）；无 temperature 系；流式才加 `stream_options` | 非流式走**同一** body（`stream` 只影响 `stream_options` 与 client 超时）✓ |
| 16 | 网络层（联网） | `DeepSeekApi.kt:168-172`（签名）、`:229-246`（body） | `effort?.trim()...` → `add("output_config", {"effort": e})`（`:235-237`）；无 `thinking` 字段 | 联网分支**不再丢强度**（修复见附录 C）✓ |
| 17 | 单测锁口径 | `ChatRequestBuilderTest.kt`（11 个用例；全仓 `@Test` 164→**184**） | 逐字断言：官方开/关、自定义三组合、`关闭档不传 effort`（`:126`）、`effort 非法值回落 low`（`:134`）、`stream_options`、无 temperature | 契约 5 场景 + 2 条回归防线全部有断言（我只读，未执行） |

### 四档最终请求体

| UI 档位 | 官方供应商（文本对话） | 自定义 `supportsReasoning=true` | 自定义 `supportsReasoning=false` |
|---|---|---|---|
| 关闭 | `thinking:{"type":"disabled"}`，**无** `reasoning_effort` | **两者都不传** | 两者都不传 |
| 低 | `{"type":"enabled"}` + `"low"` | 仅 `"low"` | 不传 |
| 高 | `{"type":"enabled"}` + `"high"` | 仅 `"high"` | 不传 |
| 最大 | `{"type":"enabled"}` + `"max"` | 仅 `"max"` | 不传 |

> 「传参是否只在 `thinkingEnabled=true` 时」：`reasoning_effort` 是（`ChatRequestBuilder.kt:45`、`:46-48`）；`thinking` 不是——官方**恒定**传（关档传 `disabled`），否则「关闭」无法表达。

## 2. 恢复设置 / 备份恢复是否覆盖

| 路径 | 文件:行 | 行为 | 判定 |
|---|---|---|---|
| 备份导出 | `BackupManager.kt:285-286` | 写 `effort`、`thinkingEnabled` | ✓ 两键都进备份 |
| 备份恢复 | `BackupManager.kt:90-93` | `effort = o.str("effort","low")`、`thinkingEnabled = o.bool("thinkingEnabled", true)` | ✓ 缺字段回落 `low/true` |
| 落盘 | `SettingsStore.kt:146-176`（写键在 `:162-163`） | 同时写 `Keys.EFFORT` / `Keys.THINKING` | ✓ |
| 恢复后供应商 | `SettingsStore.kt:174-175` | `p[Keys.ACTIVE_PROVIDER_ID] = ModelProvider.BUILTIN_ID` | ✓ 契约 `:94`「恢复后回官方」已落实（修复见附录 C） |

## 3. 生成链路：哪些分支走、哪些绕过

| 分支 | 文件:行 | 是否携带思考档 | 说明 |
|---|---|---|---|
| 主对话 `send` | `ChatRepository.kt:147-149, 540-558` | ✅ 四档 + 供应商能力位 | 流式 / 非流式同一 body |
| 重新生成 `regenerate` | `ChatRepository.kt:189-196` → `:486-558` | ✅ | 与 `send` 共用 `performGenerationInner` |
| 带图（vision） | `ChatRepository.kt:513, 520, 540-558` | ✅（风险见 §7-④） | 模型切 `visionModel` / `VISION_MODEL`，思考参数照发 |
| 联网搜索 | `ChatRepository.kt:521, 532-538` → `DeepSeekApi.kt:229-246` | ⚠️ 有条件：`output_config.effort` | 无 `thinking` 字段（Anthropic 端点无该开关）；关档不传（`:537` 的 `if (s.thinkingEnabled)`） |
| 会话摘要 `summarize` | `ChatRepository.kt:318-330` | ❌ 有意关闭，且**已能真正关** | `thinkingEnabled=false` + `officialThinking = provider.isBuiltin`（`:328`）→ 官方得 `disabled`；自定义不传 |
| 错题复盘 `generateStudyReview` | `ChatRepository.kt:648-660` | ❌ 同上 | 同上（`:658`） |

## 4. 文档口径核对

| 文档位置 | 文档说法 | 代码实际 | 判定 |
|---|---|---|---|
| `docs/DeepSeekAPI接入.md:51` | `thinking.type = enabled/disabled`；开启时 `reasoning_effort` 取 `low/high/max`；项目默认 `low` | `ChatRequestBuilder.kt:38-45`、`SettingsStore.kt:80-81` | ✓ 一致 |
| `docs/DeepSeekAPI接入.md:113` | 「关闭→disabled、低→low、高→high、最大→max」 | `SettingsRepository.kt:50-55` | ✓ 一致 |
| `docs/DeepSeekAPI接入.md:114` | 「会话总结等辅助调用：非流式、**关思考**（省费用提速）」 | `ChatRepository.kt:318-330` 官方发 `disabled` | ✓ 一致（初稿时不一致，见附录 C） |
| `docs/DeepSeekAPI接入.md:52` / `:118` | 思考模式不传 temperature 系参数 | `ChatRequestBuilder.kt:22-49` 无该字段（单测 `不传 temperature 系参数` 覆盖） | ✓ |
| `../软件框架.md:740-741` | `reasoning_effort`「仅思考开启时携带」 | `ChatRequestBuilder.kt:45` | ✓ |
| `../软件框架.md:1101-1102` | 开关 = `thinking.type`；强度 = OpenAI `reasoning_effort` / Anthropic **`output_config.effort`** | `DeepSeekApi.kt:235-237` 已装配 `output_config.effort` | ✓ 一致（初稿时未实现，见附录 C） |
| `../软件框架.md:1104-1105` | 思考模式**默认开启**，服务端默认 `high`；`low→low、medium/high/xhigh→high、max→max` | 代码只发 `low/high/max`，落在恒等区间；白名单外回落 `low` | ✓ 一致 |
| `../软件框架.md:71`、`:431`、`:1028-1029` | 「开关 + 强度**三档**（low/high/max）」；UI 示意只画「[低] 高 最大」 | 代码把「开关」与「强度」**合并成一维四档**（关闭/低/高/最大） | △ 语义等价，但文档仍写三档，易被读成「没有关闭档」，建议补一句「关闭=开关维度」 |
| `../软件框架.md:707` | `model` 默认 `deepseek-v4-flash` | `SettingsStore.kt:19,79` 默认 `deepseek-flash`；`SettingsViewModel.kt:92-96` 兜底列表同为 `deepseek-flash`；`ChatRepository.kt:63` 注释称旧名会 400 | ✗ 文档 / 代码 / 代码注释三方不一致（见 §7-⑥） |

## 5. 运行时证据（logcat）

**结论：无运行证据，不编造。**

- 按任务要求执行 `android_shell_exec` → `logcat -d -t 800 | grep -i "ink-http" | tail -40`，在 **00:37、00:45、00:48** 共 3 次，全部返回 `{"ok":false,"code":"capacity-exhausted","executed":"unknown"}`；`pm list packages | grep -i com.ink.chat` 与 Termux 通道同样 `capacity-exhausted`。权限面板显示 Shizuku 已绑定（`shell2000`，`shExec` 在 supportedOps 内），但调用通道本轮不可用。
- 因此**无法确认**真机是否装 0.9.6/0.9.7、也无法抓任何实际请求体；本报告结论全部来自静态代码 + 文档 + 单测（只读）。
- 结构性补充（决定「以后能不能验」）：
  - 0.9.6 基线 `/chat/completions` **成功路径不打印请求体**，只在非 2xx 打印响应明细——历史日志里不可能有「档位 → 请求体」证据。
  - 0.9.7 新增请求前日志：`DeepSeekApi.kt:457` `Log.w("ink-http", "→ POST $chatUrl | " + body.toString().take(1200))`。这条日志让本项核验从此可被真机一键证实：
    `logcat -d | grep 'POST .*chat/completions' | tail -20`（可直接看 `thinking` / `reasoning_effort` 是否随档位变化）。
  - 联网分支同样有请求体日志（`DeepSeekApi.kt:257`），可直接看 `output_config.effort` 在不在。

## 6. 失效 / 有条件生效场景（最终状态）

| # | 场景 | 现状 | 证据 | 严重度 |
|---|---|---|---|---|
| ① | 自定义供应商 `supportsReasoning=true` | 档位只体现为 `reasoning_effort`；**「关闭」无法表达**（不传任何思考字段，若该端点默认思考则关不掉） | `ChatRequestBuilder.kt:46-48` | P1（语义缺口） |
| ② | 自定义供应商 `supportsReasoning=false` | 思考档不发任何参数；设置页已有「· 供应商不发送」提示 | `SettingsScreen.kt:554-558`、`:178` | P2（已提示） |
| ③ | 联网 + 自定义供应商 | 联网整体禁用（`useWeb` 含 `provider.isBuiltin`），不会误发 | `ChatRepository.kt:521` | — 已 gating |
| ④ | 带图（vision）分支 | 思考参数照发；若所选 vision 模型不接受 `thinking`，可能 400（未实测） | `ChatRepository.kt:513,520,540-558` | P2（待实测） |
| ⑤ | 联网分支的思考开关 | Anthropic 端点无 `thinking` 开关，只能带 `output_config.effort`；关闭档靠「不传 effort」表达 | `DeepSeekApi.kt:235-237`；`ChatRepository.kt:537` | P3（端点能力所限，已最优） |
| ⑥ | 默认模型名 | 默认 `deepseek-flash`，文档 `deepseek-v4-flash`，`ChatRepository.kt:63` 注释称旧名会 400 → 若注释为真，请求直接失败，**表现极像「思考档不生效」** | `SettingsStore.kt:19,79`；`SettingsViewModel.kt:92-96`；`ChatRepository.kt:63`；`../软件框架.md:707` | **P1（会伪装成思考失效，须先排除）** |
| ⑦ | 非枚举 effort 值 | 官方：builder 白名单兜底 `low`（`:51-56`）；**联网**：`DeepSeekApi.kt:235-237` 直接透传未走白名单（两处口径不一致） | `ChatRequestBuilder.kt:51-56` vs `DeepSeekApi.kt:235-236` | P3 |
| ⑧ | 发送中途改档 | `s` 在发送开始时快照，在途请求不受影响，下一次生效 | `ChatRepository.kt:147` | P3（预期行为） |
| ⑨ | 对话页 chip 与设置页提示不一致 | 设置页对自定义供应商显示「· 供应商不发送」，对话页 chip 仍显示「思考 · 低」，联网 chip 对自定义也照旧可开（实际被忽略） | `SettingsScreen.kt:554-558` vs `ChatHomeScreen.kt:346-350`；忽略逻辑 `ChatRepository.kt:521` | P2（误导，无功能损失） |
| ⑩ | 供应商列表未加载时提示兜底 | `activeProvider?.supportsReasoning ?: true` → 列表为 null 的瞬间不显示「不发送」 | `SettingsScreen.kt:107,178` | P3 |

## 7. 结论（分级）

### 已生效
**官方 DeepSeek + 文本对话 + 联网关闭**主路径的「关闭 / 低 / 高 / 最大」四档，**静态闭环、逐跳可证**：
UI 四档（`SettingsScreen.kt:334-348`）→ VM 转发（`SettingsViewModel.kt:99,113`）→ 仓库映射（`SettingsRepository.kt:50-55`）→ DataStore 双键同写（`SettingsStore.kt:112-115`，默认 `low/true`）→ 生成链路传参（`ChatRepository.kt:540-558`）→ 纯函数装配（`ChatRequestBuilder.kt:38-48`）→ `POST {baseUrl}/chat/completions`（`DeepSeekApi.kt:390-402`）。
关闭档**确实不发** `reasoning_effort`（`:45` 条件 + 单测 `:62`/`:126` 断言），低/高/最大分别发 `low/high/max`。

### 有条件生效
1. **自定义供应商**：gating 正确（`officialThinking = provider.isBuiltin`、`supportsReasoning = provider.supportsReasoning`），能力位 false 时正当省略；但「支持思考参数的供应商」在**关闭档无法真正关闭**（①）。
2. **联网搜索**：能带 `output_config.effort`，但只在官方供应商、且关档不传；Anthropic 端点没有开关语义（⑤）。
3. **带图分支**：档位照发，但 vision 模型是否接受 `thinking` 未实测（④）。
4. **摘要 / 复盘**：官方端已能真正 `disabled`（`ChatRepository.kt:328,658`），自定义不传——符合「辅助调用不思考」。
5. **切换时机**：只影响下一次发送（⑧）。

### 未生效
- **无**（就「四档是否落进请求体」而言，0.9.7 快照内已无静默失效的路径）。
- **运行证据缺失**：本轮工具通道不可用，没有任何真机请求体证据，不能说「线上已验证」。

## 8. 建议修法（不实施，交由 lead 分派）

1. **先排掉模型名这颗雷**（⑥）：确认官方现行 ID（`deepseek-flash` vs `deepseek-v4-flash`），统一 `SettingsStore.kt:19,79`、`SettingsViewModel.kt:92-96`、`ChatRepository.kt:63`、`../软件框架.md:707`；否则「思考档不生效」可能只是 400。
2. **自定义供应商关闭档语义**（①）：对 `supportsReasoning=true` 且用户选「关闭」，可考虑发 `reasoning_effort: "none"`（若供应商支持），或把「关闭 = 不发参数，供应商可能仍会思考」写进设置页文案。
3. **联网 effort 走同一白名单**（⑦）：`DeepSeekApi.kt:235-236` 复用 `ChatRequestBuilder` 的白名单（或抽公共 `normalizeEffort`），避免 `medium` 之类脏值直传 Anthropic。
4. **UI 一致性**（⑨）：对话页 chip 复用 `thinkRowValue` 同款提示（`ChatHomeScreen.kt:348`）；联网 chip 对非官方置灰并提示（`:346`）。
5. **文档三档 → 四档表述**（§4 末两行）：`../软件框架.md:71`/`:431` 补一句「关闭 = 开关维度，代码合并为四档」。
6. **日志隐私**：`DeepSeekApi.kt:457` 把请求体前 1200 字符（含用户对话正文）写进 logcat；诊断导出 / 分享日志前需脱敏（无 Key，但含正文）。
7. **真机复核**：装 0.9.7 后发一条消息，跑附录 B 第 4 条，确认四档在请求体里如实体现（这是本报告唯一缺的证据类型）。

## 9. 风险清单

| 等级 | 风险 | 影响 |
|---|---|---|
| P0 | 无 | 未发现让「官方四档整体失效」的静态缺陷 |
| P1 | 默认模型名可能 400（⑥） | 表现为「所有思考档都不生效」，最容易被误判 |
| P1 | 自定义供应商关闭档关不掉（①） | 语义缺口，用户以为关了其实供应商可能在思考 |
| P2 | vision 分支可能 400（④） | 带图 + 思考参数组合，待实测 |
| P2 | 对话页 chip 不提示「供应商不发送」（⑨） | 用户误判档位生效 |
| P2 | 请求体入 logcat（§8-6） | 用户正文进日志，诊断导出需脱敏 |
| P3 | 联网 effort 未走白名单（⑦）、列表未加载时提示兜底（⑩）、发送中途改档不即时（⑧） | 边缘体验 |

## 附录 A：本轮未能验证的事项

- 真机请求体 / 安装态 / 实际发出字段：工具通道 `capacity-exhausted`，无 logcat。
- 单测是否全绿、typecheck 是否通过：按要求未跑 Gradle / 未跑 `tools/typecheck.sh`（我全程只读）。
- DeepSeek 服务端对「省略 `thinking`」的实际默认行为：依据文档 `../软件框架.md:1104`「思考模式默认开启」推定（当前代码对官方已不再省略，此风险自然消失）。
- vision 模型是否接受 `thinking`：无 Key、不得发消息，未实测。

## 附录 B：复核命令（lead 可直接跑）

```bash
cd "/storage/emulated/0/WORK/01-开发项目/静墨/ink-chat"
# 1) 行号是否漂移（与本报告快照比对）
sha256sum app/src/main/java/com/ink/chat/{domain/model/ThinkLevel.kt,data/datastore/SettingsStore.kt,data/repo/SettingsRepository.kt,data/repo/ChatRepository.kt,network/DeepSeekApi.kt,network/ChatRequestBuilder.kt,ui/settings/SettingsViewModel.kt,ui/settings/SettingsScreen.kt,ui/chat/ChatHomeScreen.kt,ui/chat/ChatViewModel.kt,ui/components/InkDialog.kt,data/backup/BackupManager.kt,di/AppModule.kt} | awk '{print substr($1,1,12), $2}'
# 2) 映射三处
grep -n "setThinking\|thinkLevelOf" app/src/main/java/com/ink/chat/data/repo/SettingsRepository.kt
grep -n "officialThinking\|supportsReasoning\|addEffort\|EFFORTS" app/src/main/java/com/ink/chat/network/ChatRequestBuilder.kt
# 3) 分支与旁路（联网带 output_config / 摘要与复盘 officialThinking=provider.isBuiltin）
grep -n "output_config\|officialThinking = provider.isBuiltin\|useWeb =\|effort = if (s.thinkingEnabled)" app/src/main/java/com/ink/chat/{network/DeepSeekApi.kt,data/repo/ChatRepository.kt}
# 4) 真机证据（装 0.9.7 且发过消息后）
#    logcat -d | grep 'POST .*chat/completions' | tail -20
```

## 附录 C：审计窗口内的状态变化（含已修项）

| 时点 | 事件 | 对结论的影响 |
|---|---|---|
| 00:37 | 读到 **0.9.6 基线**：`DeepSeekApi.doChat` 内联装配、`thinking` 无条件发送、`ChatRepository` 直传 `apiKey`、无 `ChatRequestBuilder` | 初稿以「基线四档闭环」为底 |
| 00:44 | `ChatRequestBuilder` 落地但 `doChat` 未同步签名、`ChatRepository` 未传供应商能力位 | 一度**不可编译 / 自定义供应商会收到 `thinking`** |
| 00:45 | `doChat` 改用 builder + `baseUrl`；`ChatRepository` 开始接 `providerRepo` | 链路成形 |
| 00:46 | `ChatRepository` 完成 `baseUrl/officialThinking/supportsReasoning` 传参；`AppModule` 补第 7 个参数 | 主链闭环 |
| 00:47 | 初稿落盘（快照 D）。当时仍存在：① 联网丢 effort；④ 官方摘要省略 `thinking`（= 默认开）；⑥ 恢复备份不回官方；⑦ effort 无白名单 | 四项记为 P1/P2 |
| 00:52–00:53 | provider-core 修掉四项：`ChatRepository.kt:326-329`/`:656-659` 改 `officialThinking = provider.isBuiltin`；`anthropicMessages` 增 `effort` → `output_config`（`DeepSeekApi.kt:235-237`）；`restoreFrom` 补 `ACTIVE_PROVIDER_ID`（`SettingsStore.kt:175`）；builder 增白名单（`ChatRequestBuilder.kt:51-56`）+ 单测 `:126`/`:134` | 本报告按修复后（快照 E，00:53:18）重写；四项转为「已修」 |
| 00:54 | 复核哈希与快照 E 一致，无继续变动 | 报告结论有效 |

> 仍需 lead 注意：**provider-core 可能还会继续改**；若快照 hash 变化，请按附录 B 复核；本报告不替代 typecheck / 单测 / 真机日志。

---

## 附录 C · lead 复核（2026-12-09 01:05）

1. **单测已跑**：`bash build.sh :app:testReleaseUnitTest` → BUILD SUCCESSFUL；16 个测试类共 **184 tests / 0 failures / 0 errors**（164 既有 + 20 新增）。`ChatRequestBuilderTest` 逐字断言了四档（关闭/低/高/最大）与自定义供应商 gating，本报告“已生效”的静态结论有回归锁。
2. **模型名风险已排除**：官方现行模型页写的是 `deepseek-flash`（旧 `deepseek-v4-flash` 仍被接受，由 V4.1-Flash 承接），所以 `AppSettings.model = "deepseek-flash"` 不是 400 雷；本轮同时把 `ChatRepository.VISION_MODEL` 从旧名 `deepseek-v4-flash` 统一为 `deepseek-flash`，并删掉自相矛盾的注释。参考 [DeepSeek 模型 & 价格](https://api-docs.deepseek.com/zh-cn/quick_start/pricing/)。
3. **运行时证据仍缺**：手机操控通道本轮返回 `capacity-exhausted`，未拿到 logcat；不补造。装 0.9.7 后发一条消息，`logcat -d | grep 'POST .*chat/completions'` 即可补齐最后一块。
4. **0.9.7 构建**：versionCode 20 / versionName 0.9.7，APK sha256 `809164b7…c484940b3d`；联网分支的 `output_config.effort` 仍无真机服务端验证，若该端点拒未知字段，回滚点只有 `ChatRepository` 一处（useWeb 传 `effort = null`）。
