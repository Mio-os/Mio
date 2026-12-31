package com.mine.mio.core.designsystem.theme.style.packs.neumorphism

import com.mine.mio.core.designsystem.theme.styleColors
import androidx.compose.animation.core.VisibilityThreshold
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.component.ControlLedDotSize
import com.mine.mio.core.designsystem.component.DisabledControlAlpha
import com.mine.mio.core.designsystem.component.SwitchTrackHeight
import com.mine.mio.core.designsystem.component.SwitchTrackWidth
import com.mine.mio.core.designsystem.icon.LocalMioIconPack
import com.mine.mio.core.designsystem.icon.MioIconKey
import com.mine.mio.core.designsystem.theme.mioBaselines
import com.mine.mio.core.designsystem.theme.mioSpacing
import com.mine.mio.core.designsystem.theme.style.LocalMioStyleKit
import com.mine.mio.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.mio.core.designsystem.theme.style.SurfaceSlot
import com.mine.mio.core.designsystem.theme.style.mioSpring
import com.mine.mio.core.designsystem.theme.style.surface
import com.mine.mio.core.designsystem.theme.textColors

private val TactileButtonMinHeight = 40.dp
private val TactileButtonPadH = 18.dp
private val TactileButtonPadV = 9.dp
private val TactileCheckBoxSize = 22.dp
private val TactileCheckIconSize = 14.dp
private val TactileRadioOuterSize = 22.dp
private val TactileRadioInnerSize = 10.dp
private val TactileSwitchTrackPad = 4.dp
private val TactileSwitchThumbSize = 20.dp
private const val TactileLedOffAlpha = 0.34f

@Composable
internal fun TactileSwitch(
    checked: Boolean,
    onCheckedChange: ((Boolean) -> Unit)?,
    modifier: Modifier,
    enabled: Boolean,
) {
    val engine = LocalSurfaceEngine.current
    val travel = SwitchTrackWidth - TactileSwitchTrackPad * 2 - TactileSwitchThumbSize
    val thumbOffset by animateDpAsState(
        targetValue = if (checked) travel else 0.dp,
        animationSpec = mioSpring(visibilityThreshold = Dp.VisibilityThreshold),
        label = "MioMonolithSwitchThumb",
    )
    val trackStyle = engine.surface(SurfaceSlot.ControlInset, null)
    val thumbStyle = engine.surface(SurfaceSlot.ControlRaised, null)
    val toggleMod = if (onCheckedChange != null) {
        Modifier.toggleable(
            value = checked,
            enabled = enabled,
            role = Role.Switch,
            onValueChange = onCheckedChange,
        )
    } else {
        Modifier
    }
    Box(
        modifier = modifier
            .alpha(if (enabled) 1f else DisabledControlAlpha)
            .size(width = SwitchTrackWidth, height = SwitchTrackHeight)
            .surface(trackStyle, CircleShape, hazeState = null)
            .then(toggleMod)
            .padding(TactileSwitchTrackPad),
        contentAlignment = Alignment.CenterStart,
    ) {
        Box(
            modifier = Modifier
                .offset(x = thumbOffset)
                .size(TactileSwitchThumbSize)
                .surface(thumbStyle, CircleShape, hazeState = null),
            contentAlignment = Alignment.Center,
        ) {
            Box(
                modifier = Modifier
                    .size(ControlLedDotSize)
                    .clip(CircleShape)
                    .background(
                        if (checked) {
                            MaterialTheme.styleColors.colorScheme.primary
                        } else {
                            MaterialTheme.styleColors.colorScheme.onSurfaceVariant.copy(alpha = TactileLedOffAlpha)
                        },
                    ),
            )
        }
    }
}

@Composable
internal fun TactileSocketButton(
    onClick: () -> Unit,
    modifier: Modifier,
    enabled: Boolean,
    shape: Shape,
    contentPadding: PaddingValues,
    contentColor: Color,
    showAccentDot: Boolean,
    content: @Composable RowScope.() -> Unit,
) {
    val engine = LocalSurfaceEngine.current
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val slot = if (pressed && enabled) SurfaceSlot.ControlInset else SurfaceSlot.ControlRaised
    val surfaceStyle = engine.surface(slot, null)
    val effectivePadding = if (contentPadding == ButtonDefaults.ContentPadding) {
        PaddingValues(horizontal = TactileButtonPadH, vertical = TactileButtonPadV)
    } else {
        contentPadding
    }
    val providerFg = compensateLayerAlpha(contentColor, enabled)
    Box(
        modifier = modifier
            .alpha(if (enabled) 1f else DisabledControlAlpha)
            .defaultMinSize(minHeight = TactileButtonMinHeight)
            .surface(surfaceStyle, shape, hazeState = null),
        contentAlignment = Alignment.Center,
        propagateMinConstraints = true,
    ) {
        Row(
            modifier = Modifier
                .clip(shape)
                .clickable(
                    interactionSource = interactionSource,
                    indication = LocalIndication.current,
                    enabled = enabled,
                    role = Role.Button,
                    onClick = onClick,
                )
                .padding(effectivePadding),
            horizontalArrangement = Arrangement.spacedBy(MaterialTheme.mioSpacing.s, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (showAccentDot) {
                Box(
                    modifier = Modifier
                        .size(ControlLedDotSize)
                        .clip(CircleShape)
                        .background(providerFg),
                )
            }
            CompositionLocalProvider(LocalContentColor provides providerFg) {
                ProvideTextStyle(MaterialTheme.typography.labelLarge) { content() }
            }
        }
    }
}

@Composable
internal fun TactileTextButton(
    onClick: () -> Unit,
    modifier: Modifier,
    enabled: Boolean,
    shape: Shape,
    contentPadding: PaddingValues,
    contentColor: Color,
    content: @Composable RowScope.() -> Unit,
) {
    val engine = LocalSurfaceEngine.current
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val pressedMod = if (pressed && enabled) {
        Modifier.surface(engine.surface(SurfaceSlot.ControlInset, null), shape, hazeState = null)
    } else {
        Modifier
    }
    val layerAlpha = if (enabled || contentColor.alpha < 1f) 1f else DisabledControlAlpha
    Box(
        modifier = modifier
            .alpha(layerAlpha)
            .defaultMinSize(minHeight = TactileButtonMinHeight)
            .then(pressedMod),
        contentAlignment = Alignment.Center,
        propagateMinConstraints = true,
    ) {
        Row(
            modifier = Modifier
                .clip(shape)
                .clickable(
                    interactionSource = interactionSource,
                    indication = LocalIndication.current,
                    enabled = enabled,
                    role = Role.Button,
                    onClick = onClick,
                )
                .padding(contentPadding),
            horizontalArrangement = Arrangement.spacedBy(MaterialTheme.mioSpacing.xs, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            CompositionLocalProvider(LocalContentColor provides contentColor) {
                ProvideTextStyle(MaterialTheme.typography.labelLarge) { content() }
            }
        }
    }
}

@Composable
internal fun TactileIconButton(
    onClick: () -> Unit,
    modifier: Modifier,
    enabled: Boolean,
    contentColor: Color,
    content: @Composable () -> Unit,
) {
    val engine = LocalSurfaceEngine.current
    val pillShape = LocalMioStyleKit.current.tokens.shapes.pill
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val pressedMod = if (pressed && enabled) {
        Modifier.surface(engine.surface(SurfaceSlot.ControlInset, null), pillShape, hazeState = null)
    } else {
        Modifier
    }
    val layerAlpha = if (enabled || contentColor.alpha < 1f) 1f else DisabledControlAlpha
    Box(
        modifier = modifier
            .alpha(layerAlpha)
            .defaultMinSize(minWidth = MaterialTheme.mioBaselines.touchTargetMin, minHeight = MaterialTheme.mioBaselines.touchTargetMin)
            .then(pressedMod),
        contentAlignment = Alignment.Center,
        propagateMinConstraints = true,
    ) {
        Box(
            modifier = Modifier
                .clip(pillShape)
                .clickable(
                    interactionSource = interactionSource,
                    indication = LocalIndication.current,
                    enabled = enabled,
                    role = Role.Button,
                    onClick = onClick,
                )
                .padding(MaterialTheme.mioSpacing.s),
            contentAlignment = Alignment.Center,
        ) {
            CompositionLocalProvider(LocalContentColor provides contentColor) { content() }
        }
    }
}

@Composable
internal fun TactileFilledIconButton(
    onClick: () -> Unit,
    modifier: Modifier,
    enabled: Boolean,
    active: Boolean,
    shape: Shape,
    contentColor: Color?,
    content: @Composable () -> Unit,
) {
    val engine = LocalSurfaceEngine.current
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val slot = if (active && !(pressed && enabled)) SurfaceSlot.ControlRaised else SurfaceSlot.ControlInset
    val fg = contentColor ?: if (active) MaterialTheme.styleColors.colorScheme.primary else MaterialTheme.textColors.disabled
    val providerFg = compensateLayerAlpha(fg, enabled)
    Box(
        modifier = modifier
            .alpha(if (enabled) 1f else DisabledControlAlpha)
            .defaultMinSize(minWidth = MaterialTheme.mioBaselines.touchTargetMin, minHeight = MaterialTheme.mioBaselines.touchTargetMin)
            .surface(engine.surface(slot, null), shape, hazeState = null),
        contentAlignment = Alignment.Center,
        propagateMinConstraints = true,
    ) {
        Box(
            modifier = Modifier
                .clip(shape)
                .clickable(
                    interactionSource = interactionSource,
                    indication = LocalIndication.current,
                    enabled = enabled,
                    role = Role.Button,
                    onClick = onClick,
                ),
            contentAlignment = Alignment.Center,
        ) {
            CompositionLocalProvider(LocalContentColor provides providerFg) { content() }
        }
    }
}

private fun compensateLayerAlpha(color: Color, enabled: Boolean): Color =
    if (!enabled && color.alpha > 0f && color.alpha < 1f) {
        color.copy(alpha = (color.alpha / DisabledControlAlpha).coerceAtMost(1f))
    } else {
        color
    }

@Composable
internal fun TactileCheckbox(
    checked: Boolean,
    onCheckedChange: ((Boolean) -> Unit)?,
    modifier: Modifier,
    enabled: Boolean,
    checkmarkColor: Color,
) {
    val kit = LocalMioStyleKit.current
    val engine = LocalSurfaceEngine.current
    val boxShape = kit.shapes.shapeFor(kit.shapes.xsCorner)
    val toggleMod = if (onCheckedChange != null) {
        Modifier.toggleable(
            value = checked,
            enabled = enabled,
            role = Role.Checkbox,
            onValueChange = onCheckedChange,
        )
    } else {
        Modifier
    }
    Box(
        modifier = modifier
            .alpha(if (enabled) 1f else DisabledControlAlpha)
            .defaultMinSize(minWidth = MaterialTheme.mioBaselines.touchTargetMin, minHeight = MaterialTheme.mioBaselines.touchTargetMin)
            .clip(kit.tokens.shapes.pill)
            .then(toggleMod),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .size(TactileCheckBoxSize)
                .surface(engine.surface(SurfaceSlot.ControlInset, null), boxShape, hazeState = null),
            contentAlignment = Alignment.Center,
        ) {
            if (checked) {
                Icon(
                    imageVector = LocalMioIconPack.current.resolve(MioIconKey.Check),
                    contentDescription = null,
                    tint = checkmarkColor,
                    modifier = Modifier.size(TactileCheckIconSize),
                )
            }
        }
    }
}

@Composable
internal fun TactileRadioButton(
    selected: Boolean,
    onClick: (() -> Unit)?,
    modifier: Modifier,
    enabled: Boolean,
    dotColor: Color,
) {
    val kit = LocalMioStyleKit.current
    val engine = LocalSurfaceEngine.current
    val selectMod = if (onClick != null) {
        Modifier.selectable(
            selected = selected,
            enabled = enabled,
            role = Role.RadioButton,
            onClick = onClick,
        )
    } else {
        Modifier
    }
    Box(
        modifier = modifier
            .alpha(if (enabled) 1f else DisabledControlAlpha)
            .defaultMinSize(minWidth = MaterialTheme.mioBaselines.touchTargetMin, minHeight = MaterialTheme.mioBaselines.touchTargetMin)
            .clip(kit.tokens.shapes.pill)
            .then(selectMod),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .size(TactileRadioOuterSize)
                .surface(engine.surface(SurfaceSlot.ControlInset, null), CircleShape, hazeState = null),
            contentAlignment = Alignment.Center,
        ) {
            if (selected) {
                Box(
                    modifier = Modifier
                        .size(TactileRadioInnerSize)
                        .surface(engine.surface(SurfaceSlot.ControlRaised, null), CircleShape, hazeState = null),
                    contentAlignment = Alignment.Center,
                ) {
                    Box(
                        modifier = Modifier
                            .size(ControlLedDotSize)
                            .clip(CircleShape)
                            .background(dotColor),
                    )
                }
            }
        }
    }
}

@Composable
internal fun TactileTextFieldFrame(
    modifier: Modifier,
    label: String?,
    labelStyle: TextStyle?,
    supportingText: String?,
    isError: Boolean,
    shape: Shape,
    content: @Composable (Modifier, (@Composable () -> Unit)?, (@Composable () -> Unit)?) -> Unit,
) {
    val engine = LocalSurfaceEngine.current
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(MaterialTheme.mioSpacing.xs),
    ) {
        if (!label.isNullOrBlank()) {
            Text(
                text = label,
                style = labelStyle ?: MaterialTheme.typography.labelMedium,
                color = if (isError) MaterialTheme.styleColors.colorScheme.error else MaterialTheme.styleColors.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = MaterialTheme.mioSpacing.xs),
            )
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .surface(engine.surface(SurfaceSlot.ControlInset, null), shape, hazeState = null),
        ) {
            content(Modifier, null, null)
        }
        if (!supportingText.isNullOrBlank()) {
            Text(
                text = supportingText,
                style = MaterialTheme.typography.bodySmall,
                color = if (isError) MaterialTheme.styleColors.colorScheme.error else MaterialTheme.styleColors.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = MaterialTheme.mioSpacing.xs),
            )
        }
    }
}

private const val MonolithMinIconContrastRatio = 3.0f

/**
 * 纯新拟态实心图标按钮固定以单色母板为底（不画外传 `containerColor` 实底）：
 * - 若外传 `contentColor` 对母板已具备足够对比度（如 `onSurface`），直接采纳；
 * - 若 `contentColor` 是为深色/彩色实底配套的反色（如 `onError`/`onPrimary` 浅色白字或暗色深字），
 *   则改用高对比语义 `containerColor` 本身（如红 `error` / 主色 `primary`）作为前景色；
 * - 两者都不可用或对比不足时安全回退默认色 `fallback`。
 */
internal fun resolveMonolithIconTint(
    plateColor: Color,
    candidateContent: Color?,
    candidateContainer: Color?,
    fallback: Color,
): Color {
    val content = candidateContent?.takeIf { it != Color.Unspecified }
    if (content != null && contrastRatio(content.compositeOver(plateColor), plateColor) >= MonolithMinIconContrastRatio) {
        return content
    }
    val container = candidateContainer?.takeIf { it != Color.Unspecified }
    if (container != null && contrastRatio(container.compositeOver(plateColor), plateColor) >= MonolithMinIconContrastRatio) {
        return container
    }
    return fallback
}

private fun contrastRatio(a: Color, b: Color): Float {
    val l1 = a.luminance()
    val l2 = b.luminance()
    val lighter = maxOf(l1, l2)
    val darker = minOf(l1, l2)
    return (lighter + 0.05f) / (darker + 0.05f)
}
