package com.ink.chat.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.ink.chat.domain.model.ModelProvider
import com.ink.chat.ui.components.InkDialog
import com.ink.chat.ui.components.InkInputField
import com.ink.chat.ui.components.inkClickable
import com.ink.chat.ui.components.rememberNoFlingBehavior
import com.ink.chat.ui.theme.Ink
import com.ink.chat.ui.theme.InkType

/**
 * 0.9.7 模型供应商 UI（契约 §6-C）。
 *
 * 纸面语言：无动画 / 无涟漪 / 无彩色 / 直角 1dp 线 / 触区 ≥48dp。
 * 三个对话框都在 [InkDialog] 内自绘行，不引新依赖：
 * ① [ProviderManagerDialog] 供应商列表（当前项反色、内置只读不可删）
 * ② [ProviderEditDialog]   新增 / 编辑 / 内置只读详情 + 拉取模型
 * ③ [ProviderModelDialog]  当前供应商模型列表（空列表给「先拉取模型列表」）
 */

// —— 公共小件 ——

/** 对话框标题（纸面：19sp 半粗，左 16 内边距） */
@Composable
private fun DialogTitle(text: String) {
    Text(
        text = text,
        modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 2.dp),
        fontSize = InkType.Title,
        fontWeight = FontWeight.SemiBold,
        color = Ink.Ink
    )
}

/** 对话框副标题 / 说明（13sp 中灰） */
@Composable
private fun DialogSub(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text,
        modifier = modifier.padding(horizontal = 16.dp),
        fontSize = InkType.Alt,
        color = Ink.InkMid
    )
}

/** 说明小字（13sp 中灰；不占触区） */
@Composable
private fun Hint(text: String) {
    Text(
        text = text,
        modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 2.dp),
        fontSize = InkType.Caption,
        color = Ink.InkMid
    )
}

/** 字段标签（正文前一行小字） */
@Composable
private fun FieldLabel(text: String) {
    Text(
        text = text,
        modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 10.dp, bottom = 4.dp),
        fontSize = InkType.Caption,
        fontWeight = FontWeight.SemiBold,
        color = Ink.InkMid
    )
}

/** 行内进度条文案（拉取 / 保存中；null 时由调用方不渲染） */
@Composable
private fun BusyLine(text: String) {
    Text(
        text = text,
        modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 2.dp),
        fontSize = InkType.Alt,
        fontWeight = FontWeight.SemiBold,
        color = Ink.Ink
    )
}

/** 行内错误文案（仅本地校验用；网络 / 存储结果统一走 InkNotice） */
@Composable
private fun ErrorLine(text: String) {
    Text(
        text = "！" + text,
        modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 2.dp),
        fontSize = InkType.Alt,
        fontWeight = FontWeight.Bold,
        color = Ink.Ink
    )
}

/** 1dp 分割线 */
@Composable
private fun Hairline() {
    Box(Modifier.fillMaxWidth().height(Ink.Hairline).background(Ink.Line))
}

/** 对话框文字按钮（横向 12dp、竖向 48dp 触区；可禁用、可反色） */
@Composable
private fun DialogAction(
    label: String,
    onClick: () -> Unit,
    enabled: Boolean = true,
    color: Color = Ink.Ink,
) {
    Box(
        Modifier
            .height(Ink.Touch)
            .inkClickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 12.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            fontSize = InkType.Alt,
            fontWeight = FontWeight.SemiBold,
            color = if (enabled) color else Ink.Line,
            maxLines = 1
        )
    }
}

/**
 * 对话框内可滚动区域的高度上限：取可用高度的 [fraction]，并夹在 [min]/[max] 之间，
 * 小屏 / 大字号都不会顶穿屏幕。
 */
@Composable
private fun scrollMaxHeight(
    available: Dp,
    fraction: Float,
    min: Dp = 160.dp,
    max: Dp = 360.dp,
): Dp {
    if (!available.value.isFinite()) return max
    val byFraction = available * fraction
    return when {
        byFraction < min -> min
        byFraction > max -> max
        else -> byFraction
    }
}

/** 集成的「Base URL 短显示」：去协议头、去尾斜杠（http 保留以示不安全） */
internal fun shortBaseUrl(raw: String): String {
    val s = raw.trim()
    val body = when {
        s.startsWith("https://", ignoreCase = true) -> s.substring(8)
        s.startsWith("http://", ignoreCase = true) -> return s.removeSuffix("/")
        else -> s
    }
    return body.removeSuffix("/")
}

// —— ① 供应商管理 ——

/**
 * 供应商管理对话框。
 * 列表：内置 DeepSeek 官方 + 自定义；当前项整行反色；点击行 = 切换。
 * 每行右侧「编辑」「删除」；内置只读（可编辑查看，不可删）。
 * 底部：「添加供应商」「拉取模型（当前）」「关闭」。
 */
@Composable
fun ProviderManagerDialog(
    providers: List<ModelProvider>,
    activeId: String,
    busy: String?,
    onSelect: (String) -> Unit,
    onEdit: (ModelProvider) -> Unit,
    onDelete: (ModelProvider) -> Unit,
    onAdd: () -> Unit,
    onRefreshModels: () -> Unit,
    onDismiss: () -> Unit,
) {
    InkDialog(onDismiss = onDismiss) {
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val listMax = scrollMaxHeight(maxHeight, 0.5f, min = 180.dp, max = 340.dp)
            Column(Modifier.fillMaxWidth()) {
                DialogTitle("模型供应商")
                DialogSub("点击一行切换；自定义供应商走 OpenAI 兼容协议。")
                busy?.let { BusyLine(it) }
                Spacer(Modifier.height(6.dp))
                Hairline()

                Column(
                    Modifier
                        .fillMaxWidth()
                        .heightIn(max = listMax)
                        .verticalScroll(rememberScrollState(), flingBehavior = rememberNoFlingBehavior())
                ) {
                    if (providers.isEmpty()) {
                        Text(
                            text = "正在读取供应商…",
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 16.dp),
                            fontSize = InkType.Alt,
                            color = Ink.InkMid
                        )
                    }
                    providers.forEach { p ->
                        ProviderRow(
                            provider = p,
                            active = p.id == activeId,
                            onSelect = { onSelect(p.id) },
                            onEdit = { onEdit(p) },
                            onDelete = { onDelete(p) }
                        )
                        Hairline()
                    }
                }

                Hairline()
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 4.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    DialogAction("添加供应商", onAdd)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        DialogAction("拉取模型", onRefreshModels, enabled = busy == null)
                        DialogAction("关闭", onDismiss)
                    }
                }
            }
        }
    }
}

/** 供应商单行：名称 + Base URL + Key 状态；点击整行切换 */
@Composable
private fun ProviderRow(
    provider: ModelProvider,
    active: Boolean,
    onSelect: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
) {
    val fg = if (active) Ink.Paper else Ink.Ink
    val sub = if (active) Ink.Paper else Ink.InkMid
    Row(
        Modifier
            .fillMaxWidth()
            .background(if (active) Ink.Ink else Ink.Paper)
            .heightIn(min = Ink.Touch),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(
            Modifier
                .weight(1f)
                .inkClickable(onSelect)
                .padding(start = 16.dp, end = 8.dp, top = 8.dp, bottom = 8.dp)
        ) {
            Text(
                text = provider.name + if (active) " · 当前" else "",
                fontSize = InkType.Body,
                fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                color = fg,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = rowSubtitle(provider),
                fontSize = InkType.Caption,
                color = sub,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        DialogAction("编辑", onEdit, color = fg)
        if (!provider.isBuiltin) {
            DialogAction("删除", onDelete, color = fg)
        }
    }
}

/** 行副标题：短地址 · Key 状态 · 模型数 */
private fun rowSubtitle(p: ModelProvider): String {
    val key = if (p.hasKey) "已保存 Key" else "未填 Key"
    val models = if (p.models.isEmpty()) "未拉取模型" else "${p.models.size} 个模型"
    return shortBaseUrl(p.baseUrl) + " · " + key + " · " + models
}

// —— ② 新增 / 编辑 / 内置详情 ——

/**
 * 供应商编辑对话框。
 * - [initial] = null → 新增（名称 / Base URL / API Key / 思考参数）
 * - [initial] 为内置 → 只读详情（名称、地址、Key 状态固定；Key 在「API Key」行改）
 * - 其它 → 编辑；API Key 留空 = 不修改
 * 底部：保存 / 拉取模型 / 删除 / 取消（按模式裁剪）。
 */
@Composable
fun ProviderEditDialog(
    initial: ModelProvider?,
    keyHint: String,
    busy: String?,
    onSave: (id: String?, name: String, baseUrl: String, plainKey: String?, supportsReasoning: Boolean) -> Unit,
    onRefreshModels: (ModelProvider) -> Unit,
    onDelete: (ModelProvider) -> Unit,
    onDismiss: () -> Unit,
) {
    val builtin = initial?.isBuiltin == true
    var name by remember(initial?.id) { mutableStateOf(initial?.name.orEmpty()) }
    var baseUrl by remember(initial?.id) {
        mutableStateOf(initial?.baseUrl ?: "https://")
    }
    var plainKey by remember(initial?.id) { mutableStateOf("") }
    var supportsReasoning by remember(initial?.id) {
        mutableStateOf(initial?.supportsReasoning ?: false)
    }
    var error by remember(initial?.id) { mutableStateOf<String?>(null) }

    InkDialog(onDismiss = onDismiss) {
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val formMax = scrollMaxHeight(maxHeight, 0.55f, min = 200.dp, max = 420.dp)
            Column(Modifier.fillMaxWidth()) {
                DialogTitle(
                    when {
                        builtin -> "供应商详情"
                        initial == null -> "添加供应商"
                        else -> "编辑供应商"
                    }
                )
                DialogSub(
                    if (builtin) "DeepSeek 官方端点固定；API Key 请在「API Key」行修改。"
                    else "自定义供应商需 OpenAI 兼容（/models、/chat/completions）。"
                )
                busy?.let { BusyLine(it) }
                Spacer(Modifier.height(4.dp))
                Hairline()

                Column(
                    Modifier
                        .fillMaxWidth()
                        .heightIn(max = formMax)
                        .verticalScroll(rememberScrollState(), flingBehavior = rememberNoFlingBehavior())
                ) {
                    if (builtin) {
                        InfoLine("名称", initial?.name.orEmpty())
                        InfoLine("Base URL", initial?.baseUrl.orEmpty())
                        InfoLine("API Key", keyHint)
                        InfoLine("思考参数", "开（随思考强度发送）")
                        Hint("内置供应商的参数只读；如需更换 Key，请回到「API Key」行。")
                    } else {
                        FieldLabel("名称")
                        InkInputField(
                            value = name,
                            onValueChange = { name = it },
                            placeholder = "例如：我的中转站",
                            modifier = Modifier.padding(horizontal = 16.dp).fillMaxWidth(),
                            maxHeight = 96.dp
                        )
                        FieldLabel("Base URL")
                        InkInputField(
                            value = baseUrl,
                            onValueChange = { baseUrl = it },
                            placeholder = "https://api.example.com/v1",
                            modifier = Modifier.padding(horizontal = 16.dp).fillMaxWidth(),
                            maxHeight = 96.dp
                        )
                        Hint("填到版本段为止，例如 https://api.example.com/v1；自动补 https、去尾部斜杠。")
                        Hint("http:// 为明文传输，仅建议在可信局域网使用；API Key 会随请求发出。")
                        if (baseUrl.contains("opencode.ai", ignoreCase = true)) {
                            Hint("OpenCode Go 本版自动发送 x-opencode-session；Base URL 可填 https://opencode.ai/zen/go/v1 或 https://opencode.ai/inference/go/openai/v1。")
                            Hint("OpenCode Zen 的 GPT/Claude 模型走独立端点；Chat Completions 下请选 DeepSeek / GLM / Kimi / MiniMax 等模型。")
                        }
                        FieldLabel("API Key")
                        InkInputField(
                            value = plainKey,
                            onValueChange = { plainKey = it },
                            placeholder = if (keyHint.startsWith("已保存")) keyHint else "sk-…",
                            modifier = Modifier.padding(horizontal = 16.dp).fillMaxWidth(),
                            maxHeight = 96.dp
                        )
                        Hint("留空表示不修改已保存的 Key。")

                        Row(
                            Modifier
                                .fillMaxWidth()
                                .heightIn(min = Ink.Touch)
                                .inkClickable { supportsReasoning = !supportsReasoning }
                                .padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "支持思考参数（reasoning_effort）",
                                modifier = Modifier.weight(1f),
                                fontSize = InkType.Body,
                                color = Ink.Ink
                            )
                            Text(
                                text = if (supportsReasoning) "开" else "关",
                                fontSize = InkType.Alt,
                                fontWeight = FontWeight.SemiBold,
                                color = Ink.Ink
                            )
                        }
                        Hint("开启后按「思考强度」发送 reasoning_effort；关闭则不发送该参数。")
                    }

                    error?.let { ErrorLine(it) }
                    Spacer(Modifier.height(8.dp))
                }

                Hairline()
                // 次要操作行：拉取模型 / 删除（内置只读时是 拉取模型 / 关闭）
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 4.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    DialogAction(
                        label = "拉取模型",
                        enabled = busy == null,
                        onClick = {
                            error = null
                            if (initial == null) {
                                error = "先保存供应商，再拉取模型。"
                            } else {
                                onRefreshModels(initial)
                            }
                        }
                    )
                    if (builtin) {
                        DialogAction("关闭", onDismiss)
                    } else if (initial != null) {
                        DialogAction("删除", { onDelete(initial) }, enabled = busy == null)
                    }
                }
                if (!builtin) {
                    // 决定行：取消 / 保存
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 4.dp),
                        horizontalArrangement = Arrangement.End,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        DialogAction("取消", onDismiss)
                        DialogAction(
                            label = "保存",
                            enabled = busy == null,
                            onClick = {
                                val n = name.trim()
                                val url = baseUrl.trim()
                                when {
                                    n.isEmpty() -> error = "名称不能为空。"
                                    ModelProvider.normalizeBaseUrl(url) == null ->
                                        error = "Base URL 无效：需为 http(s) 地址，" +
                                            "例如 https://api.example.com/v1"
                                    else -> {
                                        error = null
                                        onSave(
                                            initial?.id,
                                            n,
                                            url,
                                            plainKey.trim().ifEmpty { null },
                                            supportsReasoning
                                        )
                                    }
                                }
                            }
                        )
                    }
                }
            }
        }
    }
}

/** 只读信息行（内置详情） */
@Composable
private fun InfoLine(label: String, value: String) {
    Column(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 10.dp, bottom = 2.dp)) {
        Text(text = label, fontSize = InkType.Caption, color = Ink.InkMid, fontWeight = FontWeight.SemiBold)
        Text(
            text = value,
            fontSize = InkType.Body,
            color = Ink.Ink,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )
    }
}

// —— ③ 模型选择（按当前供应商）——

/**
 * 当前供应商的模型列表。空列表 → 「先拉取模型列表」+ 拉取按钮；
 * 有列表 → 点击即选中（当前项反色）。
 */
@Composable
fun ProviderModelDialog(
    providerName: String,
    models: List<String>,
    selected: String,
    busy: String?,
    onPick: (String) -> Unit,
    onRefresh: () -> Unit,
    onDismiss: () -> Unit,
) {
    InkDialog(onDismiss = onDismiss) {
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val listMax = scrollMaxHeight(maxHeight, 0.5f, min = 180.dp, max = 360.dp)
            Column(Modifier.fillMaxWidth()) {
                DialogTitle("模型")
                DialogSub(
                    if (models.isEmpty()) providerName
                    else providerName + " · 共 " + models.size + " 个"
                )
                busy?.let { BusyLine(it) }
                Spacer(Modifier.height(6.dp))
                Hairline()

                if (models.isEmpty()) {
                    Text(
                        text = "先拉取模型列表。",
                        modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 2.dp),
                        fontSize = InkType.Body,
                        color = Ink.InkMid
                    )
                    Hint("点下方「拉取模型」按当前供应商拉取；失败不影响已选模型。")
                } else {
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .heightIn(max = listMax)
                            .verticalScroll(rememberScrollState(), flingBehavior = rememberNoFlingBehavior())
                    ) {
                        models.forEach { m ->
                            val picked = m == selected
                            Box(
                                Modifier
                                    .fillMaxWidth()
                                    .inkClickable { onPick(m) }
                                    .background(if (picked) Ink.Ink else Ink.Paper)
                                    .padding(horizontal = 16.dp, vertical = 14.dp)
                            ) {
                                Text(
                                    text = m,
                                    fontSize = InkType.Body,
                                    color = if (picked) Ink.Paper else Ink.Ink,
                                    fontWeight = if (picked) FontWeight.SemiBold else FontWeight.Normal,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }

                Hairline()
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 4.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    DialogAction("拉取模型", onRefresh, enabled = busy == null)
                    DialogAction("关闭", onDismiss)
                }
            }
        }
    }
}
