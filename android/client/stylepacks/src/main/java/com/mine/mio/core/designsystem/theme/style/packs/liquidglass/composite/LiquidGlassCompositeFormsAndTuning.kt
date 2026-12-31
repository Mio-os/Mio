package com.mine.mio.core.designsystem.theme.style.packs.liquidglass.composite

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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontStyle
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
import com.mine.mio.core.designsystem.theme.style.packs.liquidglass.LiquidGlassControlRenderer
import com.mine.mio.core.designsystem.theme.style.snapFloat
import com.mine.mio.core.designsystem.theme.style.surface
import com.mine.mio.core.designsystem.theme.style.withFocusedStroke
import com.mine.mio.core.designsystem.theme.styleColors
import com.mine.mio.core.designsystem.theme.textColors
import com.mine.mio.core.model.StyleTuningValue
import kotlinx.coroutines.launch
import java.math.BigDecimal
import kotlin.math.roundToInt

private val LgCompactFieldFocusBorder = 1.dp
private val LgCompactFieldCorner = 10.dp
private val LgCompactFieldMinHeight = 36.dp
private val LgCompactFieldPadH = 12.dp
private val LgCompactFieldFontSize = 13.sp

private val LgDetailTitleStart = 12.dp
private val LgDetailActionPadH = 12.dp

private val LgTuningPanelPadding = 16.dp
private val LgTuningResetPadH = 12.dp
private val LgTuningResetPadV = 4.dp
private const val LgMaxSliderSteps = 100

@Composable
internal fun LiquidGlassCompactTextFieldImpl(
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
        fontSize = LgCompactFieldFontSize,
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
            val fieldShape = kit.shapes.shapeFor(LgCompactFieldCorner)
            val baseStyle = LocalSurfaceEngine.current.surface(SurfaceSlot.ControlInset, null)
            val effectiveStyle = if (focused) {
                baseStyle.withFocusedStroke(
                    strokeColor = scheme.primary,
                    minWidth = LgCompactFieldFocusBorder,
                    fallbackHairline = kit.borders.hairline,
                )
            } else {
                baseStyle
            }
            Box(
                modifier = Modifier
                    .surface(effectiveStyle, fieldShape)
                    .clip(fieldShape)
                    .defaultMinSize(minHeight = LgCompactFieldMinHeight)
                    .padding(horizontal = LgCompactFieldPadH),
                contentAlignment = Alignment.CenterStart,
            ) {
                if (state.text.isEmpty()) {
                    Text(
                        text = placeholder,
                        style = textStyle.copy(fontStyle = FontStyle.Italic),
                        color = MaterialTheme.textColors.secondary,
                    )
                }
                innerTextField()
            }
        },
    )
}

@Composable
internal fun LiquidGlassDetailSectionImpl(
    title: String,
    actionLabel: String?,
    onAction: () -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(MaterialTheme.mioSpacing.xs)) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth().padding(start = LgDetailTitleStart),
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.textColors.link,
                modifier = Modifier.weight(1f),
            )
            if (actionLabel != null) {
                LiquidGlassControlRenderer.TextButton(
                    onClick = onAction,
                    contentPadding = PaddingValues(horizontal = LgDetailActionPadH, vertical = 0.dp),
                ) {
                    Text(actionLabel, style = MaterialTheme.typography.labelLarge)
                }
            }
        }
        val shapes = LocalMioStyleKit.current.shapes
        val sectionShape = shapes.shapeFor(shapes.groupOuterCorner)
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .surface(LocalSurfaceEngine.current.surface(SurfaceSlot.Card, null), sectionShape),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(sectionShape)
                    .padding(MaterialTheme.mioSpacing.l),
                verticalArrangement = Arrangement.spacedBy(MaterialTheme.mioSpacing.m),
                content = content,
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun LiquidGlassStyleTuningPanelImpl(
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
    val shapes = LocalMioStyleKit.current.shapes
    val panelShape = shapes.shapeFor(shapes.groupOuterCorner)
    val cardStyle = LocalSurfaceEngine.current.surface(SurfaceSlot.Card, null)

    Box(
        modifier = modifier
            .fillMaxWidth()
            .testTag("style_tuning_panel")
            .surface(cardStyle, panelShape),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(LgTuningPanelPadding),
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
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.textColors.primary,
                    )
                    if (customized) {
                        LiquidGlassControlRenderer.ValuePill(text = "已微调")
                    }
                }
                LiquidGlassControlRenderer.TonalButton(
                    onClick = onReset,
                    enabled = customized,
                    contentPadding = PaddingValues(horizontal = LgTuningResetPadH, vertical = LgTuningResetPadV),
                    modifier = Modifier.testTag("style_tuning_reset"),
                ) {
                    Text(text = "恢复默认", style = MaterialTheme.typography.labelMedium)
                }
            }

            val groupedParams = remember(schema) { lgGroupParamsBySection(schema.params) }
            for ((sectionKey, sectionParams) in groupedParams) {
                val sectionTitle = lgTuningSectionLabel(sectionKey)
                if (sectionTitle != null) {
                    Text(
                        text = sectionTitle,
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.textColors.link,
                        modifier = Modifier
                            .padding(top = MaterialTheme.mioSpacing.xs)
                            .testTag("style_tuning_section_$sectionKey"),
                    )
                }
                for (param in sectionParams) {
                    when (param) {
                        is StyleTuningParam.FloatRange -> LiquidGlassFloatRangeItem(
                            param = param,
                            value = (sanitized[param.key] as StyleTuningValue.FloatVal).value,
                            onValueChange = { next ->
                                onValueChange(param.key, StyleTuningValue.FloatVal(snapFloat(param, next)))
                            },
                        )
                        is StyleTuningParam.BooleanToggle -> LiquidGlassBooleanToggleItem(
                            param = param,
                            checked = (sanitized[param.key] as StyleTuningValue.BoolVal).value,
                            onCheckedChange = { next ->
                                onValueChange(param.key, StyleTuningValue.BoolVal(next))
                            },
                        )
                        is StyleTuningParam.EnumChoice -> LiquidGlassEnumChoiceItem(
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
private fun LiquidGlassFloatRangeItem(
    param: StyleTuningParam.FloatRange,
    value: Float,
    onValueChange: (Float) -> Unit,
) {
    val steps = remember(param.min, param.max, param.step) {
        (((param.max - param.min) / param.step).roundToInt() - 1).coerceIn(0, LgMaxSliderSteps)
    }
    Column(verticalArrangement = Arrangement.spacedBy(MaterialTheme.mioSpacing.xs)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(text = param.label, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.textColors.primary)
            Text(text = lgFormatTuningFloat(param, value), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.textColors.secondary)
        }
        if (param.description.isNotBlank()) {
            Text(text = param.description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.textColors.secondary)
        }
        LiquidGlassControlRenderer.Slider(
            value = value,
            onValueChange = onValueChange,
            valueRange = param.min..param.max,
            steps = steps,
            modifier = Modifier.fillMaxWidth().testTag("style_tuning_slider_${param.key}"),
        )
    }
}

@Composable
private fun LiquidGlassBooleanToggleItem(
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
            Text(text = param.label, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.textColors.primary)
            if (param.description.isNotBlank()) {
                Text(text = param.description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.textColors.secondary)
            }
        }
        LiquidGlassControlRenderer.Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            modifier = Modifier.testTag("style_tuning_toggle_${param.key}"),
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun LiquidGlassEnumChoiceItem(
    param: StyleTuningParam.EnumChoice,
    selected: String,
    onSelect: (String) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(MaterialTheme.mioSpacing.xs)) {
        Text(text = param.label, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.textColors.primary)
        if (param.description.isNotBlank()) {
            Text(text = param.description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.textColors.secondary)
        }
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(MaterialTheme.mioSpacing.s),
            verticalArrangement = Arrangement.spacedBy(MaterialTheme.mioSpacing.xs),
        ) {
            for ((optionKey, optionLabel) in param.options) {
                LiquidGlassControlRenderer.Chip(
                    selected = optionKey == selected,
                    onClick = { onSelect(optionKey) },
                    label = { Text(optionLabel) },
                    modifier = Modifier.testTag("style_tuning_enum_${param.key}_$optionKey"),
                )
            }
        }
    }
}

private fun lgFormatTuningFloat(param: StyleTuningParam.FloatRange, value: Float): String {
    if (param.unit.isNotEmpty()) return "${lgFormatCleanNumber(value)}${param.unit}"
    if (param.min >= 0f && param.max <= 1f && param.step < 1f) return "${(value * 100f).roundToInt()}%"
    return lgFormatCleanNumber(value)
}

private fun lgFormatCleanNumber(value: Float): String {
    if (!value.isFinite()) return value.toString()
    val decimal = if (value == 0f) BigDecimal.ZERO else BigDecimal(value.toString()).stripTrailingZeros()
    return decimal.toPlainString()
}

private fun lgGroupParamsBySection(params: List<StyleTuningParam>): List<Pair<String, List<StyleTuningParam>>> {
    val buckets = LinkedHashMap<String, MutableList<StyleTuningParam>>()
    for (param in params) {
        buckets.getOrPut(param.section.trim()) { mutableListOf() }.add(param)
    }
    return buckets.entries.map { it.key to it.value }
}

private fun lgTuningSectionLabel(section: String): String? = when (section) {
    "" -> null
    StyleSettingSections.SURFACE -> "表面与材质"
    StyleSettingSections.CHAT -> "聊天舞台"
    StyleSettingSections.MOTION -> "动效与交互"
    StyleSettingSections.DISPLAY -> "显示选项"
    else -> section
}
