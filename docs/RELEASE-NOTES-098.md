# 静墨 0.9.8 发布说明（OpenCode 供应商修复）

> 构建日期：2026-12-09　｜　基线：0.9.7（versionCode 20）
> 产物：`ink-chat-v0.9.8-release.apk`（13,720,424 B）
> sha256：`6350acdbe07524f5cb3b703106ba74ff3170dc8dafe9974ddfde2cc397482520`

## 一、问题

在 0.9.7 用自定义供应商接 OpenCode（Zen / Go）时，`POST /chat/completions` 返回 400，界面只显示「请求格式错误」。

根因有两类：

1. **OpenCode Go 要求 `x-opencode-session` 请求头**（每段会话稳定、会话之间不同），并要求客户端自报 User-Agent；缺失时返回 `400 MissingSessionID`。0.9.7 只发 `Authorization` / `Content-Type`，必然触发。
2. **OpenCode 的 Base URL 路径布局容易填错**：Zen 是 `/zen/v1`（新 `/inference/openai/v1`），Go 是 `/zen/go/v1`（新 `/inference/go/openai/v1`）；只填到 `/zen/go` 或 `/inference/go` 时，请求会落到错误路径。另有 Zen 的 GPT/Claude 模型走 `/responses`、`/messages`，并非 Chat Completions。

## 二、修复

- **自动发送 OpenCode 会话头**：仅当供应商 Base URL 是 `opencode.ai` 或子域时，为每条请求加
  `x-opencode-session: ink-chat-<providerId>-<用途>-<conversationId>` 和 `User-Agent: ink-chat/0.9.8`；
  其他供应商不发送，避免会话信息外泄。
- **Base URL 自动补全**：`/zen`、`/zen/go`、`/inference`、`/inference/go` 分别补成官方版本段；
  误粘贴的 `/chat/completions` 后缀自动去掉。
- **400 错误透出服务端原文**：现在会显示 `请求格式错误：<服务端 message>`（截断 160 字），
  缺 `x-opencode-session` 时直接提示 OpenCode 会话头，不再只有一句「请求格式错误」。
- **供应商编辑页提示**：填到 opencode.ai 时显示正确 Base URL 与「Zen 的 GPT/Claude 模型走独立端点」提醒。
- 主对话、会话总结、错题复盘三条链路都带同样的会话头。

## 三、限制

- 本版仍只走 OpenAI Chat Completions。OpenCode Zen 的 GPT/Claude 模型需要 `/responses` 或 `/messages` 协议，
  在 Zen 下请选 DeepSeek / GLM / Kimi / MiniMax 等 Chat Completions 模型；OpenCode Go 的文字模型由网关转译，
  一般可直接用。
- 会话头方案按 OpenCode 官方说明实现；若服务端后续改协议，需要再适配。

## 四、验证

| 项 | 结果 |
|---|---|
| `bash tools/typecheck.sh` | 75 files，退出码 0 |
| `bash build.sh :app:clean :app:testReleaseUnitTest :app:assembleRelease` | BUILD SUCCESSFUL；**190 tests / 0 failures / 0 errors** |
| APK badging | `com.ink.chat` / 0.9.8 / 21 / minSdk 23 / targetSdk 34 |
| apksigner | 验签通过；证书与 0.9.3–0.9.7 连续 |
| dex 抽验 | `x-opencode-session`、`OpenCode Go` 字符串已进包 |
| 真机请求 | 未执行（手机操控通道不可用）；APK 已交付待装机验收 |

## 五、安装 / 使用

- APK：`/sdcard/Download/DSH-Go/03-ink-chat/ink-chat-v0.9.8-release.apk`
- 同签名可覆盖安装，数据保留。
- 设置 → 模型供应商 → 编辑 OpenCode 供应商：
  - Go：`https://opencode.ai/zen/go/v1` 或 `https://opencode.ai/inference/go/openai/v1`
  - Zen：`https://opencode.ai/zen/v1` 或 `https://opencode.ai/inference/openai/v1`
- 若仍报 400，界面现在会显示服务端原文；把该句和所用模型 ID 发回来即可继续定位。
