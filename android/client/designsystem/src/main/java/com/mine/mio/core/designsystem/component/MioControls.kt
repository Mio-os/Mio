package com.mine.mio.core.designsystem.component

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.RowScope
import androidx.compose.material3.ButtonColors
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.IconButtonColors
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.theme.style.LocalMioStyleKit

val SwitchTrackWidth = 48.dp
val SwitchTrackHeight = 28.dp
val ControlIosShadowRadius = 3.dp
val ControlIosShadowOffsetY = 1.dp
val ControlLedDotSize = 5.dp
const val DisabledControlAlpha = 0.45f
const val IosThumbShadowAlpha = 0.22f
const val IosTrackUncheckedAlpha = 0.20f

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

/** 全站标准文本按钮原语，委托当前 [LocalMioStyleKit] 的 `controlRenderer` 渲染。 */
@Composable
fun MioTextButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    shape: Shape? = null,
    colors: ButtonColors? = null,
    contentPadding: PaddingValues = ButtonDefaults.TextButtonContentPadding,
    content: @Composable RowScope.() -> Unit,
) {
    LocalMioStyleKit.current.controlRenderer.TextButton(
        onClick = onClick,
        modifier = modifier,
        enabled = enabled,
        shape = shape,
        colors = colors,
        contentPadding = contentPadding,
        content = content,
    )
}

/** 全站标准图标按钮原语，委托当前 [LocalMioStyleKit] 的 `controlRenderer` 渲染。 */
@Composable
fun MioIconButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    colors: IconButtonColors? = null,
    content: @Composable () -> Unit,
) {
    LocalMioStyleKit.current.controlRenderer.IconButton(
        onClick = onClick,
        modifier = modifier,
        enabled = enabled,
        colors = colors,
        content = content,
    )
}

/** 全站标准实底动作图标按钮原语，委托当前 [LocalMioStyleKit] 的 `controlRenderer` 渲染。 */
@Composable
fun MioFilledIconButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    active: Boolean = enabled,
    shape: Shape? = null,
    colors: IconButtonColors? = null,
    content: @Composable () -> Unit,
) {
    LocalMioStyleKit.current.controlRenderer.FilledIconButton(
        onClick = onClick,
        modifier = modifier,
        enabled = enabled,
        active = active,
        shape = shape,
        colors = colors,
        content = content,
    )
}

/** 全站标准色调填充图标按钮原语，委托当前 [LocalMioStyleKit] 的 `controlRenderer` 渲染。 */
@Composable
fun MioFilledTonalIconButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    shape: Shape? = null,
    colors: IconButtonColors? = null,
    interactionSource: MutableInteractionSource? = null,
    content: @Composable () -> Unit,
) {
    LocalMioStyleKit.current.controlRenderer.FilledTonalIconButton(
        onClick = onClick,
        modifier = modifier,
        enabled = enabled,
        shape = shape,
        colors = colors,
        interactionSource = interactionSource,
        content = content,
    )
}

/** 全站标准描边图标按钮原语，委托当前 [LocalMioStyleKit] 的 `controlRenderer` 渲染。 */
@Composable
fun MioOutlinedIconButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    shape: Shape? = null,
    colors: IconButtonColors? = null,
    border: BorderStroke? = null,
    interactionSource: MutableInteractionSource? = null,
    content: @Composable () -> Unit,
) {
    LocalMioStyleKit.current.controlRenderer.OutlinedIconButton(
        onClick = onClick,
        modifier = modifier,
        enabled = enabled,
        shape = shape,
        colors = colors,
        border = border,
        interactionSource = interactionSource,
        content = content,
    )
}

/** 全站标准分隔线原语，委托当前 [LocalMioStyleKit] 的 `controlRenderer` 渲染。 */
@Composable
fun MioDivider(
    modifier: Modifier = Modifier,
    thickness: Dp = Dp.Unspecified,
    color: Color = Color.Unspecified,
) {
    LocalMioStyleKit.current.controlRenderer.Divider(
        modifier = modifier,
        thickness = thickness,
        color = color,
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

/** 全站标准环形进度指示器原语，委托当前 [LocalMioStyleKit] 的 `controlRenderer` 渲染。 */
@Composable
fun MioCircularProgressIndicator(
    progress: (() -> Float)? = null,
    modifier: Modifier = Modifier,
    color: Color = Color.Unspecified,
    strokeWidth: Dp = Dp.Unspecified,
    trackColor: Color = Color.Unspecified,
) {
    LocalMioStyleKit.current.controlRenderer.CircularProgressIndicator(
        progress = progress,
        modifier = modifier,
        color = color,
        strokeWidth = strokeWidth,
        trackColor = trackColor,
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

/** 全站标准状态指示点原语（由风格包按需渲染硬件 LED 指示灯，默认风格不绘制）。 */
@Composable
fun MioAccentIndicator(
    color: Color = Color.Unspecified,
    modifier: Modifier = Modifier,
) {
    LocalMioStyleKit.current.controlRenderer.AccentIndicator(
        color = color,
        modifier = modifier,
    )
}
