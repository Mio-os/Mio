package com.mine.mio.core.designsystem.theme.style.packs.debug.brutalist

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mine.mio.core.designsystem.theme.mioSpacing
import com.mine.mio.core.designsystem.theme.style.LocalMioStyleKit
import com.mine.mio.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.mio.core.designsystem.theme.style.StyleSettingSections
import com.mine.mio.core.designsystem.theme.style.StyleTuningParam
import com.mine.mio.core.designsystem.theme.style.StyleTuningSchema
import com.mine.mio.core.designsystem.theme.style.SurfaceSlot
import com.mine.mio.core.designsystem.theme.style.mioCodeFontFamily
import com.mine.mio.core.designsystem.theme.style.packs.debug.DevBrutalistControlRenderer
import com.mine.mio.core.designsystem.theme.style.packs.debug.currentBrutalistBorderWidth
import com.mine.mio.core.designsystem.theme.style.snapFloat
import com.mine.mio.core.designsystem.theme.style.surface
import com.mine.mio.core.designsystem.theme.style.withFocusedStroke
import com.mine.mio.core.designsystem.theme.styleColors
import com.mine.mio.core.designsystem.theme.textColors
import com.mine.mio.core.model.StyleTuningValue
import kotlinx.coroutines.launch
import java.math.BigDecimal
import kotlin.math.roundToInt

private val BrutalistCompactFieldFocusBorder = 3.dp
private val BrutalistCompactFieldMinHeight = 36.dp
private val BrutalistCompactFieldPadH = 12.dp
private val BrutalistCompactFieldFontSize = 13.sp

private val BrutalistDetailTitleStart = 4.dp
private val BrutalistDetailActionPadH = 12.dp

private val BrutalistTuningPanelPadding = 16.dp
private val BrutalistTuningResetPadH = 12.dp
private val BrutalistTuningResetPadV = 4.dp
private const val BrutalistMaxSliderSteps = 100

@Composable
internal fun DevBrutalistCompactTextFieldImpl(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    modifier: Modifier,
    monospace: Boolean,
    onFocus: () -> Unit,
) {
    val state = rememberTextFieldState(initialText = value, initialSelection = TextRange.Zero)
    val scrollState = rememberScrollState()
    var focused by remember { mutableStateOf(false) }
    val bringer = remember { BringIntoViewRequester() }
    val scope = rememberCoroutineScope()
    val latestOnValueChange by rememberUpdatedState(onValueChange)
    var lastSynced by remember { mutableStateOf(state.text.toString()) }

    LaunchedEffect(value) {
        if (value != state.text.toString()) {
            lastSynced = value
            state.edit {
                replace(0, length, value)
                selection = if (focused) TextRange(value.length) else TextRange.Zero
            }
        }
    }
    LaunchedEffect(Unit) {
        snapshotFlow { state.text.toString() }.collect { text ->
            if (text != lastSynced) {
                lastSynced = text
                latestOnValueChange(text)
            }
        }
    }

    val kit = LocalMioStyleKit.current
    val scheme = MaterialTheme.styleColors.colorScheme
    val textStyle = TextStyle(
        fontFamily = if (monospace) MaterialTheme.mioCodeFontFamily else kit.tokens.typography.fontFamily,
        fontSize = BrutalistCompactFieldFontSize,
        color = scheme.onSurface,
    )

    BasicTextField(
        state = state,
        lineLimits = TextFieldLineLimits.SingleLine,
        scrollState = scrollState,
        textStyle = textStyle,
        cursorBrush = SolidColor(scheme.primary),
        modifier = modifier
            .bringIntoViewRequester(bringer)
            .onFocusChanged {
                focused = it.isFocused
                if (it.isFocused) {
                    onFocus()
                    scope.launch { bringer.bringIntoView() }
                }
            },
        decorator = { innerTextField ->
            val baseStyle = LocalSurfaceEngine.current.surface(SurfaceSlot.ControlInset, null)
            val focusStroke = maxOf(BrutalistCompactFieldFocusBorder, currentBrutalistBorderWidth())
            val effectiveStyle = if (focused) {
                baseStyle.withFocusedStroke(
                    strokeColor = scheme.primary,
                    minWidth = focusStroke,
                    fallbackHairline = kit.borders.hairline,
                )
            } else {
                baseStyle
            }
            Box(
                modifier = Modifier
                    .surface(effectiveStyle, RectangleShape, hazeState = null)
                    .defaultMinSize(minHeight = BrutalistCompactFieldMinHeight)
                    .padding(horizontal = BrutalistCompactFieldPadH),
                contentAlignment = Alignment.CenterStart,
            ) {
                if (state.text.isEmpty()) {
                    Text(
                        text = placeholder,
                        style = textStyle,
                        color = MaterialTheme.textColors.secondary,
                    )
                }
                innerTextField()
            }
        },
    )
}

@Composable
internal fun DevBrutalistDetailSectionImpl(
    title: String,
    actionLabel: String?,
    onAction: () -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(MaterialTheme.mioSpacing.xs)) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth().padding(start = BrutalistDetailTitleStart),
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                color = MaterialTheme.textColors.link,
                modifier = Modifier.weight(1f),
            )
            if (actionLabel != null) {
                DevBrutalistControlRenderer.TextButton(
                    onClick = onAction,
                    contentPadding = PaddingValues(horizontal = BrutalistDetailActionPadH, vertical = 0.dp),
                ) {
                    Text(actionLabel, style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold))
                }
            }
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .surface(LocalSurfaceEngine.current.surface(SurfaceSlot.Card, null), RectangleShape, hazeState = null),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(MaterialTheme.mioSpacing.l),
                verticalArrangement = Arrangement.spacedBy(MaterialTheme.mioSpacing.m),
                content = content,
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun DevBrutalistStyleTuningPanelImpl(
    schema: StyleTuningSchema,
    values: Map<String, StyleTuningValue>,
    onValueChange: (key: String, value: StyleTuningValue) -> Unit,
    onReset: () -> Unit,
    modifier: Modifier,
    title: String,
) {
    if (schema.isEmpty()) return

    val sanitized = remember(schema, values) { schema.sanitize(values) }
    val customized = remember(schema, sanitized) { schema.isCustomizedSanitized(sanitized) }
    val cardStyle = LocalSurfaceEngine.current.surface(SurfaceSlot.Card, null)

    Box(
        modifier = modifier
            .fillMaxWidth()
            .testTag("style_tuning_panel")
            .surface(cardStyle, RectangleShape, hazeState = null),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(BrutalistTuningPanelPadding),
            verticalArrangement = Arrangement.spacedBy(MaterialTheme.mioSpacing.m),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(MaterialTheme.mioSpacing.s),
                ) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                        color = MaterialTheme.textColors.primary,
                    )
                    if (customized) {
                        DevBrutalistControlRenderer.ValuePill(text = "已微调")
                    }
                }
                DevBrutalistControlRenderer.TonalButton(
                    onClick = onReset,
                    enabled = customized,
                    contentPadding = PaddingValues(horizontal = BrutalistTuningResetPadH, vertical = BrutalistTuningResetPadV),
                    modifier = Modifier.testTag("style_tuning_reset"),
                ) {
                    Text(text = "恢复默认", style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold))
                }
            }

            val groupedParams = remember(schema) { brutalistGroupParamsBySection(schema.params) }
            for ((sectionKey, sectionParams) in groupedParams) {
                val sectionTitle = brutalistTuningSectionLabel(sectionKey)
                if (sectionTitle != null) {
                    Text(
                        text = sectionTitle,
                        style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                        color = MaterialTheme.textColors.link,
                        modifier = Modifier
                            .padding(top = MaterialTheme.mioSpacing.xs)
                            .testTag("style_tuning_section_$sectionKey"),
                    )
                }
                for (param in sectionParams) {
                    when (param) {
                        is StyleTuningParam.FloatRange -> DevBrutalistFloatRangeItem(
                            param = param,
                            value = (sanitized[param.key] as StyleTuningValue.FloatVal).value,
                            onValueChange = { next ->
                                onValueChange(param.key, StyleTuningValue.FloatVal(snapFloat(param, next)))
                            },
                        )
                        is StyleTuningParam.BooleanToggle -> DevBrutalistBooleanToggleItem(
                            param = param,
                            checked = (sanitized[param.key] as StyleTuningValue.BoolVal).value,
                            onCheckedChange = { next ->
                                onValueChange(param.key, StyleTuningValue.BoolVal(next))
                            },
                        )
                        is StyleTuningParam.EnumChoice -> DevBrutalistEnumChoiceItem(
                            param = param,
                            selected = (sanitized[param.key] as StyleTuningValue.TextVal).value,
                            onSelect = { next ->
                                onValueChange(param.key, StyleTuningValue.TextVal(next))
                            },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun DevBrutalistFloatRangeItem(
    param: StyleTuningParam.FloatRange,
    value: Float,
    onValueChange: (Float) -> Unit,
) {
    val steps = remember(param.min, param.max, param.step) {
        (((param.max - param.min) / param.step).roundToInt() - 1).coerceIn(0, BrutalistMaxSliderSteps)
    }
    Column(verticalArrangement = Arrangement.spacedBy(MaterialTheme.mioSpacing.xs)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(text = param.label, style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Bold), color = MaterialTheme.textColors.primary)
            Text(text = brutalistFormatTuningFloat(param, value), style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold), color = MaterialTheme.textColors.secondary)
        }
        if (param.description.isNotBlank()) {
            Text(text = param.description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.textColors.secondary)
        }
        DevBrutalistControlRenderer.Slider(
            value = value,
            onValueChange = onValueChange,
            valueRange = param.min..param.max,
            steps = steps,
            modifier = Modifier.fillMaxWidth().testTag("style_tuning_slider_${param.key}"),
        )
    }
}

@Composable
private fun DevBrutalistBooleanToggleItem(
    param: StyleTuningParam.BooleanToggle,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Column(
            modifier = Modifier.weight(1f).padding(end = MaterialTheme.mioSpacing.m),
            verticalArrangement = Arrangement.spacedBy(MaterialTheme.mioSpacing.xxs),
        ) {
            Text(text = param.label, style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Bold), color = MaterialTheme.textColors.primary)
            if (param.description.isNotBlank()) {
                Text(text = param.description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.textColors.secondary)
            }
        }
        DevBrutalistControlRenderer.Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            modifier = Modifier.testTag("style_tuning_toggle_${param.key}"),
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DevBrutalistEnumChoiceItem(
    param: StyleTuningParam.EnumChoice,
    selected: String,
    onSelect: (String) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(MaterialTheme.mioSpacing.xs)) {
        Text(text = param.label, style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Bold), color = MaterialTheme.textColors.primary)
        if (param.description.isNotBlank()) {
            Text(text = param.description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.textColors.secondary)
        }
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(MaterialTheme.mioSpacing.s),
            verticalArrangement = Arrangement.spacedBy(MaterialTheme.mioSpacing.xs),
        ) {
            for ((optionKey, optionLabel) in param.options) {
                DevBrutalistControlRenderer.Chip(
                    selected = optionKey == selected,
                    onClick = { onSelect(optionKey) },
                    label = { Text(optionLabel) },
                    modifier = Modifier.testTag("style_tuning_enum_${param.key}_$optionKey"),
                )
            }
        }
    }
}

private fun brutalistFormatTuningFloat(param: StyleTuningParam.FloatRange, value: Float): String {
    if (param.unit.isNotEmpty()) return "${brutalistFormatCleanNumber(value)}${param.unit}"
    if (param.min >= 0f && param.max <= 1f && param.step < 1f) return "${(value * 100f).roundToInt()}%"
    return brutalistFormatCleanNumber(value)
}

private fun brutalistFormatCleanNumber(value: Float): String {
    if (!value.isFinite()) return value.toString()
    val decimal = if (value == 0f) BigDecimal.ZERO else BigDecimal(value.toString()).stripTrailingZeros()
    return decimal.toPlainString()
}

private fun brutalistGroupParamsBySection(params: List<StyleTuningParam>): List<Pair<String, List<StyleTuningParam>>> {
    val buckets = LinkedHashMap<String, MutableList<StyleTuningParam>>()
    for (param in params) {
        buckets.getOrPut(param.section.trim()) { mutableListOf() }.add(param)
    }
    return buckets.entries.map { it.key to it.value }
}

private fun brutalistTuningSectionLabel(section: String): String? = when (section) {
    "" -> null
    StyleSettingSections.SURFACE -> "表面与材质"
    StyleSettingSections.CHAT -> "聊天舞台"
    StyleSettingSections.MOTION -> "动效与交互"
    StyleSettingSections.DISPLAY -> "显示选项"
    else -> section
}
