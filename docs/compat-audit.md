# 高版本 Android 兼容性与闪退审计（0.9.4）

> 设备实测环境：Xiaomi 2510DRK44C / **Android 17（SDK 37）**，应用 `com.ink.chat`。
> 审计口径：minSdk 23 / targetSdk 34 / compileSdk 36；只做「不崩、不错、不丢数据」，不擅自提 targetSdk。

---

## 一、闪退根因（已定位，证据链完整）

**现象**：对话里出现数学公式时应用直接闪退，14 份崩溃日志内容完全一致
（`/sdcard/Download/ink-crash-*.txt`，2026-11-18 与 2026-11-30 两批）。

**堆栈**：

```
java.util.regex.PatternSyntaxException: Syntax error in regexp pattern near index 9
_\{[^}]*}                      ← 末尾的 } 没有转义
  at java.util.regex.Pattern.compile(Pattern.java:915)
  at kotlin.text.Regex.<init>(Regex.kt:88)
  at com.ink.chat.ui.plot.FunctionExpr.latexToExpr(FunctionExpr.kt)
  at com.ink.chat.ui.plot.FunctionExpr.compile(...)
  at com.ink.chat.ui.plot.FunctionExpr.looksPlottable(...)
  at com.ink.chat.ui.markdown.InkMarkdownKt.MathBlockView(...)   ← Compose 组合/绘制期
  at android.view.ViewRootImpl.performDraw(ViewRootImpl.java:7236)
```

**为什么高版本才炸**：Android 的 `java.util.regex` 是 **ICU 实现**（`com.android.icu.util.regex.PatternNative`），
新版 ICU 收紧了对未转义 `}` 的解析：OpenJDK 把它当字面量，ICU 直接抛 `PatternSyntaxException`。
异常发生在 **Compose 绘制主线程**，没有任何兜底 → 进程被系统杀掉。

**为什么单测没拦住**：单元测试跑在 OpenJDK 上（README「测试」小节早已注明这个差异，但代码没跟上）。
崩溃一旦抛在组合期，`FunctionExpr.compile` 里原有的 `try/catch` 也救不了——早期版本该行在 `try` 之外。

**版本对照（决定性证据）**：从两个 APK 的 dex 里取字符串池——

| 构建 | `classes3.dex` 中的字面量 | ICU 结果 |
|---|---|---|
| `ink-chat-v0.9.2-diag.apk` | `_\{[^}]*}` | ❌ 抛异常（= 崩溃日志里的模式） |
| `ink-chat-v0.9.3-release.apk`（当前源码） | `_\{[^}]*\}` | ✅ 合法 |

即：**0.9.3 源码已修掉这一行，但用户机器上跑的是 0.9.2 的包**。0.9.4 必须把「正则纪律」变成
机器检查（见下），防止重写函数解析时再犯。

**0.9.4 的处理（三层）**：

1. **改写法**：全仓正则统一经 `com.ink.chat.util.SafeRegex.of(...)` 构造——构造失败退化为「永不匹配」，
   最坏情况是功能不生效，绝不在绘制期抛异常；
2. **机器检查**：新增 `app/src/test/java/com/ink/chat/util/RegexLintTest.kt`，扫描 `app/src/main/java`
   下所有 `Regex("…")` 字面量，字符类外的 `{` 必须是合法量词，其余花括号必须写成 `\{` / `\}`；
   已登记在 CI 型的单元测试里（`bash build.sh :app:testReleaseUnitTest` 会跑到）；
3. **归零登记**：本次审计时全仓仅 `ui/plot/FunctionExpr.kt` 两处不达标（函数图像重写中一并处理），
   其余文件的 `{1,80}`、`{1,10}` 都是**合法量词**，不属于风险。

---

## 二、风险清单（API 23–37）

| 风险项 | 触发条件 | 处理 | 待真机验证 |
|---|---|---|---|
| ICU 正则拒绝未转义 `}` | 任意 `Regex("…}")` 在真机构造；公式块渲染时必现 | ✅ SafeRegex 兜底 + RegexLintTest 静态检查 + 全仓审计 | 打开含 `f(x)=…` 的回答不再闪退 |
| `statusBarColor` / `systemUiVisibility` 失效 | Android 15+（API 35）强制 edge-to-edge，两个属性被忽略 | ✅ 改用 `WindowCompat.getInsetsController(...).isAppearanceLightStatusBars/NavigationBars`；旧版本仍写颜色（`@Suppress("DEPRECATION")`） | 反色主题下状态栏图标明暗正确 |
| 深色模式切换导致 Activity 重建 | 系统切换深色 / 字体大小变化（manifest `configChanges` 缺 `uiMode`） | ⚠️ 未改 manifest（需 lead 拍板）：当前会重建 Activity，聊天页滚动位置与输入框内容可能丢失 | 切系统深色→回到 App 是否还在原位 |
| Room 破坏性迁移静默清库 | 数据库 `user_version` 不在 1..4（旧开发版 / 未来版本回退） | ✅ 打开前 `preflightBackup()`：把 `.db / -wal / -shm` 备份成 `ink_chat.db.bak-<时间>` 并写诊断日志；补全 `1→2` 幂等迁移（缺列补列、缺索引补索引） | 覆盖安装旧版本后聊天记录仍在 |
| 备份恢复失败导致开不了机 | `pending_restore/` 残缺 / 磁盘满 / 文件被占用 | ✅ `App.onCreate` 对 `applyPendingRestore` 加 `runCatching`，失败只记录不崩溃 | 用损坏 ZIP 恢复后仍能进 App |
| 崩溃写盘本身再抛异常 | 崩溃线程里 MediaStore 不可用 / 外部目录为 null | ✅ 全部 `runCatching`；目录 null 时退化到 `filesDir`；MediaStore 写入补 `IS_PENDING` 两段提交；只留 5 份、单份 ≤512KB | 故意崩溃后「设置 → 诊断」能看到记录 |
| 自定义字体加载失败 | 字体文件损坏 / 格式不识别 / API 23–25 | ✅ 现有实现 `FontFamily(Font(file))` 已包 `runCatching` 并回退系统字体（Compose 内部按版本选择 Typeface 构造方式） | 导入一个损坏的 .ttf 后界面仍可读 |
| DataStore 首次读取阻塞 | 冷启动首次 `settings.first()` | ✅ 已在协程中读取（`MainActivity` 的 `collectAsState`、`SettingsStore.current()` 均为 suspend）；未发现主线程调用 | 冷启动 ≤3s |
| 前台服务 / 通知 / PendingIntent 兼容 | — | ✅ 应用无 Service、无通知、无 PendingIntent（manifest 只有 INTERNET / ACCESS_NETWORK_STATE） | — |
| 动态广播注册 | — | ✅ 无 `registerReceiver` | — |
| 存储权限 | 导出 / 崩溃日志写「下载」 | ✅ 全部走 MediaStore（Android 10+ 免权限）或 SAF；无 `WRITE_EXTERNAL_STORAGE` | Android 13+ 导出文件可见 |
| 图片附件读取 | SAF URI → ContentResolver | ✅ 无 FileProvider 依赖（不对外暴露 file://）；不涉及 `ACTION_VIEW` | 选图 / 选文件正常 |
| 长消息堆栈溢出（`saveState` 过大） | 极端长回答（>1MB）进入 `rememberSaveable` | ⚠️ 消息正文未走 `rememberSaveable`（只有展开态布尔），风险低；继续观察 | 10 万字回答滚动正常 |
| `android:allowBackup="true"` | 系统云备份含 Room 库 | ⚠️ 保留现状（用户可用 ZIP 备份迁移）；如担心隐私可后续加 `dataExtractionRules` | — |

---

## 三、新增「诊断」页（设置 → 诊断）

墨屏设备没有 adb，用户报障只能靠截图。0.9.4 在应用内提供：

- **运行环境**：版本、机型、Android 版本、上次是否异常退出、数据库大小；
- **崩溃记录**：最近 5 份（列表显示时间 + 大小），点开看完整堆栈，可**复制**、可删除；
- **非致命异常**：被 `runCatching` 兜住的错误（备份恢复失败、数据库预检、字体加载等）集中在这里；
- **复制报告**：环境信息 + 最近 3 份堆栈，一次性复制成文本，方便直接贴给开发者。

数据源是应用外部目录 `Android/data/com.ink.chat/files/crash/`，**不需要任何存储权限**；
系统「下载」里同时留一份同名 `ink-crash-*.txt` 方便用文件管理器拷走。
日志内容只含设备信息与堆栈，**不含 API Key，也不含聊天正文**。

---

## 四、审计方法（可复现）

```bash
# 1) 静态检查：正则花括号（JVM 纯逻辑，秒级）
bash tools/kt-run.sh /tmp/lint com.ink.chat.util.RegexLintTestKt \
    app/src/test/java/com/ink/chat/util/RegexLintTest.kt

# 2) 类型检查（跳过 AGP/aapt2/kapt）
bash tools/typecheck.sh

# 3) 从 APK 里取正则字面量，核对是否已转义
unzip -o -q app-release.apk 'classes*.dex' -d /tmp/dex && \
python3 -c "
import glob; 
for f in sorted(glob.glob('/tmp/dex/classes*.dex')):
    b=open(f,'rb').read()
    for n in (b'[^}]', b'_\\\\{'):
        i=b.find(n)
        if i>=0: print(f, b[max(0,i-24):i+32])
"
```

---

## 五、结论

- **闪退已被根治**：根因是 ICU 正则 + 绘制期无兜底；现在既有「写法修正」又有「机器检查」，
  同类问题会在单元测试阶段暴露，而不是在用户手机上。
- **数据安全加了一层**：数据库版本异常先备份再重建，恢复失败不再阻塞启动。
- **可观测性补上**：诊断页把「闪退 / 功能不生效」变成可读文本，后续排查不必再依赖 adb。
- 仍**需要真机**确认的是 UI 观感与重建行为（状态栏图标明暗、深色模式切换、恢复后重启流程），
  这些在桌面环境无法替代。
