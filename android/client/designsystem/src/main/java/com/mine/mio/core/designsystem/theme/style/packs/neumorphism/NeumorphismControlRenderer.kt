package com.mine.mio.core.designsystem.theme.style.packs.neumorphism

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ButtonColors
import androidx.compose.material3.CheckboxColors
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.IconButtonColors
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.material3.RadioButtonColors
import androidx.compose.material3.Slider as M3Slider
import androidx.compose.material3.SliderState
import androidx.compose.material3.TextFieldColors
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.takeOrElse
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.kyant.backdrop.Backdrop
import com.mine.mio.core.designsystem.component.CardGroupScope
import com.mine.mio.core.designsystem.component.ControlLedDotSize
import com.mine.mio.core.designsystem.component.DefaultSegmentTabRow
import com.mine.mio.core.designsystem.component.DefaultValuePill
import com.mine.mio.core.designsystem.component.DisabledControlAlpha
import com.mine.mio.core.designsystem.component.EtchedCardGroupDivider
import com.mine.mio.core.designsystem.component.SocketSegmentItem
import com.mine.mio.core.designsystem.component.SocketSegmentedTrack
import com.mine.mio.core.designsystem.component.UnifiedShellCardGroup
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.textColors
import com.mine.mio.core.designsystem.theme.style.DefaultControlRenderer
import com.mine.mio.core.designsystem.theme.style.LocalMioStyleKit
import com.mine.mio.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.mio.core.designsystem.theme.style.SurfaceSlot
import com.mine.mio.core.designsystem.theme.style.SurfaceStyle
import com.mine.mio.core.designsystem.theme.style.surface
import kotlin.math.abs

private val ChipMinHeight = 34.dp
private val ChipPadH = 12.dp
private val ChipPadV = 6.dp
private val SliderTrackHeight = 8.dp
private val SliderThumbSize = 22.dp
private val EtchedLineHalfHeight = 1.dp
private const val SliderSyncEpsilon = 1e-4f
private const val MonolithFocusedBorderAlpha = 0.45f
private const val PlaceholderAlpha = 0.6f

/**
 * 纯新拟态控件渲染器：自持 5dp 实体指示灯、按压翻内凹、内凹输入框井、2dp 蚀刻缝整壳分组、
 * 压平分组圆角与内凹分段轨道，零布尔位泄漏至内核与业务层。
 */
object NeumorphismControlRenderer : DefaultControlRenderer() {
    @Composable
    override fun Switch(
        checked: Boolean,
        onCheckedChange: ((Boolean) -> Unit)?,
        modifier: Modifier,
        enabled: Boolean,
    ) {
        TactileSwitch(checked, onCheckedChange, modifier, enabled)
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
            showAccentDot = true,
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
        val defaultColor = if (enabled) MaterialTheme.colorScheme.primary else MaterialTheme.textColors.disabled
        val resolvedColor = (if (enabled) colors?.contentColor else colors?.disabledContentColor)
            ?.takeOrElse { defaultColor } ?: defaultColor
        TactileTextButton(
            onClick = onClick,
            modifier = modifier,
            enabled = enabled,
            shape = shape ?: kit.shapes.shapeFor(kit.shapes.mediumCorner),
            contentPadding = contentPadding,
            contentColor = resolvedColor,
            content = content,
        )
    }

    @Composable
    override fun IconButton(
        onClick: () -> Unit,
        modifier: Modifier,
        enabled: Boolean,
        colors: IconButtonColors?,
        content: @Composable () -> Unit,
    ) {
        val defaultColor = if (enabled) LocalContentColor.current else MaterialTheme.textColors.disabled
        val resolvedColor = (if (enabled) colors?.contentColor else colors?.disabledContentColor)
            ?.takeOrElse { defaultColor } ?: defaultColor
        TactileIconButton(
            onClick = onClick,
            modifier = modifier,
            enabled = enabled,
            contentColor = resolvedColor,
            content = content,
        )
    }

    @Composable
    override fun FilledIconButton(
        onClick: () -> Unit,
        modifier: Modifier,
        enabled: Boolean,
        active: Boolean,
        shape: Shape?,
        colors: IconButtonColors?,
        content: @Composable () -> Unit,
    ) {
        val kit = LocalMioStyleKit.current
        val scheme = MaterialTheme.colorScheme
        val defaultColor = if (active) scheme.primary else MaterialTheme.textColors.disabled
        val candidateContent = if (active) colors?.contentColor else colors?.disabledContentColor
        val candidateContainer = if (active) colors?.containerColor else colors?.disabledContainerColor
        val resolvedColor = if (active && enabled) {
            resolveMonolithIconTint(
                plateColor = scheme.surface,
                candidateContent = candidateContent,
                candidateContainer = candidateContainer,
                fallback = defaultColor,
            )
        } else {
            candidateContent?.takeOrElse { defaultColor } ?: defaultColor
        }
        TactileFilledIconButton(
            onClick = onClick,
            modifier = modifier,
            enabled = enabled,
            active = active,
            shape = shape ?: kit.tokens.shapes.pill,
            contentColor = resolvedColor,
            content = content,
        )
    }

    @Composable
    override fun Checkbox(
        checked: Boolean,
        onCheckedChange: ((Boolean) -> Unit)?,
        modifier: Modifier,
        enabled: Boolean,
        colors: CheckboxColors?,
    ) {
        TactileCheckbox(checked, onCheckedChange, modifier, enabled)
    }

    @Composable
    override fun RadioButton(
        selected: Boolean,
        onClick: (() -> Unit)?,
        modifier: Modifier,
        enabled: Boolean,
        colors: RadioButtonColors?,
    ) {
        TactileRadioButton(selected, onClick, modifier, enabled)
    }

    @Composable
    override fun Divider(modifier: Modifier, thickness: Dp, color: Color) {
        if (color != Color.Unspecified || thickness != Dp.Unspecified) {
            super.Divider(modifier, thickness, color)
            return
        }
        val (etchDark, etchLight) = LocalSurfaceEngine.current.etchedDividerColors()
        Column(modifier = modifier.fillMaxWidth()) {
            Box(modifier = Modifier.fillMaxWidth().height(EtchedLineHalfHeight).background(etchDark))
            Box(modifier = Modifier.fillMaxWidth().height(EtchedLineHalfHeight).background(etchLight))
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
                if (selected && leadingIcon == null) {
                    Box(
                        modifier = Modifier
                            .size(ControlLedDotSize)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.primary),
                    )
                }
                CompositionLocalProvider(LocalContentColor provides contentColor) {
                    leadingIcon?.invoke()
                    ProvideTextStyle(MaterialTheme.typography.labelLarge) { label() }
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
                    Box(
                        modifier = Modifier
                            .size(ControlLedDotSize)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.primary),
                    )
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
        SocketSegmentedTrack(modifier = modifier) {
            options.forEach { option ->
                SocketSegmentItem(
                    text = label(option),
                    active = option == selected,
                    enabled = selectable(option),
                    showAccentDot = true,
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
        SocketSegmentedTrack(modifier = modifier) {
            options.forEach { option ->
                val checked = option in selected
                SocketSegmentItem(
                    text = label(option),
                    active = checked,
                    enabled = true,
                    showAccentDot = true,
                    onClick = { onToggle(option, !checked) },
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }

    @Composable
    override fun TextFieldFrame(
        modifier: Modifier,
        label: String?,
        labelStyle: TextStyle?,
        supportingText: String?,
        isError: Boolean,
        shape: Shape?,
        content: @Composable (Modifier, (@Composable () -> Unit)?, (@Composable () -> Unit)?) -> Unit,
    ) {
        val resolvedShape = shape ?: LocalMioStyleKit.current.tokens.shapes.control
        TactileTextFieldFrame(modifier, label, labelStyle, supportingText, isError, resolvedShape, content)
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
            divider = { EtchedCardGroupDivider() },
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
            useInsetTrack = true,
        )
    }

    @Composable
    override fun ValuePill(text: String, modifier: Modifier) {
        DefaultValuePill(text = text, modifier = modifier, showAccentDot = true)
    }

    @Composable
    override fun AccentIndicator(color: Color, modifier: Modifier) {
        val resolvedColor = if (color == Color.Unspecified) MaterialTheme.colorScheme.primary else color
        Box(
            modifier = modifier
                .size(ControlLedDotSize)
                .clip(CircleShape)
                .background(resolvedColor),
        )
    }

    @Composable
    override fun groupedCardShape(grouped: Boolean, isFirst: Boolean, isLast: Boolean, isPressed: Boolean): Shape {
        val shapes = LocalMioStyleKit.current.shapes
        return shapes.shapeFor(if (grouped) shapes.groupOuterCorner else shapes.mediumCorner)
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

private const val MonolithMinIconContrastRatio = 3.0f

/**
 * 纯新拟态实心图标按钮固定以单色母板为底（不画外传 `containerColor` 实底）：
 * - 若外传 `contentColor` 对母板已具备足够对比度（如 `onSurface`），直接采纳；
 * - 若 `contentColor` 是为深色/彩色实底配套的反色（如 `onError`/`onPrimary` 浅色白字或暗色深字），
 *   则改用高对比语义 `containerColor` 本身（如红 `error` / 主色 `primary`）作为前景色；
 * - 两者都不可用或对比不足时安全回退默认色。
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
    return content ?: fallback
}

private fun contrastRatio(a: Color, b: Color): Float {
    val l1 = a.luminance()
    val l2 = b.luminance()
    val lighter = maxOf(l1, l2)
    val darker = minOf(l1, l2)
    return (lighter + 0.05f) / (darker + 0.05f)
}
