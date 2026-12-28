package com.mine.mio.core.designsystem.theme.style.packs.neumorphism

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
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
import androidx.compose.material3.ButtonColors
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.material3.Slider as M3Slider
import androidx.compose.material3.SliderState
import androidx.compose.material3.TextFieldColors
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.component.ControlLedDotSize
import com.mine.mio.core.designsystem.component.DisabledControlAlpha
import com.mine.mio.core.designsystem.component.SocketSegmentItem
import com.mine.mio.core.designsystem.component.SocketSegmentedTrack
import com.mine.mio.core.designsystem.component.SwitchTrackHeight
import com.mine.mio.core.designsystem.component.SwitchTrackWidth
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.style.LocalMioStyleKit
import com.mine.mio.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.mio.core.designsystem.theme.style.MioControlRenderer
import com.mine.mio.core.designsystem.theme.style.SurfaceSlot
import com.mine.mio.core.designsystem.theme.style.SurfaceStyle
import com.mine.mio.core.designsystem.theme.style.surface
import kotlin.math.abs

private val SwitchTrackPad = 4.dp
private val SwitchThumbSize = 20.dp
private val ButtonMinHeight = 40.dp
private val ButtonPadH = 18.dp
private val ButtonPadV = 9.dp
private val ChipMinHeight = 34.dp
private val ChipPadH = 12.dp
private val ChipPadV = 6.dp
private val SliderTrackHeight = 8.dp
private val SliderThumbSize = 22.dp
private const val LedOffAlpha = 0.34f
private const val SliderSyncEpsilon = 1e-4f
private const val MonolithFocusedBorderAlpha = 0.45f
private const val PlaceholderAlpha = 0.6f

object NeumorphismControlRenderer : MioControlRenderer {
    @Composable
    override fun Switch(
        checked: Boolean,
        onCheckedChange: ((Boolean) -> Unit)?,
        modifier: Modifier,
        enabled: Boolean,
    ) {
        val controlTheme = LocalMioStyleKit.current.controlTheme
        val engine = LocalSurfaceEngine.current
        val travel = SwitchTrackWidth - SwitchTrackPad * 2 - SwitchThumbSize
        val thumbOffset by animateDpAsState(
            targetValue = if (checked) travel else 0.dp,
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
                .surface(trackStyle, CircleShape)
                .then(toggleMod)
                .padding(SwitchTrackPad),
            contentAlignment = Alignment.CenterStart,
        ) {
            Box(
                modifier = Modifier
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
        TactileSocketButton(
            onClick = onClick,
            modifier = modifier,
            enabled = enabled,
            shape = shape ?: kit.shapes.shapeFor(kit.shapes.mediumCorner),
            contentPadding = contentPadding,
            contentColor = MaterialTheme.colorScheme.primary,
            showAccentDot = kit.controlTheme.accentIndicatorDot,
            pressFlipsToInset = kit.controlTheme.pressFlipsToInset,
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
        TactileSocketButton(
            onClick = onClick,
            modifier = modifier,
            enabled = enabled,
            shape = shape ?: kit.shapes.shapeFor(kit.shapes.mediumCorner),
            contentPadding = contentPadding,
            contentColor = MaterialTheme.colorScheme.onSurface,
            showAccentDot = false,
            pressFlipsToInset = kit.controlTheme.pressFlipsToInset,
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
        TactileSocketButton(
            onClick = onClick,
            modifier = modifier,
            enabled = enabled,
            shape = shape ?: kit.shapes.shapeFor(kit.shapes.mediumCorner),
            contentPadding = contentPadding,
            contentColor = MaterialTheme.colorScheme.onSurface,
            showAccentDot = false,
            pressFlipsToInset = kit.controlTheme.pressFlipsToInset,
            content = content,
        )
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
        val kit = LocalMioStyleKit.current
        val engine = LocalSurfaceEngine.current
        val shape = CircleShape
        val slot = if (selected) SurfaceSlot.ControlInset else SurfaceSlot.ControlRaised
        val contentColor = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
        Box(
            modifier = modifier
                .alpha(if (enabled) 1f else DisabledControlAlpha)
                .defaultMinSize(minHeight = ChipMinHeight)
                .surface(engine.surface(slot, null), shape),
            contentAlignment = Alignment.Center,
        ) {
            Row(
                modifier = Modifier
                    .clip(shape)
                    .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
                    .padding(horizontal = ChipPadH, vertical = ChipPadV),
                horizontalArrangement = Arrangement.spacedBy(Dimens.spacingXs),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (selected && kit.controlTheme.accentIndicatorDot && leadingIcon == null) {
                    Box(
                        modifier = Modifier
                            .size(ControlLedDotSize)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.primary),
                    )
                }
                CompositionLocalProvider(LocalContentColor provides contentColor) {
                    leadingIcon?.invoke()
                    ProvideTextStyle(MaterialTheme.typography.labelLarge) {
                        label()
                    }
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
        val kit = LocalMioStyleKit.current
        val engine = LocalSurfaceEngine.current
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
        val trackStyle = engine.surface(SurfaceSlot.ControlInset, null)
        val thumbStyle = engine.surface(SurfaceSlot.ControlRaised, null)
        M3Slider(
            state = sliderState,
            onValueChange = handleChange,
            modifier = modifier.alpha(if (enabled) 1f else DisabledControlAlpha),
            enabled = enabled,
            onValueChangeFinished = onValueChangeFinished,
            thumb = {
                Box(
                    modifier = Modifier
                        .size(SliderThumbSize)
                        .surface(thumbStyle, CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    if (kit.controlTheme.accentIndicatorDot) {
                        Box(
                            modifier = Modifier
                                .size(ControlLedDotSize)
                                .clip(CircleShape)
                                .background(MaterialTheme.colorScheme.primary),
                        )
                    }
                }
            },
            track = { st ->
                val fraction = st.coercedValueAsFraction.coerceIn(0f, 1f)
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(SliderTrackHeight)
                        .surface(trackStyle, CircleShape),
                    contentAlignment = Alignment.CenterStart,
                ) {
                    if (fraction > 0f) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth(fraction)
                                .height(SliderTrackHeight)
                                .clip(CircleShape)
                                .background(MaterialTheme.colorScheme.primary),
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
        selectable: (T) -> Boolean,
        label: @Composable (T) -> String,
    ) {
        val accentDot = LocalMioStyleKit.current.controlTheme.accentIndicatorDot
        SocketSegmentedTrack(modifier = modifier) {
            options.forEach { option ->
                SocketSegmentItem(
                    text = label(option),
                    active = option == selected,
                    enabled = selectable(option),
                    showAccentDot = accentDot,
                    onClick = { onSelect(option) },
                    modifier = Modifier.weight(1f),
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
        val accentDot = LocalMioStyleKit.current.controlTheme.accentIndicatorDot
        SocketSegmentedTrack(modifier = modifier) {
            options.forEach { option ->
                val checked = option in selected
                SocketSegmentItem(
                    text = label(option),
                    active = checked,
                    enabled = true,
                    showAccentDot = accentDot,
                    onClick = { onToggle(option, !checked) },
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }

    @Composable
    override fun editorFieldColors(): TextFieldColors = OutlinedTextFieldDefaults.colors(
        focusedContainerColor = Color.Transparent,
        unfocusedContainerColor = Color.Transparent,
        disabledContainerColor = Color.Transparent,
        focusedTextColor = MaterialTheme.colorScheme.onSurface,
        unfocusedTextColor = MaterialTheme.colorScheme.onSurface,
        disabledTextColor = MaterialTheme.colorScheme.outline,
        cursorColor = MaterialTheme.colorScheme.primary,
        focusedBorderColor = MaterialTheme.colorScheme.primary.copy(alpha = MonolithFocusedBorderAlpha),
        unfocusedBorderColor = Color.Transparent,
        disabledBorderColor = Color.Transparent,
        focusedLabelColor = MaterialTheme.colorScheme.primary,
        unfocusedLabelColor = MaterialTheme.colorScheme.onSurfaceVariant,
        focusedPlaceholderColor = MaterialTheme.colorScheme.outline.copy(alpha = PlaceholderAlpha),
        unfocusedPlaceholderColor = MaterialTheme.colorScheme.outline.copy(alpha = PlaceholderAlpha),
    )

    @Composable
    override fun readOnlyEditorFieldColors(): TextFieldColors = OutlinedTextFieldDefaults.colors(
        focusedContainerColor = Color.Transparent,
        unfocusedContainerColor = Color.Transparent,
        disabledContainerColor = Color.Transparent,
        focusedTextColor = MaterialTheme.colorScheme.outline,
        unfocusedTextColor = MaterialTheme.colorScheme.outline,
        disabledTextColor = MaterialTheme.colorScheme.outline,
        cursorColor = Color.Transparent,
        focusedBorderColor = Color.Transparent,
        unfocusedBorderColor = Color.Transparent,
        disabledBorderColor = Color.Transparent,
        focusedLabelColor = MaterialTheme.colorScheme.outline,
        unfocusedLabelColor = MaterialTheme.colorScheme.outline,
        disabledLabelColor = MaterialTheme.colorScheme.outline,
        focusedTrailingIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
        unfocusedTrailingIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
        focusedPlaceholderColor = MaterialTheme.colorScheme.outline.copy(alpha = PlaceholderAlpha),
        unfocusedPlaceholderColor = MaterialTheme.colorScheme.outline.copy(alpha = PlaceholderAlpha),
    )

    @Composable
    override fun selectedCardContentColor(): Color = MaterialTheme.colorScheme.primary

    @Composable
    override fun selectedEntityCardStyle(): SurfaceStyle =
        LocalSurfaceEngine.current.surface(SurfaceSlot.CardSelected, null)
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
            .defaultMinSize(minHeight = ButtonMinHeight)
            .surface(surfaceStyle, shape),
        contentAlignment = Alignment.Center,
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
