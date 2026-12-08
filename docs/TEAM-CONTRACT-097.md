# 0.9.7 团队契约（自定义供应商 + 思考等级核验 + 资产审计）

## 背景（用户原话）

> `/storage/emulated/0/WORK/01-开发项目/静墨/`
> 1.审计一下资产
> 2.新增自定义模型供应商功能，并支持拉取模型列表
> 3.检查一下模型的思考等级选择是否生效
> 调用团队加快开发速度

当前基线：v0.9.6（versionCode 19），164 单测，APK 已交付但 GitHub 最新 Release 仍停在 v0.9.3。
工作区**没有 git**，多人同时改文件；每个代理只碰自己名下的文件。

## 目标 / 分工

| 路 | Agent | 产物 |
|---|---|---|
| A 资产审计 | asset-audit | `docs/asset-audit-097.md`（只读，不改代码） |
| B 供应商核心 | provider-core | 数据模型 / DataStore / Repository / 网络 / 对话路由 / 单测 |
| C 供应商 UI | provider-ui | 设置页供应商管理 + 模型选择 + 思考档提示（只碰 UI 文件） |
| D 思考核验 | think-verify | `docs/thinking-audit-097.md`（只读，不改代码） |

lead 负责契约、集成、最终 typecheck / 单测 / Gradle 构建与交付。

## 硬约束

1. 纸面语言不变：无动画、无涟漪、无彩色、直角 1dp 线、触区 ≥48dp。
2. **不新增依赖，不改 `app/build.gradle.kts`**。
3. 正则一律 `SafeRegex.of()`，字面量花括号转义（Android ICU 红线）。
4. 子代理**不跑 Gradle**；只用 `bash tools/typecheck.sh`（在 `linux_bash` 里跑）。`tools/` 只读。
5. 不 git commit / push / 发布 Release。
6. API Key 一律 `CryptoManager.encrypt` 后存；UI 与日志不得出现明文。供应商密钥与官方 Key 分开存。
7. 不破坏 DeepSeek 官方行为：默认供应商仍是 DeepSeek；余额、联网搜索、图片理解仅官方供应商可用。
8. 只支持 OpenAI 兼容自定义供应商：`GET {baseUrl}/models`、`POST {baseUrl}/chat/completions`。
9. 文件写作用域见下表，**越界文件一律不碰**；需要改别人的文件时在报告里提出，由 lead 改。

## 写作用域

| Agent | 可写文件 |
|---|---|
| B provider-core | 新建 `domain/model/ModelProvider.kt`、`network/ChatRequestBuilder.kt`；改 `network/DeepSeekApi.kt`、`data/datastore/SettingsStore.kt`、`data/repo/SettingsRepository.kt`、`data/repo/ChatRepository.kt`、`di/AppModule.kt`；新建 `app/src/test/java/com/ink/chat/network/ChatRequestBuilderTest.kt`、`app/src/test/java/com/ink/chat/data/ModelProviderTest.kt` |
| C provider-ui | 改 `ui/settings/SettingsScreen.kt`、`ui/settings/SettingsViewModel.kt`；新建 `ui/settings/ProviderDialogs.kt` |
| A / D | 各自 `docs/*-097.md`（只读代码） |

## 数据与接口契约

### 1) `domain/model/ModelProvider.kt`（B）

```kotlin
data class ModelProvider(
    val id: String,
    val name: String,
    val baseUrl: String,
    val apiKeyEnc: String = "",
    val isBuiltin: Boolean = false,
    val supportsReasoning: Boolean = false,
    val models: List<String> = emptyList(),
    val fetchedAt: Long = 0L,
) {
    val hasKey: Boolean get() = apiKeyEnc.isNotBlank()

    companion object {
        const val BUILTIN_ID = "deepseek"
        const val BUILTIN_NAME = "DeepSeek 官方"
        const val BUILTIN_BASE_URL = "https://api.deepseek.com"

        fun builtin(apiKeyEnc: String, models: List<String> = emptyList(), fetchedAt: Long = 0L): ModelProvider
        /** 去空白、补 https://、去尾部 /；非法返回 null */
        fun normalizeBaseUrl(raw: String): String?
    }
}
```

内置官方供应商 `isBuiltin = true, supportsReasoning = true`；自定义默认 `supportsReasoning = false`。

### 2) `AppSettings` / `SettingsStore`（B）

`AppSettings` 末尾追加两个字段（必须带默认值，避免旧构造点报错）：

```kotlin
/** 自定义供应商（JSON 数组字符串；只存自定义，不含内置 DeepSeek） */
val providersJson: String = "",
/** 当前供应商 id；默认 "deepseek" */
val activeProviderId: String = "deepseek",
```

DataStore 键：`providers_json`、`active_provider_id`；新 setter：

```kotlin
suspend fun setProviders(json: String)
suspend fun setActiveProvider(id: String)
```

不要修改 `restoreFrom(...)`（0.9.7 备份不含自定义供应商，恢复后回官方，避免把密钥带进备份）。

### 3) `data/repo/SettingsRepository.kt`（B）

在保留现有方法的前提下新增：

```kotlin
fun providersFlow(): Flow<List<ModelProvider>>
suspend fun providers(): List<ModelProvider>
suspend fun activeProvider(): ModelProvider
suspend fun providerById(id: String): ModelProvider?

/** 新建（id=null，生成 "p_"+UUID）或编辑自定义供应商。
 *  plainKey: null=保留原密钥；""=清空；非空=加密替换。
 *  name/baseUrl 非法抛 IllegalArgumentException。内置供应商不可经此编辑。 */
suspend fun saveProvider(
    id: String?,
    name: String,
    baseUrl: String,
    plainKey: String?,
    supportsReasoning: Boolean,
): ModelProvider

/** 删除自定义供应商；内置返回 false。若删的是当前供应商 → 切回 deepseek。 */
suspend fun deleteProvider(id: String): Boolean

/** 切换当前供应商；存在且缓存模型非空、当前 model 不在其中 → 自动选第一个。 */
suspend fun selectProvider(id: String): Boolean

/** 拉取指定供应商模型列表并缓存；providerId=null 表示当前供应商。失败/无 Key → null。
 *  官方：写 models_cache，仍按含 "deepseek" 过滤；
 *  自定义：写回 providersJson 的 models/fetchedAt，不过滤。空列表不覆盖旧缓存。 */
suspend fun refreshModels(providerId: String? = null): List<String>?

/** 指定供应商缓存模型；providerId=null 表示当前供应商。 */
suspend fun cachedModels(providerId: String? = null): List<String>
```

解析规则：

- `providers()` = 内置（Key 复用 `AppSettings.apiKeyEnc`，模型取 `models_cache`）+ `providersJson` 里的自定义项。
- `activeProviderId` 找不到时回退内置，不崩。
- 现有 `refreshModels()` 无参调用保持兼容（等价于 `refreshModels(null)`）。
- `refreshBalance()` 只用内置 Key，不受当前供应商影响。

### 4) `network/ChatRequestBuilder.kt` + `DeepSeekApi`（B）

新建纯函数（可 JVM 单测，不依赖 Android）：

```kotlin
object ChatRequestBuilder {
    fun build(
        model: String,
        messages: List<JsonObject>,
        stream: Boolean,
        thinkingEnabled: Boolean,
        effort: String?,
        officialThinking: Boolean,
        supportsReasoning: Boolean,
    ): JsonObject
}
```

装配规则（顺序固定，单测逐字断言）：

| 场景 | `thinking` | `reasoning_effort` |
|---|---|---|
| 官方 + 开 + effort=low/high/max | `{"type":"enabled"}` | 对应值 |
| 官方 + 关 | `{"type":"disabled"}` | 不传 |
| 自定义 + supportsReasoning=true + 开 | 不传 | effort |
| 自定义 + supportsReasoning=true + 关 | 不传 | 不传 |
| 自定义 + supportsReasoning=false | 不传 | 不传 |

`stream=true` 时仍带 `stream_options.include_usage=true`。不传 temperature 系参数。

`DeepSeekApi` 签名（新增参数放在回调参数之前，全部带默认值）：

```kotlin
suspend fun chatCompletions(
    apiKey: String,
    model: String,
    messages: List<JsonObject>,
    stream: Boolean,
    thinkingEnabled: Boolean,
    effort: String?,
    baseUrl: String = BASE_URL,
    officialThinking: Boolean = true,
    supportsReasoning: Boolean = false,
    onBatch: ... = null,
    onPhase: ... = null,
    onSignal: ... = null,
    deadlineAt: ... = ...,
): ApiOutcome

suspend fun listModels(
    apiKey: String,
    baseUrl: String = BASE_URL,
    filterDeepSeek: Boolean = true,
): List<String>?
```

`doChat` 内部改用 `ChatRequestBuilder.build`；URL 用 `"$baseUrl/chat/completions"`（baseUrl 已去尾斜杠）。`anthropicMessages` / `queryBalance` / `uploadFile` 保持官方端点不变。

### 5) `ChatRepository`（B）

- 构造函数末尾追加 `private val providerRepo: SettingsRepository`；同步改 `di/AppModule.kt` 的 `ChatRepository(get(), ...)` 参数个数。
- `send` / `regenerate`：用 `providerRepo.activeProvider()` 解出 Key（内置用 `AppSettings.apiKeyEnc`，自定义用 provider 的 `apiKeyEnc`）；Key 空 → `NoApiKey`。
- `performGenerationInner`：
  - `provider = providerRepo.activeProvider()`；
  - `model = s.model.ifBlank { provider.models.firstOrNull().orEmpty() }`，空则失败文案「请先在设置里选择模型。」
  - `useVision = visionMsgId != null && provider.isBuiltin`（自定义供应商不发送 DeepSeek file 块）；
  - `useWeb = s.webSearch && !useVision && provider.isBuiltin`（自定义忽略联网搜索）；
  - 调用聊天时传 `baseUrl = provider.baseUrl, officialThinking = provider.isBuiltin, supportsReasoning = provider.supportsReasoning`。
- `summarize` / `generateStudyReview`：同样按当前供应商取 Key + baseUrl；`officialThinking=false`、`supportsReasoning=false`、`thinkingEnabled=false`。
- usage 记录实际使用的 `model`。

### 6) UI（C）

`SettingsViewModel`：

- 新增 `providers: StateFlow<List<ModelProvider>>`、`activeProviderId: StateFlow<String>`（或从 settings 派生）。
- `models` 仍表示**当前供应商**的模型；首次进入/切换供应商后静默刷新。
- 新增 `selectProvider(id)`、`saveProvider(...)`、`deleteProvider(id)`、`refreshModelsFor(id)`（错误转 `_notice` 文案，不崩溃）。
- `saveApiKey` 继续只改官方 Key。

`SettingsScreen`：

- 「账户」区新增一行 `模型供应商`，右侧显示当前供应商名；点击打开供应商管理对话框。
- 供应商管理：列出「DeepSeek 官方 + 自定义」，当前项反色；每项可「编辑」「删除」（内置不可删）；底部「添加供应商」「拉取模型」。
- 编辑对话框字段：名称、Base URL、API Key（已存则占位「已保存（末四位 xxxx）」）、`支持思考参数（reasoning_effort）` 开关行；底部「保存」「删除」。
- 模型行点击时展示当前供应商的模型；列表空时提示「先拉取模型列表」。
- 自定义供应商激活时：思考强度行值追加「· 供应商不发送」提示（`supportsReasoning=false`）；联网搜索行值改为「仅官方」且点击提示不生效；余额行保留但标注「官方」。
- 全部复用 `InkDialog` / `InkInputField` / `inkClickable`，不引新组件库；对话框内可滚动，高度受屏。

### 7) 单测（B）

- `ChatRequestBuilderTest`：上表 5 种场景 + `stream_options` + 无 temperature 字段。
- `ModelProviderTest`：`normalizeBaseUrl`（补 https、去尾斜杠、非法拒绝）、`builtin` 默认值。
- 不改既有测试；若既有测试因构造参数变化失败，只做最小适配并在报告说明。

## A 资产审计（asset-audit）

只读，产出 `docs/asset-audit-097.md`：

1. GitHub `3511440694huang-oss/ink-chat`：releases / tags / 每个 release 的 assets 名称、size、digest；最新 release 与本地 0.9.6 的差距。
2. 本地 `发布/SHA256SUMS.txt` 与 `/sdcard/Download/DSH-Go/03-ink-chat/*.apk` 对照；缺哪些版本、哪些哈希对不上。
3. APK 元信息：`aapt2 dump badging` 的 versionName/versionCode/minSdk/targetSdk；签名证书摘要与历史是否一致（工具缺失就标注未验证）。
4. 文档与代码一致性抽查：README 特性、版本号、docs 链接、`软件框架.md` 里程碑。
5. 给出 P0/P1/P2 结论与「是否建议发 0.9.7 Release」的判断；不执行任何发布。

## D 思考等级核验（think-verify）

只读，产出 `docs/thinking-audit-097.md`：

1. 全链路逐跳核对：UI 四档 → `setThinkLevel` → DataStore（thinking_enabled/effort）→ `thinkLevelOf` → `ChatRepository` → 请求体 `thinking` / `reasoning_effort`。
2. 用 `logcat -d`（`android_shell_exec`，只读）找 `ink-http` 实际请求日志；没有就明确写「无运行证据」，不编造。
3. 核对文档口径（`docs/DeepSeekAPI接入.md` §三、`软件框架.md` A.2）与代码是否一致。
4. 列出失效场景：联网搜索走 Anthropic 端点时不带 effort；自定义供应商是否需要 gating；关闭档是否真的不传 effort。
5. 结论分「已生效 / 有条件生效 / 未生效」，每条给文件行号证据。

## 验收

- A/D 报告落盘；B/C 代码完成。
- `bash tools/typecheck.sh` 退出码 0（lead 最终跑）。
- 新增单测通过；既有 164 单测不回退（lead 跑 `:app:testReleaseUnitTest`）。
- `bash build.sh :app:assembleRelease` 产出 APK，versionCode=20 / versionName=0.9.7。
- 最终报告：审计结论、供应商用法、思考等级结论、构建产物路径与 sha256。

## 协作规则

- 先读契约再动手；改动前先 `read` 目标文件。
- 不并行改同一文件；B/C 的文件集不重叠。
- C 若在 B 完成前无法通过 typecheck，不要改 B 的文件，报告「等待 core」即可；lead 会统一跑。
- 子代理报告只写：改了什么文件、关键决策、验证命令与结果、遗留风险。
