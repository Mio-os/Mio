package com.mine.mio.feature.chat.message.parts

import androidx.a2ui.compose.runtime.A2uiComponentScope
import androidx.a2ui.compose.runtime.A2uiComponentState
import androidx.a2ui.compose.runtime.ProvideActionInterceptor
import androidx.a2ui.compose.ui.A2uiComponent
import androidx.a2ui.compose.ui.catalog.A2uiBasicCatalogV1
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.mine.mio.core.contentui.render.respectMessageSurface
import com.mine.mio.core.designsystem.component.EditorTextField
import com.mine.mio.core.designsystem.component.MioButton
import com.mine.mio.core.designsystem.component.MioCheckbox
import com.mine.mio.core.designsystem.component.MioChip
import com.mine.mio.core.designsystem.component.MioCircularProgressIndicator
import com.mine.mio.core.designsystem.component.MioDivider
import com.mine.mio.core.designsystem.component.MioOutlinedButton
import com.mine.mio.core.designsystem.component.MioRadioButton
import com.mine.mio.core.designsystem.component.MioSlider
import com.mine.mio.core.designsystem.component.MioSurfaceDialog
import com.mine.mio.core.designsystem.component.MioTextButton
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.mioBorders
import com.mine.mio.core.designsystem.theme.mioIcons
import com.mine.mio.core.designsystem.theme.mioSpacing
import com.mine.mio.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.mio.core.designsystem.theme.style.SurfaceSlot
import com.mine.mio.core.designsystem.theme.style.dataTrackSurface
import com.mine.mio.core.designsystem.theme.style.mioShapes
import com.mine.mio.core.designsystem.theme.style.surface
import com.mine.mio.core.designsystem.theme.styleColors
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

private val A2uiCardContentPadding = 16.dp
private val A2uiModalContentPadding = 20.dp
private val A2uiModalMaxWidth = Dimens.dialogMaxWidthMd
private val A2uiRowMinHeight = 48.dp
private const val A2uiSliderIntegerEpsilon = 0.001f

private val LocalA2uiCardDepth = staticCompositionLocalOf { 0 }

/**
 * A2UI v1 基础目录 Mio 风格包覆写集：
 * 所有组件在 `@Composable TypedContent` 内部动态消费 `LocalMioStyleKit`、`LocalSurfaceEngine`、
 * `MaterialTheme.mioShapes` 与 `Mio*` 控件原语，热切风格包时即时响应而无需重建 `A2uiCardHost`。
 */
internal object MioA2uiCard : A2uiBasicCatalogV1.Card {
    @Composable
    override fun A2uiComponentScope.TypedContent(
        childId: String,
        accessibility: A2uiBasicCatalogV1.AccessibilityAttributes?,
        modifier: Modifier,
    ) {
        val depth = LocalA2uiCardDepth.current
        val cardModifier = if (depth == 0) {
            // 顶层卡片直接复用外层 A2uiShell 的 SurfaceSlot.CodeBlock 壳，避免双层套卡盖死玻璃/颗粒表面。
            modifier
                .accessibilityModifier(accessibility)
                .padding(A2uiCardContentPadding)
        } else {
            val shape = MaterialTheme.mioShapes.container
            val style = LocalSurfaceEngine.current.surface(SurfaceSlot.DialogInset, null).respectMessageSurface()
            modifier
                .accessibilityModifier(accessibility)
                .surface(style, shape, hazeState = null)
                .clip(shape)
                .padding(A2uiCardContentPadding)
        }
        Box(modifier = cardModifier) {
            CompositionLocalProvider(LocalA2uiCardDepth provides depth + 1) {
                A2uiObservedChild(childId)
            }
        }
    }
}

internal object MioA2uiButton : A2uiBasicCatalogV1.Button {
    @Composable
    override fun A2uiComponentScope.TypedContent(
        childId: String,
        variant: A2uiBasicCatalogV1.Button.Variant,
        action: Map<String, Any?>,
        accessibility: A2uiBasicCatalogV1.AccessibilityAttributes?,
        checks: List<A2uiBasicCatalogV1.CheckRule>,
        modifier: Modifier,
    ) {
        val enabled = checks.all { it.condition }
        val latestAction by rememberUpdatedState(action)
        val onClick = { dispatchAction(latestAction) }
        val buttonModifier = modifier.accessibilityModifier(accessibility)
        when (variant) {
            A2uiBasicCatalogV1.Button.Variant.Primary -> {
                MioButton(onClick = onClick, modifier = buttonModifier, enabled = enabled) {
                    A2uiObservedChild(childId)
                }
            }
            A2uiBasicCatalogV1.Button.Variant.Secondary -> {
                MioOutlinedButton(onClick = onClick, modifier = buttonModifier, enabled = enabled) {
                    A2uiObservedChild(childId)
                }
            }
            A2uiBasicCatalogV1.Button.Variant.Borderless -> {
                MioTextButton(onClick = onClick, modifier = buttonModifier, enabled = enabled) {
                    A2uiObservedChild(childId)
                }
            }
        }
    }
}

internal object MioA2uiCheckBox : A2uiBasicCatalogV1.CheckBox {
    @Composable
    override fun A2uiComponentScope.TypedContent(
        label: String,
        value: Boolean,
        onValueChange: (Boolean) -> Unit,
        enabled: Boolean,
        accessibility: A2uiBasicCatalogV1.AccessibilityAttributes?,
        checks: List<A2uiBasicCatalogV1.CheckRule>,
        modifier: Modifier,
    ) {
        val error = checks.firstOrNull { !it.condition }?.message
        Column(modifier = modifier.accessibilityModifier(accessibility)) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = A2uiRowMinHeight)
                    .clip(MaterialTheme.mioShapes.control)
                    .toggleable(
                        value = value,
                        enabled = enabled,
                        role = Role.Checkbox,
                        onValueChange = onValueChange,
                    )
                    .padding(vertical = MaterialTheme.mioSpacing.xs),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(MaterialTheme.mioSpacing.s),
            ) {
                MioCheckbox(
                    checked = value,
                    onCheckedChange = null,
                    enabled = enabled,
                )
                Text(
                    text = label,
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (enabled) {
                        MaterialTheme.styleColors.colorScheme.onSurface
                    } else {
                        MaterialTheme.styleColors.colorScheme.onSurfaceVariant
                    },
                    modifier = Modifier.weight(1f),
                )
            }
            if (!error.isNullOrBlank()) {
                A2uiValidationErrorText(error)
            }
        }
    }
}

internal object MioA2uiSlider : A2uiBasicCatalogV1.Slider {
    @Composable
    override fun A2uiComponentScope.TypedContent(
        label: String?,
        min: Float,
        max: Float,
        value: Float,
        onValueChange: (Float) -> Unit,
        enabled: Boolean,
        accessibility: A2uiBasicCatalogV1.AccessibilityAttributes?,
        checks: List<A2uiBasicCatalogV1.CheckRule>,
        modifier: Modifier,
    ) {
        val (safeMin, safeMax, clamped) = sanitizeA2uiSliderRange(min, max, value)
        val error = checks.firstOrNull { !it.condition }?.message
        Column(
            modifier = modifier
                .fillMaxWidth()
                .accessibilityModifier(accessibility),
            verticalArrangement = Arrangement.spacedBy(MaterialTheme.mioSpacing.xs),
        ) {
            if (!label.isNullOrBlank()) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = label,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.styleColors.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        text = formatA2uiSliderValue(clamped),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.styleColors.colorScheme.onSurfaceVariant,
                    )
                }
            }
            MioSlider(
                value = clamped,
                onValueChange = onValueChange,
                enabled = enabled,
                valueRange = safeMin..safeMax,
                modifier = Modifier.fillMaxWidth(),
            )
            if (!error.isNullOrBlank()) {
                A2uiValidationErrorText(error)
            }
        }
    }
}

internal object MioA2uiDivider : A2uiBasicCatalogV1.Divider {
    @Composable
    override fun A2uiComponentScope.TypedContent(
        axis: A2uiBasicCatalogV1.Divider.Axis,
        accessibility: A2uiBasicCatalogV1.AccessibilityAttributes?,
        modifier: Modifier,
    ) {
        val resolvedModifier = modifier.accessibilityModifier(accessibility)
        when (axis) {
            A2uiBasicCatalogV1.Divider.Axis.Horizontal -> MioDivider(modifier = resolvedModifier)
            A2uiBasicCatalogV1.Divider.Axis.Vertical -> {
                val color = LocalSurfaceEngine.current.dividerColor()
                Box(
                    modifier = resolvedModifier
                        .fillMaxHeight()
                        .width(MaterialTheme.mioBorders.hairline)
                        .surface(dataTrackSurface(color), RectangleShape),
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
internal object MioA2uiChoicePicker : A2uiBasicCatalogV1.ChoicePicker {
    @Composable
    override fun A2uiComponentScope.TypedContent(
        label: String?,
        options: List<A2uiBasicCatalogV1.ChoicePicker.Option>,
        value: List<String>,
        variant: A2uiBasicCatalogV1.ChoicePicker.Variant,
        displayStyle: A2uiBasicCatalogV1.ChoicePicker.DisplayStyle,
        filterable: Boolean,
        onValueChange: (List<String>) -> Unit,
        enabled: Boolean,
        accessibility: A2uiBasicCatalogV1.AccessibilityAttributes?,
        checks: List<A2uiBasicCatalogV1.CheckRule>,
        modifier: Modifier,
    ) {
        var filterQuery by rememberSaveable { mutableStateOf("") }
        val selectedSet = remember(value) { value.toSet() }
        val filteredOptions = remember(options, filterQuery, filterable) {
            val q = filterQuery.trim()
            if (!filterable || q.isEmpty()) {
                options
            } else {
                options.filter { it.label.contains(q, ignoreCase = true) || it.value.contains(q, ignoreCase = true) }
            }
        }
        val toggleOption: (String) -> Unit = { optionValue ->
            val next = when (variant) {
                A2uiBasicCatalogV1.ChoicePicker.Variant.MutuallyExclusive -> listOf(optionValue)
                A2uiBasicCatalogV1.ChoicePicker.Variant.MultipleSelection -> {
                    if (optionValue in selectedSet) {
                        value.filterNot { it == optionValue }
                    } else {
                        value + optionValue
                    }
                }
            }
            onValueChange(next)
        }
        val error = checks.firstOrNull { !it.condition }?.message

        Column(
            modifier = modifier
                .fillMaxWidth()
                .accessibilityModifier(accessibility),
            verticalArrangement = Arrangement.spacedBy(MaterialTheme.mioSpacing.s),
        ) {
            if (!label.isNullOrBlank()) {
                Text(
                    text = label,
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.styleColors.colorScheme.onSurface,
                )
            }
            if (filterable) {
                EditorTextField(
                    label = null,
                    value = filterQuery,
                    onValueChange = { filterQuery = it },
                    placeholder = "筛选选项",
                    enabled = enabled,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            when (displayStyle) {
                A2uiBasicCatalogV1.ChoicePicker.DisplayStyle.Chips -> {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(MaterialTheme.mioSpacing.s),
                        verticalArrangement = Arrangement.spacedBy(MaterialTheme.mioSpacing.xs),
                    ) {
                        filteredOptions.forEach { option ->
                            MioChip(
                                selected = option.value in selectedSet,
                                onClick = { toggleOption(option.value) },
                                enabled = enabled,
                                label = {
                                    Text(
                                        text = option.label,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                },
                            )
                        }
                    }
                }
                A2uiBasicCatalogV1.ChoicePicker.DisplayStyle.Checkbox -> {
                    val isSingle = variant == A2uiBasicCatalogV1.ChoicePicker.Variant.MutuallyExclusive
                    Column(verticalArrangement = Arrangement.spacedBy(MaterialTheme.mioSpacing.xxs)) {
                        filteredOptions.forEach { option ->
                            val isSelected = option.value in selectedSet
                            val rowModifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = A2uiRowMinHeight)
                                .clip(MaterialTheme.mioShapes.control)
                                .then(
                                    if (isSingle) {
                                        Modifier.selectable(
                                            selected = isSelected,
                                            enabled = enabled,
                                            role = Role.RadioButton,
                                            onClick = { toggleOption(option.value) },
                                        )
                                    } else {
                                        Modifier.toggleable(
                                            value = isSelected,
                                            enabled = enabled,
                                            role = Role.Checkbox,
                                            onValueChange = { toggleOption(option.value) },
                                        )
                                    },
                                )
                                .padding(vertical = MaterialTheme.mioSpacing.xs)
                            Row(
                                modifier = rowModifier,
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(MaterialTheme.mioSpacing.s),
                            ) {
                                if (isSingle) {
                                    MioRadioButton(selected = isSelected, onClick = null, enabled = enabled)
                                } else {
                                    MioCheckbox(checked = isSelected, onCheckedChange = null, enabled = enabled)
                                }
                                Text(
                                    text = option.label,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = if (enabled) {
                                        MaterialTheme.styleColors.colorScheme.onSurface
                                    } else {
                                        MaterialTheme.styleColors.colorScheme.onSurfaceVariant
                                    },
                                    modifier = Modifier.weight(1f),
                                )
                            }
                        }
                    }
                }
            }
            if (!error.isNullOrBlank()) {
                A2uiValidationErrorText(error)
            }
        }
    }
}

internal object MioA2uiModal : A2uiBasicCatalogV1.Modal {
    @Composable
    override fun A2uiComponentScope.TypedContent(
        triggerId: String,
        contentId: String,
        accessibility: A2uiBasicCatalogV1.AccessibilityAttributes?,
        modifier: Modifier,
    ) {
        var isDialogOpen by rememberSaveable { mutableStateOf(false) }
        ProvideActionInterceptor(
            onIntercept = {
                isDialogOpen = true
                true
            },
        ) {
            Box(
                modifier = modifier.clickable(onClick = { isDialogOpen = true }),
            ) {
                A2uiObservedChild(triggerId)
            }
        }
        if (isDialogOpen) {
            MioSurfaceDialog(
                onDismissRequest = { isDialogOpen = false },
                modifier = Modifier
                    .padding(horizontal = Dimens.pageSideInset)
                    .widthIn(min = Dimens.dialogMinWidth, max = A2uiModalMaxWidth)
                    .fillMaxWidth(),
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                        .padding(A2uiModalContentPadding)
                        .accessibilityModifier(accessibility),
                ) {
                    A2uiObservedChild(contentId)
                }
            }
        }
    }
}

@Composable
private fun A2uiComponentScope.A2uiObservedChild(childId: String) {
    when (val state = observeA2uiComponentState(childId)) {
        is A2uiComponentState.Success -> A2uiComponent(state.component)
        is A2uiComponentState.Error -> A2uiValidationErrorText(state.exception.message ?: "内容加载失败")
        else -> MioCircularProgressIndicator(modifier = Modifier.size(MaterialTheme.mioIcons.md))
    }
}

@Composable
private fun A2uiValidationErrorText(message: String) {
    Text(
        text = message,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.styleColors.colorScheme.error,
        modifier = Modifier.padding(top = MaterialTheme.mioSpacing.xxs),
    )
}

internal fun sanitizeA2uiSliderRange(min: Float, max: Float, value: Float): Triple<Float, Float, Float> {
    val safeMin = if (min.isFinite()) min else 0f
    val rawMax = if (max.isFinite() && max > safeMin) max else safeMin + 1f
    val (finalMin, finalMax) = if ((rawMax - safeMin).isFinite() && rawMax > safeMin) {
        safeMin to rawMax
    } else {
        0f to 1f
    }
    val clamped = (if (value.isFinite()) value else finalMin).coerceIn(finalMin, finalMax)
    return Triple(finalMin, finalMax, clamped)
}

private fun formatA2uiSliderValue(value: Float): String {
    val rounded = value.roundToInt()
    return if (abs(value - rounded) < A2uiSliderIntegerEpsilon) {
        rounded.toString()
    } else {
        String.format(Locale.US, "%.1f", value)
    }
}
