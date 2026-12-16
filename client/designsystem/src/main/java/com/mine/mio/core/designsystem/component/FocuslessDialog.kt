package com.mine.mio.core.designsystem.component

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import androidx.compose.foundation.layout.imePadding
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.MioTheme

// 弹窗遮罩浓度（对齐 M3 Dialog 默认 scrim 量级）
private const val ScrimAlpha = 0.32f

// 无抢焦点弹窗壳：focusless Popup + 全屏遮罩 + 居中内容（自动随 imePadding 避让软键盘，键盘在场不收不断焦点）。
// 代价：① 返回键收不到——宿主需自兜（BackHandler）；
// ② 外点关闭走遮罩 clickable（dismissOnScrimClick = false 时吞掉外点，强迫点按钮表态）。
@Composable
fun FocuslessScrimDialog(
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

// 公共弹窗表面收口：严格对齐 M3 AlertDialogDefaults.containerColor（surfaceContainerHigh）与 extraLarge 圆角，
// 零 tonalElevation 脏染色，保证所有自定义/无焦点弹窗与标准 AlertDialog 视觉一致。
@Composable
fun AppDialogSurface(
    modifier: Modifier = Modifier,
    shape: Shape = MaterialTheme.shapes.extraLarge,
    content: @Composable () -> Unit,
) {
    Surface(
        modifier = modifier,
        shape = shape,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        content = content,
    )
}

// 弹窗内嵌容器统一收口：比外层 AppDialogSurface（surfaceContainerHigh）柔和低一阶（surfaceContainer）
// 并配极细 outlineVariant 描边，严禁在弹窗内使用 surfaceContainerLowest（暗色下近纯黑会造成视觉割裂）。
private const val DialogInsetBorderAlpha = 0.45f
private val DialogInsetBorderWidth = 1.dp

@Composable
fun AppDialogInsetSurface(
    modifier: Modifier = Modifier,
    shape: Shape = MaterialTheme.shapes.medium,
    content: @Composable () -> Unit,
) {
    Surface(
        modifier = modifier,
        shape = shape,
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(
            width = DialogInsetBorderWidth,
            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = DialogInsetBorderAlpha),
        ),
        content = content,
    )
}

@Preview(showBackground = true)
@Composable
private fun AppDialogSurfacePreview() {
    MioTheme {
        AppDialogSurface(modifier = Modifier.width(280.dp)) {
            Column(modifier = Modifier.padding(Dimens.spacingL)) {
                Text("弹窗标题", style = MaterialTheme.typography.titleMedium)
                Text("标准弹窗内容示例", style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}
