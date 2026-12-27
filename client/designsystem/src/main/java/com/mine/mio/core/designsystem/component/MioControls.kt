package com.mine.mio.core.designsystem.component

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.RowScope
import androidx.compose.material3.ButtonColors
import androidx.compose.material3.ButtonDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.theme.style.LocalMioStyleKit

internal val SwitchTrackWidth = 48.dp
internal val SwitchTrackHeight = 28.dp
internal val ControlIosShadowRadius = 3.dp
internal val ControlIosShadowOffsetY = 1.dp
internal val ControlLedDotSize = 5.dp
internal const val DisabledControlAlpha = 0.45f
internal const val IosThumbShadowAlpha = 0.22f
internal const val IosTrackUncheckedAlpha = 0.20f

/** 全站标准开关原语，委托当前 [LocalMioStyleKit] 的 `controlRenderer` 渲染。 */
@Composable
fun MioSwitch(
    checked: Boolean,
    onCheckedChange: ((Boolean) -> Unit)?,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    LocalMioStyleKit.current.controlRenderer.Switch(
        checked = checked,
        onCheckedChange = onCheckedChange,
        modifier = modifier,
        enabled = enabled,
    )
}

/** 全站标准主按钮原语，委托当前 [LocalMioStyleKit] 的 `controlRenderer` 渲染。 */
@Composable
fun MioButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    shape: Shape? = null,
    colors: ButtonColors? = null,
    contentPadding: PaddingValues = ButtonDefaults.ContentPadding,
    content: @Composable RowScope.() -> Unit,
) {
    LocalMioStyleKit.current.controlRenderer.Button(
        onClick = onClick,
        modifier = modifier,
        enabled = enabled,
        shape = shape,
        colors = colors,
        contentPadding = contentPadding,
        content = content,
    )
}

/** 全站标准次级色调按钮原语，委托当前 [LocalMioStyleKit] 的 `controlRenderer` 渲染。 */
@Composable
fun MioTonalButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    shape: Shape? = null,
    colors: ButtonColors? = null,
    contentPadding: PaddingValues = ButtonDefaults.ContentPadding,
    content: @Composable RowScope.() -> Unit,
) {
    LocalMioStyleKit.current.controlRenderer.TonalButton(
        onClick = onClick,
        modifier = modifier,
        enabled = enabled,
        shape = shape,
        colors = colors,
        contentPadding = contentPadding,
        content = content,
    )
}

/** 全站标准描边按钮原语，委托当前 [LocalMioStyleKit] 的 `controlRenderer` 渲染。 */
@Composable
fun MioOutlinedButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    shape: Shape? = null,
    colors: ButtonColors? = null,
    border: BorderStroke? = null,
    contentPadding: PaddingValues = ButtonDefaults.ContentPadding,
    content: @Composable RowScope.() -> Unit,
) {
    LocalMioStyleKit.current.controlRenderer.OutlinedButton(
        onClick = onClick,
        modifier = modifier,
        enabled = enabled,
        shape = shape,
        colors = colors,
        border = border,
        contentPadding = contentPadding,
        content = content,
    )
}

/** 全站标准圆形加载指示器插槽，委托当前 [LocalMioStyleKit] 的 `controlRenderer` 渲染。 */
@Composable
fun MioLoadingIndicator(
    modifier: Modifier = Modifier,
    size: Dp,
    strokeWidth: Dp,
    color: Color = Color.Unspecified,
) {
    LocalMioStyleKit.current.controlRenderer.LoadingIndicator(
        modifier = modifier,
        size = size,
        strokeWidth = strokeWidth,
        color = color,
    )
}

/** 全站标准线性进度指示器插槽，委托当前 [LocalMioStyleKit] 的 `controlRenderer` 渲染。 */
@Composable
fun MioLinearProgressIndicator(
    progress: (() -> Float)? = null,
    modifier: Modifier = Modifier,
    color: Color = Color.Unspecified,
    trackColor: Color = Color.Unspecified,
) {
    LocalMioStyleKit.current.controlRenderer.LinearProgressIndicator(
        progress = progress,
        modifier = modifier,
        color = color,
        trackColor = trackColor,
    )
}
