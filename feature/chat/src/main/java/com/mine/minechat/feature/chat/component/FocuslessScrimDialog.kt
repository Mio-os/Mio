package com.mine.minechat.feature.chat.component

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties

// 弹窗遮罩浓度（对齐 M3 Dialog 默认 scrim 量级）
private const val ScrimAlpha = 0.32f

// 无抢焦点弹窗壳：focusless Popup + 全屏遮罩 + 居中内容。
// 本版 Compose 的 DialogProperties 已无 decorative（Dialog 窗口必抢焦点、必收键盘），
// 输入态要保住键盘的弹窗统一走本壳：焦点链不断、键盘不收。
// 代价：① 返回键收不到——宿主需自兜「先关弹窗」（BackHandler）；
// ② 外点关闭走遮罩 clickable（Popup 的 onDismissRequest 在 focusless 下不触发）。
@Composable
internal fun FocuslessScrimDialog(
    onDismiss: () -> Unit,
    content: @Composable () -> Unit,
) {
    val scrimColor = MaterialTheme.colorScheme.scrim.copy(alpha = ScrimAlpha)
    Popup(
        alignment = Alignment.Center,
        onDismissRequest = onDismiss,
        properties = PopupProperties(focusable = false),
    ) {
        // 全屏遮罩：点遮罩 = 关；内容层自吞点按（卡片空白处不误关）
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(scrimColor)
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = onDismiss,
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
