package com.ink.chat.ui.study

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.ink.chat.domain.model.StudyMode
import com.ink.chat.ui.components.InkDialog
import com.ink.chat.ui.components.InkDialogTextButton
import com.ink.chat.ui.components.inkClickable
import com.ink.chat.ui.theme.Ink
import com.ink.chat.ui.theme.InkType
import com.ink.chat.ui.theme.inkLh

/**
 * 学习模式选择面板（M6.0）。
 *
 * 一个入口收拢全部学习能力：
 * - 上半部分：场景（自由 / 引导 / 讲解 / 出题 / 重练 / 精读），选中项反色；
 * - 下半部分：错题本入口（带待复习数量）。
 * 每个场景带一句说明，避免用户在选择时靠猜。
 */
@Composable
fun StudyModeDialog(
    current: StudyMode,
    wrongBookCount: Int,
    onPick: (StudyMode) -> Unit,
    onOpenWrongBook: () -> Unit,
    onDismiss: () -> Unit,
) {
    InkDialog(onDismiss = onDismiss) {
        Text(
            text = "学习模式",
            modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 2.dp),
            fontSize = InkType.Title,
            fontWeight = FontWeight.SemiBold,
            color = Ink.Ink,
        )
        Text(
            text = "选一个场景，之后的每条消息都会带上对应的引导提示词。",
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
            fontSize = InkType.Caption,
            lineHeight = inkLh(20f),
            color = Ink.InkMid,
        )
        Column(
            Modifier
                .heightIn(max = 380.dp)
                .verticalScroll(rememberScrollState())
        ) {
            StudyMode.entries.forEach { mode ->
                val selected = mode == current
                Column(
                    Modifier
                        .fillMaxWidth()
                        .inkClickable { onPick(mode) }
                        .background(if (selected) Ink.Ink else Ink.Paper)
                        .padding(horizontal = 16.dp, vertical = 10.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = mode.label,
                            fontSize = InkType.Body,
                            fontWeight = FontWeight.SemiBold,
                            color = if (selected) Ink.Paper else Ink.Ink,
                        )
                        if (selected) {
                            Text(" · 使用中", fontSize = InkType.Caption, color = Ink.Paper)
                        }
                    }
                    Text(
                        text = mode.desc,
                        fontSize = InkType.Caption,
                        lineHeight = inkLh(20f),
                        color = if (selected) Ink.Paper else Ink.InkMid,
                    )
                }
            }
        }
        Box(Modifier.fillMaxWidth().height(Ink.Hairline).background(Ink.Line))
        Row(
            Modifier
                .fillMaxWidth()
                .inkClickable { onOpenWrongBook() }
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "错题本",
                modifier = Modifier.weight(1f),
                fontSize = InkType.Body,
                fontWeight = FontWeight.SemiBold,
                color = Ink.Ink,
            )
            Text(
                text = if (wrongBookCount > 0) "待复习 $wrongBookCount 题 ›" else "还没有错题 ›",
                fontSize = InkType.Alt,
                color = Ink.InkMid,
            )
        }
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 8.dp),
            horizontalArrangement = Arrangement.End
        ) {
            InkDialogTextButton("关闭", onDismiss)
        }
        Spacer(Modifier.height(2.dp))
    }
}
