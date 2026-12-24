package com.mine.mio.core.designsystem.component

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonColors
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.LocalMinimumInteractiveComponentSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.material3.Switch
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.dropShadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.shadow.Shadow
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.style.ControlSkin
import com.mine.mio.core.designsystem.theme.style.LocalMioStyleKit
import com.mine.mio.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.mio.core.designsystem.theme.style.SurfaceSlot
import com.mine.mio.core.designsystem.theme.style.surface

private val SwitchTrackWidth = 48.dp
private val SwitchTrackHeight = 28.dp
private val SwitchTrackPad = 4.dp
private val SwitchThumbSize = 20.dp
private val SwitchIosPad = 2.dp
private val SwitchIosThumbSize = 24.dp
internal val ControlIosShadowRadius = 3.dp
internal val ControlIosShadowOffsetY = 1.dp
internal val ControlLedDotSize = 5.dp
private val ButtonMinHeight = 40.dp
private val ButtonPadH = 18.dp
private val ButtonPadV = 9.dp
internal const val DisabledControlAlpha = 0.45f
private const val LedOffAlpha = 0.34f
internal const val IosThumbShadowAlpha = 0.22f
internal const val IosTrackUncheckedAlpha = 0.20f

/**
 * 全站标准开关原语（主板唯一插槽，零具体风格名分支）：
 * - `ControlSkin.Material`：标准 Material 3 `Switch`；
 * - `ControlSkin.TactileMonolith`：内凹母板导轨 + 外凸母板圆珠 + 中心 5dp LED 指示灯；
 * - `ControlSkin.LiquidCrystal`：Apple HIG 48×28 紧凑导轨 + 柔和阴影纯白圆珠。
 */
@Composable
fun MioSwitch(
    checked: Boolean,
    onCheckedChange: ((Boolean) -> Unit)?,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val controlTheme = LocalMioStyleKit.current.controlTheme
    val engine = LocalSurfaceEngine.current
    when (controlTheme.skin) {
        ControlSkin.Material -> {
            Switch(
                checked = checked,
                onCheckedChange = onCheckedChange,
                modifier = modifier,
                enabled = enabled,
                colors = editorSwitchColors(),
            )
        }
        ControlSkin.TactileMonolith -> {
            val travel = SwitchTrackWidth - SwitchTrackPad * 2 - SwitchThumbSize
            val thumbOffset by animateDpAsState(
                targetValue = if (checked) travel else 0.dp,
                label = "MioMonolithSwitchThumb",
            )
            val trackStyle = engine.surface(SurfaceSlot.ControlInset, null)
            val thumbStyle = engine.surface(SurfaceSlot.ControlRaised, null)
            val interactionSource = remember { MutableInteractionSource() }
            val minTouch = LocalMinimumInteractiveComponentSize.current
            val toggleMod = if (onCheckedChange != null) {
                val minSizeMod = if (minTouch != Dp.Unspecified && minTouch > 0.dp) {
                    Modifier.defaultMinSize(minWidth = minTouch, minHeight = minTouch)
                } else {
                    Modifier
                }
                Modifier
                    .toggleable(
                        value = checked,
                        interactionSource = interactionSource,
                        indication = null,
                        enabled = enabled,
                        role = Role.Switch,
                        onValueChange = onCheckedChange,
                    )
                    .then(minSizeMod)
            } else {
                Modifier
            }
            Box(
                modifier = modifier
                    .alpha(if (enabled) 1f else DisabledControlAlpha)
                    .then(toggleMod),
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    modifier = Modifier
                        .size(width = SwitchTrackWidth, height = SwitchTrackHeight)
                        .surface(trackStyle, CircleShape),
                    contentAlignment = Alignment.CenterStart,
                ) {
                    Box(
                        modifier = Modifier
                            .matchParentSize()
                            .clip(CircleShape)
                            .indication(interactionSource, LocalIndication.current),
                    )
                    Box(
                        modifier = Modifier
                            .padding(SwitchTrackPad)
                            .offset(x = thumbOffset)
                            .size(SwitchThumbSize)
                            .surface(thumbStyle, CircleShape),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (controlTheme.accentIndicatorDot) {
                            Box(
                                modifier = Modifier
                                    .size(ControlLedDotSize)
                                    .clip(CircleShape)
                                    .background(
                                        if (checked) {
                                            MaterialTheme.colorScheme.primary
                                        } else {
                                            MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = LedOffAlpha)
                                        },
                                    ),
                            )
                        }
                    }
                }
            }
        }
        ControlSkin.LiquidCrystal -> {
            val travel = SwitchTrackWidth - SwitchIosPad * 2 - SwitchIosThumbSize
            val thumbOffset by animateDpAsState(
                targetValue = if (checked) travel else 0.dp,
                label = "MioLiquidSwitchThumb",
            )
            val trackColor = if (checked) {
                MaterialTheme.colorScheme.primary
            } else {
                MaterialTheme.colorScheme.onSurface.copy(alpha = IosTrackUncheckedAlpha)
            }
            val interactionSource = remember { MutableInteractionSource() }
            val minTouch = LocalMinimumInteractiveComponentSize.current
            val toggleMod = if (onCheckedChange != null) {
                val minSizeMod = if (minTouch != Dp.Unspecified && minTouch > 0.dp) {
                    Modifier.defaultMinSize(minWidth = minTouch, minHeight = minTouch)
                } else {
                    Modifier
                }
                Modifier
                    .toggleable(
                        value = checked,
                        interactionSource = interactionSource,
                        indication = null,
                        enabled = enabled,
                        role = Role.Switch,
                        onValueChange = onCheckedChange,
                    )
                    .then(minSizeMod)
            } else {
                Modifier
            }
            Box(
                modifier = modifier
                    .alpha(if (enabled) 1f else DisabledControlAlpha)
                    .then(toggleMod),
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    modifier = Modifier
                        .size(width = SwitchTrackWidth, height = SwitchTrackHeight)
                        .clip(CircleShape)
                        .background(trackColor)
                        .indication(interactionSource, LocalIndication.current)
                        .padding(SwitchIosPad),
                    contentAlignment = Alignment.CenterStart,
                ) {
                    Box(
                        modifier = Modifier
                            .offset(x = thumbOffset)
                            .size(SwitchIosThumbSize)
                            .dropShadow(
                                shape = CircleShape,
                                shadow = Shadow(
                                    radius = ControlIosShadowRadius,
                                    color = Color.Black.copy(alpha = IosThumbShadowAlpha),
                                    offset = DpOffset(0.dp, ControlIosShadowOffsetY),
                                ),
                            )
                            .background(Color.White, CircleShape),
                    )
                }
            }
        }
    }
}

/**
 * 全站标准主按钮原语（替代裸 M3 `Button`）：
 * - `Material`：标准 M3 `Button`；
 * - `TactileMonolith`：方案 A 同色外凸按压翻内凹 + 5dp LED 指示点 + 主色墨水；
 * - `LiquidCrystal`：G2 超椭圆高对比主色实心钮。
 */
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
    val kit = LocalMioStyleKit.current
    val resolvedShape = shape ?: kit.shapes.shapeFor(kit.shapes.mediumCorner)
    when (kit.controlTheme.skin) {
        ControlSkin.Material -> {
            Button(
                onClick = onClick,
                modifier = modifier,
                enabled = enabled,
                shape = shape ?: ButtonDefaults.shape,
                colors = colors ?: ButtonDefaults.buttonColors(),
                contentPadding = contentPadding,
                content = content,
            )
        }
        ControlSkin.TactileMonolith -> {
            TactileSocketButton(
                onClick = onClick,
                modifier = modifier,
                enabled = enabled,
                shape = resolvedShape,
                contentPadding = contentPadding,
                contentColor = MaterialTheme.colorScheme.primary,
                showAccentDot = kit.controlTheme.accentIndicatorDot,
                pressFlipsToInset = kit.controlTheme.pressFlipsToInset,
                content = content,
            )
        }
        ControlSkin.LiquidCrystal -> {
            Button(
                onClick = onClick,
                modifier = modifier,
                enabled = enabled,
                shape = resolvedShape,
                colors = colors ?: ButtonDefaults.buttonColors(),
                contentPadding = contentPadding,
                content = content,
            )
        }
    }
}

/** 全站标准次级色调按钮原语（替代裸 M3 `FilledTonalButton`）。 */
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
    val kit = LocalMioStyleKit.current
    val resolvedShape = shape ?: kit.shapes.shapeFor(kit.shapes.mediumCorner)
    when (kit.controlTheme.skin) {
        ControlSkin.Material -> {
            FilledTonalButton(
                onClick = onClick,
                modifier = modifier,
                enabled = enabled,
                shape = shape ?: ButtonDefaults.filledTonalShape,
                colors = colors ?: ButtonDefaults.filledTonalButtonColors(),
                contentPadding = contentPadding,
                content = content,
            )
        }
        ControlSkin.TactileMonolith -> {
            TactileSocketButton(
                onClick = onClick,
                modifier = modifier,
                enabled = enabled,
                shape = resolvedShape,
                contentPadding = contentPadding,
                contentColor = MaterialTheme.colorScheme.onSurface,
                showAccentDot = false,
                pressFlipsToInset = kit.controlTheme.pressFlipsToInset,
                content = content,
            )
        }
        ControlSkin.LiquidCrystal -> {
            val engine = LocalSurfaceEngine.current
            val containerColor = engine.cardContainerColor(MaterialTheme.colorScheme.surfaceBright)
            val borderColor = engine.dividerColor(MaterialTheme.colorScheme.outlineVariant)
            FilledTonalButton(
                onClick = onClick,
                modifier = modifier,
                enabled = enabled,
                shape = resolvedShape,
                colors = colors ?: ButtonDefaults.filledTonalButtonColors(
                    containerColor = containerColor,
                    contentColor = MaterialTheme.colorScheme.onSurface,
                ),
                border = BorderStroke(kit.borders.hairline, borderColor),
                contentPadding = contentPadding,
                content = content,
            )
        }
    }
}

/** 全站标准描边按钮原语（替代裸 M3 `OutlinedButton`）。 */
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
    val kit = LocalMioStyleKit.current
    val resolvedShape = shape ?: kit.shapes.shapeFor(kit.shapes.mediumCorner)
    when (kit.controlTheme.skin) {
        ControlSkin.Material -> {
            OutlinedButton(
                onClick = onClick,
                modifier = modifier,
                enabled = enabled,
                shape = shape ?: ButtonDefaults.outlinedShape,
                colors = colors ?: ButtonDefaults.outlinedButtonColors(),
                border = border ?: ButtonDefaults.outlinedButtonBorder(enabled),
                contentPadding = contentPadding,
                content = content,
            )
        }
        ControlSkin.TactileMonolith -> {
            TactileSocketButton(
                onClick = onClick,
                modifier = modifier,
                enabled = enabled,
                shape = resolvedShape,
                contentPadding = contentPadding,
                contentColor = MaterialTheme.colorScheme.onSurface,
                showAccentDot = false,
                pressFlipsToInset = kit.controlTheme.pressFlipsToInset,
                content = content,
            )
        }
        ControlSkin.LiquidCrystal -> {
            val engine = LocalSurfaceEngine.current
            val containerColor = engine.cardContainerColor(MaterialTheme.colorScheme.surfaceBright)
            val borderColor = engine.dividerColor(MaterialTheme.colorScheme.outlineVariant)
            OutlinedButton(
                onClick = onClick,
                modifier = modifier,
                enabled = enabled,
                shape = resolvedShape,
                colors = colors ?: ButtonDefaults.outlinedButtonColors(
                    containerColor = containerColor,
                    contentColor = MaterialTheme.colorScheme.onSurface,
                ),
                border = border ?: BorderStroke(kit.borders.hairline, borderColor),
                contentPadding = contentPadding,
                content = content,
            )
        }
    }
}

@Composable
private fun TactileSocketButton(
    onClick: () -> Unit,
    modifier: Modifier,
    enabled: Boolean,
    shape: Shape,
    contentPadding: PaddingValues,
    contentColor: Color,
    showAccentDot: Boolean,
    pressFlipsToInset: Boolean,
    content: @Composable RowScope.() -> Unit,
) {
    val engine = LocalSurfaceEngine.current
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val slot = if (pressed && enabled && pressFlipsToInset) SurfaceSlot.ControlInset else SurfaceSlot.ControlRaised
    val surfaceStyle = engine.surface(slot, null)
    val effectivePadding = if (contentPadding == ButtonDefaults.ContentPadding) {
        PaddingValues(horizontal = ButtonPadH, vertical = ButtonPadV)
    } else {
        contentPadding
    }
    Box(
        modifier = modifier
            .alpha(if (enabled) 1f else DisabledControlAlpha)
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                enabled = enabled,
                role = Role.Button,
                onClick = onClick,
            )
            .minimumInteractiveComponentSize(),
        contentAlignment = Alignment.Center,
        propagateMinConstraints = true,
    ) {
        Box(
            modifier = Modifier
                .defaultMinSize(minHeight = ButtonMinHeight)
                .surface(surfaceStyle, shape),
            contentAlignment = Alignment.Center,
            propagateMinConstraints = true,
        ) {
            Row(
                modifier = Modifier
                    .clip(shape)
                    .indication(interactionSource, LocalIndication.current)
                    .padding(effectivePadding),
                horizontalArrangement = Arrangement.spacedBy(Dimens.spacingS, Alignment.CenterHorizontally),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (showAccentDot) {
                    Box(
                        modifier = Modifier
                            .size(ControlLedDotSize)
                            .clip(CircleShape)
                            .background(contentColor),
                    )
                }
                CompositionLocalProvider(LocalContentColor provides contentColor) {
                    ProvideTextStyle(MaterialTheme.typography.labelLarge) {
                        content()
                    }
                }
            }
        }
    }
}
