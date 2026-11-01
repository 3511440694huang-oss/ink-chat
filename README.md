# 静墨 · ink-chat

面向墨水屏设备的 DeepSeek 客户端。以「读一段对话」为第一设计目标：无动画、纯灰阶、纸面排版，同时把 LaTeX 公式、代码、表格和学习材料都排到能长时间阅读的程度。

- 平台：Android 6.0+（minSdk 23 / targetSdk 34）
- 技术栈：Kotlin · Jetpack Compose · Room · DataStore · OkHttp · Koin
- 许可证：MIT

---

## 简介

墨水屏的刷新方式和 LCD 完全不同：全刷会黑闪、局部刷新有残影、动画几乎不可读。静墨据此重新设计了整个交互——没有转场、没有涟漪、没有滑动删除，所有状态变化都是瞬时跳变；界面只用五级灰和 1dp 线条，字距行距按书页调过。

联网、推理、图片理解全部交给 DeepSeek API，设备只负责排版、输入与存储。历史、搜索、错题本、导出完全离线可用。

---

## 特性

### 阅读与排版

- **零动画渲染**：全局无涟漪、滚动禁用惯性，翻页使用「整屏无动画跳转」
- **自研 Markdown 渲染**：标题层级、有序/无序列表、引用、代码块（带复制）、表格等宽预排版、分割线
- **自研 LaTeX 渲染引擎**：块级公式走盒模型几何排版（分数、根号、上下标、大运算符、矩阵/分段函数、`\xrightarrow` 长箭头、mhchem 化学式），行内公式转 Unicode 精排
- **符号覆盖**：以 KaTeX 常用符号集为基准，希腊字母、关系符、箭头、集合逻辑、大运算符、函数名、定界符俱全；`\tag`、`\mathbb`、`\mathcal`、`\boxed` 等均有正确呈现
- **漏字修补**：模型忘写 `$…$` 时的裸命令（`\alpha`、`\frac{}{}`、`\begin{cases}`）自动识别并渲染；未知命令不再把反斜杠漏到屏幕上
- **数学字体**：内置 Noto Sans Math + Noto Sans（OFL），上下标与冷门数学符号不会出现空方框
- **函数图像**：公式块一键出图，支持四则、乘方、隐式乘法、`\frac`、`\sqrt`、`|x|` 与常用初等函数

### 对话

- 多会话管理：新建、重命名、置顶、搜索、删除、批量管理
- 思考链：折叠展示 + 强度三档（低 / 高 / 最大）
- 流式开关、生成中止（保留半截）、失败重试、重新生成
- 一键复制全文，或进入「选择」模式拖选任意片段复制
- 消息跳转、会话总结、导入导出、完整备份与恢复
- 附件：图片理解、纯文本文件读取、联网搜索

### 学习模式「学堂」

- **五套场景提示词**：引导（苏格拉底式，只给下一步）、讲解（考点→步骤→依据→易错点）、出题（严格题卡格式）、重练（判错 + 变式题）、精读（英语高考级阅读）
- **题卡渲染**：模型按协议输出题干、A/B/C/D 选项、答案、解析、知识点、难度，自动渲染成可作答的卡片；点选即判、原地展开解析
- **错题本**：做错自动收录，按「题干 + 选项」去重，记录每次做错的时间、所选答案与错因（审题 / 概念 / 计算 / 粗心 / 没思路）
- **自动分类**：学科与知识点由标签与本地关键词规则推断，离线可用
- **复盘总结**：本地统计（学科分布、高频知识点、错因分布、近期趋势）后交由模型生成薄弱点分析与复习计划

### 输入

- **数学键盘**：六类键位（常用 / 结构 / 希腊 / 关系 / 函数 / 箭头），结构键插入后光标自动停在空槽里
- 常用短语与提示词模板

### 显示

- 纸白 / 反色主题，五级灰对偶切换
- 字号三档、行距两档、自定义字体导入

---

## 安装

### 直接安装

在 [Releases](https://github.com/3511440694huang-oss/ink-chat/releases) 下载最新 APK，通过系统文件管理器安装。

> 墨屏设备常见限制：ROM 可能阉割了「安装未知应用」页面。此时请用系统文件管理器打开 APK，或通过 `adb install` 安装。

### 从源码构建

环境要求：JDK 17、Android SDK（compileSdk 36）、Gradle 8.11.1。

```bash
# 指定本机 SDK 路径
echo "sdk.dir=/your/android-sdk" > local.properties

bash build.sh                        # debug APK
bash build.sh :app:assembleRelease   # release APK
bash build.sh :app:testDebugUnitTest # 单元测试
```

产物：

- `app/build/outputs/apk/debug/app-debug.apk`
- `app/build/outputs/apk/release/app-release.apk`

> 在 arm64 设备上就地构建时，AGP 默认的 aapt2 可能不可用，可用本地 aarch64 版本覆盖：
> `android.aapt2FromMavenOverride=/path/to/aapt2`（写进 `local.properties` 或作为 `-P` 参数）。

---

## 使用

1. 打开应用 → 设置 → 填入 DeepSeek API Key（以 Keystore AES-GCM 加密后保存在本机）
2. 在下方输入框直接提问；顶栏可进入会话列表与设置
3. 输入区左侧 chip：「学堂」切换学习场景，「联网」开关联网搜索，「思考」调整推理强度；「数学」展开数学键盘
4. 公式下方出现「▣ 看图像」可查看函数图像；消息操作条提供复制 / 选择 / 图像 / 重试 / 删除

---

## 项目结构

```
app/src/main/java/com/ink/chat/
├── data/
│   ├── room/            # Room 数据库（会话 / 消息 / 用量 / 模型缓存 / 错题本）
│   ├── datastore/       # DataStore 设置、Keystore 加解密
│   ├── repo/            # 仓库层（对话、设置、错题本、附件、字体、备份）
│   └── transfer/        # 导入导出协议
├── network/             # DeepSeek API、SSE 解析、重试策略、错误映射
├── domain/model/        # 领域模型（消息、会话、学习卡片…）
├── ui/
│   ├── markdown/        # Markdown 解析、LaTeX 引擎（TexRender / TexUnicode / TexSymbols）
│   ├── plot/            # 函数表达式解析与图像绘制
│   ├── study/           # 学习模式：题卡、错题本、复盘
│   ├── chat/ sessions/ settings/ balance/ components/ theme/
└── util/                # 工具（时间、价格、JSON 清洗、崩溃留痕）
```

---

## 测试

渲染与解析层为纯 Kotlin，可在 JVM 上直接验证：

```bash
bash build.sh :app:testDebugUnitTest
```

覆盖 LaTeX 渲染（含「渲染结果不得残留反斜杠 / 美元符」的不变式）、Markdown 解析、题卡解析、函数表达式求值等。

> 注意：单元测试跑在 OpenJDK 上，而 Android 使用 ICU 正则引擎，两者对少数写法的容忍度不同（例如未转义的 `}`）。涉及正则的改动请在真机验证。

---

## 已知限制

- 无语音输入 / TTS：目标设备性能与音质受限
- 无账号体系与云同步：数据即设备，通过导出/备份迁移
- 块级 LaTeX 支持常用子集，不覆盖完整 TeX（宏定义、复杂宏包不在支持范围）
- 函数图像仅支持一元显函数 `y=f(x)`

---

## 致谢

- 字体：Noto Sans Math、Noto Sans（SIL Open Font License）
- 符号集参考：[KaTeX](https://katex.org/) 的符号支持表

## 许可证

[MIT](LICENSE)
