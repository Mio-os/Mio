package com.mine.mio.core.designsystem.theme.style.packs.liquidglass

import com.mine.mio.core.designsystem.theme.styleColors
import androidx.compose.animation.core.VisibilityThreshold
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Button as M3Button
import androidx.compose.material3.ButtonColors
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton as M3OutlinedButton
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.material3.Slider as M3Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.SliderState
import androidx.compose.material3.TextButton as M3TextButton
import androidx.compose.material3.TextFieldColors
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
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
import com.kyant.backdrop.Backdrop
import com.mine.mio.core.designsystem.component.CardGroupScope
import com.mine.mio.core.designsystem.component.ControlIosShadowOffsetY
import com.mine.mio.core.designsystem.component.ControlIosShadowRadius
import com.mine.mio.core.designsystem.component.DefaultSegmentTabRow
import com.mine.mio.core.designsystem.component.DisabledControlAlpha
import com.mine.mio.core.designsystem.component.HairlineInsetCardGroupDivider
import com.mine.mio.core.designsystem.component.IosThumbShadowAlpha
import com.mine.mio.core.designsystem.component.IosTrackUncheckedAlpha
import com.mine.mio.core.designsystem.component.SocketSegmentItem
import com.mine.mio.core.designsystem.component.SocketSegmentedTrack
import com.mine.mio.core.designsystem.component.SwitchTrackHeight
import com.mine.mio.core.designsystem.component.SwitchTrackWidth
import com.mine.mio.core.designsystem.component.UnifiedShellCardGroup
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.style.LocalMioStyleKit
import com.mine.mio.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.mio.core.designsystem.theme.style.DefaultControlRenderer
import com.mine.mio.core.designsystem.theme.style.SurfaceSlot
import com.mine.mio.core.designsystem.theme.style.SurfaceStyle
import com.mine.mio.core.designsystem.theme.style.mioSpring
import kotlin.math.abs

private val SwitchIosPad = 2.dp
private val SwitchIosThumbSize = 24.dp
private val ChipMinHeight = 34.dp
private val ChipPadH = 12.dp
private val ChipPadV = 6.dp
private val SliderIosTrackHeight = 4.dp
private val SliderIosThumbSize = 24.dp
private const val ChipSelectedTintAlpha = 0.14f
private const val SliderSyncEpsilon = 1e-4f
private const val PlaceholderAlpha = 0.6f

object LiquidGlassControlRenderer : DefaultControlRenderer() {
    @Composable
    override fun Switch(
        checked: Boolean,
        onCheckedChange: ((Boolean) -> Unit)?,
        modifier: Modifier,
        enabled: Boolean,
    ) {
        val travel = SwitchTrackWidth - SwitchIosPad * 2 - SwitchIosThumbSize
        val thumbOffset by animateDpAsState(
            targetValue = if (checked) travel else 0.dp,
            animationSpec = mioSpring(visibilityThreshold = Dp.VisibilityThreshold),
            label = "MioLiquidSwitchThumb",
        )
        val trackColor = if (checked) {
            MaterialTheme.styleColors.colorScheme.primary
        } else {
            MaterialTheme.styleColors.colorScheme.onSurface.copy(alpha = IosTrackUncheckedAlpha)
        }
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
                .clip(CircleShape)
                .background(trackColor)
                .then(toggleMod)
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

    @Composable
    override fun Button(
        onClick: () -> Unit,
        modifier: Modifier,
        enabled: Boolean,
        shape: Shape?,
        colors: ButtonColors?,
        contentPadding: PaddingValues,
        content: @Composable RowScope.() -> Unit,
    ) {
        val kit = LocalMioStyleKit.current
        M3Button(
            onClick = onClick,
            modifier = modifier,
            enabled = enabled,
            shape = shape ?: kit.shapes.shapeFor(kit.shapes.mediumCorner),
            colors = colors ?: ButtonDefaults.buttonColors(),
            contentPadding = contentPadding,
            content = content,
        )
    }

    @Composable
    override fun TonalButton(
        onClick: () -> Unit,
        modifier: Modifier,
        enabled: Boolean,
        shape: Shape?,
        colors: ButtonColors?,
        contentPadding: PaddingValues,
        content: @Composable RowScope.() -> Unit,
    ) {
        val kit = LocalMioStyleKit.current
        val engine = LocalSurfaceEngine.current
        val containerColor = engine.cardContainerColor()
        val borderColor = engine.dividerColor()
        FilledTonalButton(
            onClick = onClick,
            modifier = modifier,
            enabled = enabled,
            shape = shape ?: kit.shapes.shapeFor(kit.shapes.mediumCorner),
            colors = colors ?: ButtonDefaults.filledTonalButtonColors(
                containerColor = containerColor,
                contentColor = MaterialTheme.styleColors.colorScheme.onSurface,
            ),
            border = BorderStroke(kit.borders.hairline, borderColor),
            contentPadding = contentPadding,
            content = content,
        )
    }

    @Composable
    override fun OutlinedButton(
        onClick: () -> Unit,
        modifier: Modifier,
        enabled: Boolean,
        shape: Shape?,
        colors: ButtonColors?,
        border: BorderStroke?,
        contentPadding: PaddingValues,
        content: @Composable RowScope.() -> Unit,
    ) {
        val kit = LocalMioStyleKit.current
        val engine = LocalSurfaceEngine.current
        val containerColor = engine.cardContainerColor()
        val borderColor = engine.dividerColor()
        M3OutlinedButton(
            onClick = onClick,
            modifier = modifier,
            enabled = enabled,
            shape = shape ?: kit.shapes.shapeFor(kit.shapes.mediumCorner),
            colors = colors ?: ButtonDefaults.outlinedButtonColors(
                containerColor = containerColor,
                contentColor = MaterialTheme.styleColors.colorScheme.onSurface,
            ),
            border = border ?: BorderStroke(kit.borders.hairline, borderColor),
            contentPadding = contentPadding,
            content = content,
        )
    }

    @Composable
    override fun TextButton(
        onClick: () -> Unit,
        modifier: Modifier,
        enabled: Boolean,
        shape: Shape?,
        colors: ButtonColors?,
        contentPadding: PaddingValues,
        content: @Composable RowScope.() -> Unit,
    ) {
        val kit = LocalMioStyleKit.current
        M3TextButton(
            onClick = onClick,
            modifier = modifier,
            enabled = enabled,
            shape = shape ?: kit.shapes.shapeFor(kit.shapes.mediumCorner),
            colors = colors ?: ButtonDefaults.textButtonColors(),
            contentPadding = contentPadding,
            content = content,
        )
    }

    @Composable
    override fun CardGroup(
        modifier: Modifier,
        title: (@Composable () -> Unit)?,
        titleAction: (@Composable () -> Unit)?,
        outerCorner: Dp?,
        content: CardGroupScope.() -> Unit,
    ) {
        UnifiedShellCardGroup(
            modifier = modifier,
            title = title,
            titleAction = titleAction,
            outerCorner = outerCorner,
            divider = { HairlineInsetCardGroupDivider() },
            content = content,
        )
    }

    @Composable
    override fun SegmentTabRow(
        tabs: List<String>,
        selected: Int,
        onSelect: (Int) -> Unit,
        modifier: Modifier,
        maxVisible: Int,
        position: State<Float>?,
        onPositionDrag: ((Float) -> Unit)?,
        onPositionDragEnd: ((Int) -> Unit)?,
        glassBackdrop: Backdrop?,
    ) {
        if (LocalSurfaceEngine.current.navUsesGlass) {
            LiquidGlassSegmentTabRow(
                tabs = tabs,
                selected = selected,
                onSelect = onSelect,
                modifier = modifier,
                maxVisible = maxVisible,
                position = position,
                onPositionDrag = onPositionDrag,
                onPositionDragEnd = onPositionDragEnd,
                glassBackdrop = glassBackdrop,
            )
        } else {
            DefaultSegmentTabRow(
                tabs = tabs,
                selected = selected,
                onSelect = onSelect,
                modifier = modifier,
                maxVisible = maxVisible,
                position = position,
                onPositionDrag = onPositionDrag,
                onPositionDragEnd = onPositionDragEnd,
                glassBackdrop = glassBackdrop,
                useInsetTrack = false,
            )
        }
    }

    @Composable
    override fun Chip(
        selected: Boolean,
        onClick: () -> Unit,
        label: @Composable () -> Unit,
        modifier: Modifier,
        enabled: Boolean,
        leadingIcon: (@Composable () -> Unit)?,
    ) {
        val engine = LocalSurfaceEngine.current
        val shape = CircleShape
        val idleBg = engine.insetContainerColor()
        val bgColor = if (selected) {
            MaterialTheme.styleColors.colorScheme.primary.copy(alpha = ChipSelectedTintAlpha)
        } else {
            idleBg
        }
        val contentColor = if (selected) MaterialTheme.styleColors.colorScheme.primary else MaterialTheme.styleColors.colorScheme.onSurfaceVariant
        Row(
            modifier = modifier
                .alpha(if (enabled) 1f else DisabledControlAlpha)
                .defaultMinSize(minHeight = ChipMinHeight)
                .clip(shape)
                .background(bgColor)
                .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
                .padding(horizontal = ChipPadH, vertical = ChipPadV),
            horizontalArrangement = Arrangement.spacedBy(Dimens.spacingXs),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            CompositionLocalProvider(LocalContentColor provides contentColor) {
                leadingIcon?.invoke()
                ProvideTextStyle(MaterialTheme.typography.labelLarge) {
                    label()
                }
            }
        }
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    override fun Slider(
        value: Float,
        onValueChange: (Float) -> Unit,
        modifier: Modifier,
        enabled: Boolean,
        valueRange: ClosedFloatingPointRange<Float>,
        steps: Int,
        onValueChangeFinished: (() -> Unit)?,
    ) {
        val clampedExternal = value.coerceIn(valueRange.start, valueRange.endInclusive)
        val sliderState = remember(steps, valueRange) {
            SliderState(value = clampedExternal, steps = steps, trackRange = valueRange)
        }
        LaunchedEffect(clampedExternal) {
            if (abs(sliderState.value - clampedExternal) > SliderSyncEpsilon) {
                sliderState.value = clampedExternal
            }
        }
        val handleChange: (Float) -> Unit = { next ->
            sliderState.value = next
            onValueChange(next)
        }
        M3Slider(
            state = sliderState,
            onValueChange = handleChange,
            modifier = modifier.alpha(if (enabled) 1f else DisabledControlAlpha),
            enabled = enabled,
            onValueChangeFinished = onValueChangeFinished,
            colors = SliderDefaults.colors(),
            thumb = {
                Box(
                    modifier = Modifier
                        .size(SliderIosThumbSize)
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
            },
            track = { st ->
                val fraction = st.coercedValueAsFraction.coerceIn(0f, 1f)
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(SliderIosTrackHeight)
                        .clip(CircleShape)
                        .background(MaterialTheme.styleColors.colorScheme.onSurface.copy(alpha = IosTrackUncheckedAlpha)),
                    contentAlignment = Alignment.CenterStart,
                ) {
                    if (fraction > 0f) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth(fraction)
                                .height(SliderIosTrackHeight)
                                .clip(CircleShape)
                                .background(MaterialTheme.styleColors.colorScheme.primary),
                        )
                    }
                }
            },
        )
    }

    @Composable
    override fun <T> SingleChoiceSegmented(
        options: List<T>,
        selected: T?,
        onSelect: (T) -> Unit,
        modifier: Modifier,
        fullWidth: Boolean,
        selectable: (T) -> Boolean,
        label: @Composable (T) -> String,
    ) {
        SocketSegmentedTrack(modifier = modifier, fullWidth = fullWidth) {
            options.forEach { option ->
                SocketSegmentItem(
                    text = label(option),
                    active = option == selected,
                    enabled = selectable(option),
                    showAccentDot = false,
                    onClick = { onSelect(option) },
                    modifier = if (fullWidth) Modifier.weight(1f) else Modifier,
                    fullWidth = fullWidth,
                )
            }
        }
    }

    @Composable
    override fun <T> MultiChoiceSegmented(
        options: List<T>,
        selected: Set<T>,
        onToggle: (T, Boolean) -> Unit,
        modifier: Modifier,
        label: @Composable (T) -> String,
    ) {
        SocketSegmentedTrack(modifier = modifier) {
            options.forEach { option ->
                val checked = option in selected
                SocketSegmentItem(
                    text = label(option),
                    active = checked,
                    enabled = true,
                    showAccentDot = false,
                    onClick = { onToggle(option, !checked) },
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }

    @Composable
    override fun editorFieldColors(): TextFieldColors {
        val engine = LocalSurfaceEngine.current
        val containerBg = engine.insetContainerColor()
        val separator = engine.dividerColor()
        return OutlinedTextFieldDefaults.colors(
            focusedContainerColor = containerBg,
            unfocusedContainerColor = containerBg,
            disabledContainerColor = containerBg,
            focusedTextColor = MaterialTheme.styleColors.colorScheme.onSurface,
            unfocusedTextColor = MaterialTheme.styleColors.colorScheme.onSurface,
            disabledTextColor = MaterialTheme.styleColors.colorScheme.outline,
            cursorColor = MaterialTheme.styleColors.colorScheme.primary,
            focusedBorderColor = MaterialTheme.styleColors.colorScheme.primary,
            unfocusedBorderColor = separator,
            disabledBorderColor = separator,
            focusedLabelColor = MaterialTheme.styleColors.colorScheme.primary,
            unfocusedLabelColor = MaterialTheme.styleColors.colorScheme.onSurfaceVariant,
            focusedPlaceholderColor = MaterialTheme.styleColors.colorScheme.outline.copy(alpha = PlaceholderAlpha),
            unfocusedPlaceholderColor = MaterialTheme.styleColors.colorScheme.outline.copy(alpha = PlaceholderAlpha),
        )
    }

    @Composable
    override fun readOnlyEditorFieldColors(): TextFieldColors {
        val engine = LocalSurfaceEngine.current
        val container = engine.insetContainerColor()
        val unfocusedBorder = engine.dividerColor()
        return OutlinedTextFieldDefaults.colors(
            focusedContainerColor = container,
            unfocusedContainerColor = container,
            disabledContainerColor = container,
            focusedTextColor = MaterialTheme.styleColors.colorScheme.outline,
            unfocusedTextColor = MaterialTheme.styleColors.colorScheme.outline,
            disabledTextColor = MaterialTheme.styleColors.colorScheme.outline,
            cursorColor = Color.Transparent,
            focusedBorderColor = unfocusedBorder,
            unfocusedBorderColor = unfocusedBorder,
            disabledBorderColor = unfocusedBorder,
            focusedLabelColor = MaterialTheme.styleColors.colorScheme.outline,
            unfocusedLabelColor = MaterialTheme.styleColors.colorScheme.outline,
            disabledLabelColor = MaterialTheme.styleColors.colorScheme.outline,
            focusedTrailingIconColor = MaterialTheme.styleColors.colorScheme.onSurfaceVariant,
            unfocusedTrailingIconColor = MaterialTheme.styleColors.colorScheme.onSurfaceVariant,
            focusedPlaceholderColor = MaterialTheme.styleColors.colorScheme.outline.copy(alpha = PlaceholderAlpha),
            unfocusedPlaceholderColor = MaterialTheme.styleColors.colorScheme.outline.copy(alpha = PlaceholderAlpha),
        )
    }

    @Composable
    override fun selectedCardContentColor(): Color = MaterialTheme.styleColors.colorScheme.primary

    @Composable
    override fun selectedEntityCardStyle(): SurfaceStyle =
        LocalSurfaceEngine.current.surface(SurfaceSlot.CardSelected, null)
}
