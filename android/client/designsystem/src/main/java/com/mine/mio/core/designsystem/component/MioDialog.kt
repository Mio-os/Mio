package com.mine.mio.core.designsystem.component

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.mine.mio.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.mio.core.designsystem.theme.style.SurfaceShadowLayer
import com.mine.mio.core.designsystem.theme.style.SurfaceSlot
import com.mine.mio.core.designsystem.theme.style.mioShapes

private val DialogMaxShadowRoom = 16.dp

/**
 * 全站标准窗口弹窗薄封装（替代裸 Compose `Dialog`）：
 * 最外层强制内置 `if (!LocalNavForeground.current) return` 守卫，防止非栈顶/切后台页面残留独立窗口泄漏。
 */
@Composable
fun MioDialog(
    onDismissRequest: () -> Unit,
    properties: DialogProperties = DialogProperties(),
    content: @Composable () -> Unit,
) {
    if (!LocalNavForeground.current) return
    Dialog(
        onDismissRequest = onDismissRequest,
        properties = properties,
        content = content,
    )
}

/**
 * 带标准 `SurfaceSlot.DialogSurface` 与 `MaterialTheme.mioShapes.overlay` 外壳的快捷弹窗容器：
 * 内置 `LocalNavForeground` 守卫与外阴影安全留白（防硬偏移/柔光阴影被窗口边界裁切）。
 */
@Composable
fun MioSurfaceDialog(
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier,
    shape: Shape? = null,
    properties: DialogProperties = DialogProperties(usePlatformDefaultWidth = false),
    content: @Composable () -> Unit,
) {
    if (!LocalNavForeground.current) return
    val resolvedShape = shape ?: MaterialTheme.mioShapes.overlay
    val surfaceStyle = LocalSurfaceEngine.current.surface(SurfaceSlot.DialogSurface, null)
    val shadowPad = computeDialogOuterShadowPadding(surfaceStyle.outerShadows)
    MioDialog(
        onDismissRequest = onDismissRequest,
        properties = properties,
    ) {
        Box(modifier = Modifier.padding(shadowPad)) {
            AppDialogSurface(
                modifier = modifier,
                shape = resolvedShape,
                content = content,
            )
        }
    }
}

internal fun computeDialogOuterShadowPadding(layers: List<SurfaceShadowLayer>): PaddingValues {
    if (layers.isEmpty()) return PaddingValues(0.dp)
    var start = 0.dp
    var top = 0.dp
    var end = 0.dp
    var bottom = 0.dp
    for (layer in layers) {
        if (layer.color.alpha <= 0f) continue
        val reach = (layer.radius + layer.spread).coerceAtLeast(0.dp)
        start = maxOf(start, (reach - layer.offsetX).coerceAtLeast(0.dp))
        top = maxOf(top, (reach - layer.offsetY).coerceAtLeast(0.dp))
        end = maxOf(end, (reach + layer.offsetX).coerceAtLeast(0.dp))
        bottom = maxOf(bottom, (reach + layer.offsetY).coerceAtLeast(0.dp))
    }
    return PaddingValues(
        start = start.coerceAtMost(DialogMaxShadowRoom),
        top = top.coerceAtMost(DialogMaxShadowRoom),
        end = end.coerceAtMost(DialogMaxShadowRoom),
        bottom = bottom.coerceAtMost(DialogMaxShadowRoom),
    )
}
