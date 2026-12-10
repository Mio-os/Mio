package com.mine.mio.feature.chat.component

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties

// 弹窗遮罩浓度（对齐 M3 Dialog 默认 scrim 量级）
private const val ScrimAlpha = 0.32f

// 无抢焦点弹窗壳：focusless Popup + 全屏遮罩 + 居中内容（自动随 imePadding 避让软键盘，键盘在场不收不断焦点）。
// 代价：① 返回键收不到——宿主需自兜（BackHandler）；
// ② 外点关闭走遮罩 clickable（dismissOnScrimClick = false 时吞掉外点，强迫点按钮表态）。
@Composable
internal fun FocuslessScrimDialog(
    onDismiss: () -> Unit,
    dismissOnScrimClick: Boolean = true,
    content: @Composable () -> Unit,
) {
    val scrimColor = MaterialTheme.colorScheme.scrim.copy(alpha = ScrimAlpha)
    Popup(
        alignment = Alignment.Center,
        onDismissRequest = if (dismissOnScrimClick) onDismiss else ({}),
        properties = PopupProperties(focusable = false),
    ) {
        // 全屏遮罩：带 imePadding 让居中卡片自动落于键盘上方可视区正中；内容层自吞点按
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(scrimColor)
                .imePadding()
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = { if (dismissOnScrimClick) onDismiss() },
                ),
            contentAlignment = Alignment.Center,
        ) {
            Box(
                modifier = Modifier.clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = {},
                ),
            ) {
                content()
            }
        }
    }
}
