package com.mine.mio.core.designsystem.component

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AlertDialogDefaults
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.ModalBottomSheetDefaults
import androidx.compose.material3.ModalBottomSheetProperties
import androidx.compose.material3.SheetState
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.style.LocalMioStyleKit
import com.mine.mio.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.mio.core.designsystem.theme.style.SurfaceSlot
import com.mine.mio.core.designsystem.theme.style.surface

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
    if (!LocalNavForeground.current) return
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

// 公共弹窗表面收口：统一消费 CPU 插槽 SurfaceSlot.DialogSurface（外阴影零裁切，内层 clip 裁切内容）
@Composable
fun AppDialogSurface(
    modifier: Modifier = Modifier,
    shape: Shape? = null,
    content: @Composable () -> Unit,
) {
    val shapes = LocalMioStyleKit.current.shapes
    val resolvedShape = shape ?: shapes.shapeFor(shapes.largeCorner)
    val engine = LocalSurfaceEngine.current
    Box(
        modifier = modifier.surface(engine.surface(SurfaceSlot.DialogSurface, null), resolvedShape),
        propagateMinConstraints = true,
    ) {
        Box(
            modifier = Modifier.clip(resolvedShape),
            propagateMinConstraints = true,
        ) {
            content()
        }
    }
}

// 弹窗内嵌容器统一收口：统一消费 CPU 插槽 SurfaceSlot.DialogInset（纯新拟态呈内凹槽、经典保持 surfaceContainer + 细描边）
@Composable
fun AppDialogInsetSurface(
    modifier: Modifier = Modifier,
    shape: Shape? = null,
    content: @Composable () -> Unit,
) {
    val shapes = LocalMioStyleKit.current.shapes
    val resolvedShape = shape ?: shapes.shapeFor(shapes.mediumCorner)
    val engine = LocalSurfaceEngine.current
    Box(
        modifier = modifier.surface(engine.surface(SurfaceSlot.DialogInset, null), resolvedShape),
        propagateMinConstraints = true,
    ) {
        Box(
            modifier = Modifier.clip(resolvedShape),
            propagateMinConstraints = true,
        ) {
            content()
        }
    }
}

/**
 * 全站标准弹窗原语（替代裸 `AlertDialog`）：
 * 容器底色与圆角自动由 `LocalSurfaceEngine.current.dialogContainerColor` 与 `LocalMioStyleKit.current.shapes` 派生，
 * 严禁各弹窗手写 `surfaceContainerHigh` 或脱离风格包。
 */
@Composable
fun MioAlertDialog(
    onDismissRequest: () -> Unit,
    confirmButton: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    dismissButton: (@Composable () -> Unit)? = null,
    icon: (@Composable () -> Unit)? = null,
    title: (@Composable () -> Unit)? = null,
    text: (@Composable () -> Unit)? = null,
    shape: Shape? = null,
    properties: DialogProperties = DialogProperties(),
) {
    if (!LocalNavForeground.current) return
    val shapes = LocalMioStyleKit.current.shapes
    val resolvedShape = shape ?: shapes.shapeFor(shapes.largeCorner)
    val containerColor = LocalSurfaceEngine.current.dialogContainerColor(AlertDialogDefaults.containerColor)
    AlertDialog(
        onDismissRequest = onDismissRequest,
        confirmButton = confirmButton,
        modifier = modifier,
        dismissButton = dismissButton,
        icon = icon,
        title = title,
        text = text,
        shape = resolvedShape,
        containerColor = containerColor,
        properties = properties,
    )
}

/**
 * 全站标准底部抽屉原语（替代裸 `ModalBottomSheet`）：
 * 容器底色自动从 `LocalSurfaceEngine.current.dialogContainerColor` 派生（纯新拟态锁母板底、液态玻璃锁 OLED 炭灰/纯白实底）。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MioModalBottomSheet(
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier,
    sheetState: SheetState = rememberModalBottomSheetState(),
    shape: Shape = BottomSheetDefaults.ExpandedShape,
    containerColor: Color? = null,
    dragHandle: (@Composable () -> Unit)? = { BottomSheetDefaults.DragHandle() },
    contentWindowInsets: @Composable () -> WindowInsets = { BottomSheetDefaults.windowInsets },
    properties: ModalBottomSheetProperties = ModalBottomSheetDefaults.properties,
    content: @Composable ColumnScope.() -> Unit,
) {
    if (!LocalNavForeground.current) return
    val resolvedColor = containerColor
        ?: LocalSurfaceEngine.current.dialogContainerColor(BottomSheetDefaults.ContainerColor)
    ModalBottomSheet(
        onDismissRequest = onDismissRequest,
        modifier = modifier,
        sheetState = sheetState,
        shape = shape,
        containerColor = resolvedColor,
        dragHandle = dragHandle,
        contentWindowInsets = contentWindowInsets,
        properties = properties,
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
