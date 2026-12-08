# 静墨 0.9.7 发布说明（versionCode 20）

> 构建日期：2026-12-09　｜　基线：0.9.6（versionCode 19）
> 产物：`ink-chat-v0.9.7-release.apk`（13,720,429 B）
> sha256：`809164b7be7e1ec192efa5128156db8f3cf9d18b0dd0c498a7f35dc484940b3d`

## 一、这版新增

### 1. 自定义模型供应商（OpenAI 兼容）

- 设置 → 模型供应商：内置 DeepSeek 官方 + 可添加多个自定义端点。
- 每个供应商独立保存：名称、Base URL、加密 API Key、模型列表缓存、是否支持思考参数。
- 支持 `GET {baseUrl}/models` 一键拉取模型列表，按供应商缓存；切换供应商时自动带出对应模型。
- 支持 `POST {baseUrl}/chat/completions` 标准协议；Base URL 自动补 `https://`、去尾部斜杠。
- 官方与自定义随时切换；切回官方时若当前模型不属于官方列表，自动落到官方第一个模型。

### 2. 思考等级核验与修复

- 官方 DeepSeek + 文本对话：关闭 / 低 / 高 / 最大四档全链路生效；关闭档只发 `thinking: disabled`，不传 `reasoning_effort`。
- 自定义供应商：只有勾选「支持思考参数（reasoning_effort）」才发送；未勾选时不发 `thinking` / `reasoning_effort`，避免未知字段被拒。
- 联网搜索分支补 `output_config.effort`（官方 Anthropic 端点），不再静默丢失思考档。
- 会话总结 / 错题复盘对官方显式发 `thinking: disabled`（此前省略等于默认思考）。
- `reasoning_effort` 收口到 low / high / max；脏值回落 low。

### 3. 配套修正

- 自定义供应商下不发送 DeepSeek 专用 file 内容块（图片降级为文字占位），不启用联网搜索/余额查询。
- 备份恢复后当前供应商回官方，避免指向已不存在的自定义项；备份仍不含任何 API Key。
- 备份/恢复、设置页 Key 提示、供应商删除二次确认等交互按纸面语言实现。
- 构建版本 0.9.7 / 20；单测 164 → **184**。

## 二、已知限制

- 自定义供应商只走标准 `/chat/completions`：**联网搜索、图片理解、余额查询仍仅 DeepSeek 官方可用**（设置页会标注）。
- 自定义供应商未拉取模型列表时发送会提示「请先在设置里选择模型」，不会把官方模型名发到别家端点。
- `http://` 端点需明文传输（已允许，仅建议可信局域网）；API Key 会随请求发出，UI 有提示。
- 联网搜索 + 思考档的 `output_config.effort` 尚无真机服务端实测；若端点拒绝，回滚点只有 `ChatRepository` 一处。
- 模型缓存只增不删（旧 ID 可能残留到下拉列表），不影响新模型使用。

## 三、安装 / 升级

- 与 0.9.3–0.9.6 同一签名证书（`CN=Android Debug`，SHA-256 `1D:DE:9D:98…BC:BD`），可直接覆盖安装，数据保留。
- 墨屏 ROM 若阉割「安装未知应用」页：用系统文件管理器打开 APK，或 `adb install -r`。
- 升级后：设置 → 模型供应商 → 添加供应商 → 填 Base URL / Key → 保存 → 拉取模型 → 选模型。

## 四、验证记录

| 项 | 结果 |
|---|---|
| `bash tools/typecheck.sh` | 75 files，退出码 0 |
| `bash build.sh :app:testReleaseUnitTest` | BUILD SUCCESSFUL；184 tests / 0 failures / 0 errors |
| `bash build.sh :app:assembleRelease` | BUILD SUCCESSFUL；4m12s（clean 全量） |
| APK badging | `com.ink.chat` / 0.9.7 / 20 / minSdk 23 / targetSdk 34 / compileSdk 36 |
| apksigner | 验签通过；证书与 0.9.3/0.9.6 连续 |
| 字符串抽检 | `模型供应商`、`支持思考参数`、`拉取模型`、`自定义供应商` 均在 dex |
| 真机 UI / logcat | 未执行（手机操控通道 `capacity-exhausted`）；APK 已交付待装机验收 |

## 五、发布资产

- APK：`/sdcard/Download/DSH-Go/03-ink-chat/ink-chat-v0.9.7-release.apk`
- 校验和：`发布/SHA256SUMS.txt`（已追加 0.9.7；补 0.9.3 GitHub digest 行；标注 0.9.4/0.9.5 未归档）
- 资产审计：`docs/asset-audit-097.md`（GitHub 最新 Release 仍为 v0.9.3，源码/tag 也停在 0.9.3；建议直接发 0.9.7，一次补齐源码 + tag + APK + 校验和 + 说明）
- 思考核验：`docs/thinking-audit-097.md`
- 团队契约：`docs/TEAM-CONTRACT-097.md`
