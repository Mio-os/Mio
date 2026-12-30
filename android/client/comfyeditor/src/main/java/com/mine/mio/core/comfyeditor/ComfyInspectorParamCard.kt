package com.mine.mio.core.comfyeditor

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.mine.mio.core.comfy.ComfyField
import com.mine.mio.core.comfy.ComfyWorkflow
import com.mine.mio.core.comfy.WorkflowImport
import com.mine.mio.core.designsystem.component.EditorTextField
import com.mine.mio.core.designsystem.component.MioSwitch
import com.mine.mio.core.designsystem.motion.LocalReducedMotion
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.mioSpacing
import com.mine.mio.core.designsystem.theme.style.LocalMioStyleKit
import com.mine.mio.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.mio.core.designsystem.theme.style.MotionParadigm
import com.mine.mio.core.designsystem.theme.style.SurfaceSlot
import com.mine.mio.core.designsystem.theme.style.mioCodeFontFamily
import com.mine.mio.core.designsystem.theme.style.mioShapes
import com.mine.mio.core.designsystem.theme.style.mioTween
import com.mine.mio.core.designsystem.theme.style.surface
import com.mine.mio.core.designsystem.theme.styleColors
import com.mine.mio.core.designsystem.theme.textColors
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.longOrNull

private val ParamExposePadH = 9.dp
private val ParamCardCorner = 12.dp
private const val ExposeExpandTransitionMillis = 180

@Composable
internal fun ComfyInspectorParamCard(
    doc: ComfyWorkflow,
    nodeId: String,
    fieldName: String,
    value: JsonPrimitive,
    definition: JsonObject?,
    highlighted: Boolean,
    change: (ComfyWorkflow) -> Unit,
) {
    val metadata = remember(definition, fieldName) { ComfyCatalogMeta.fieldMetadata(definition, fieldName) }
    val choices = remember(metadata) { ComfyCatalogMeta.fieldChoices(metadata) }
    val target = ComfyField(nodeId, fieldName)
    val exposed = doc.parameters.find { target in it.targets }
    var expandExpose by remember(nodeId, fieldName) { mutableStateOf(false) }
    val shape = LocalMioStyleKit.current.shapes.shapeFor(ParamCardCorner)
    val label = ComfyCatalogMeta.fieldDisplayName(fieldName)
    val cardStyle = LocalSurfaceEngine.current.surface(
        if (highlighted) SurfaceSlot.CardSelected else SurfaceSlot.Card,
    )
    val selectedFg = LocalMioStyleKit.current.controlRenderer.selectedCardContentColor()

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .surface(cardStyle, shape),
    ) {
        CompositionLocalProvider(
            LocalContentColor provides if (highlighted) selectedFg else MaterialTheme.textColors.primary,
        ) {
            Column(
                modifier = Modifier.padding(MaterialTheme.mioSpacing.m),
                verticalArrangement = Arrangement.spacedBy(Dimens.spacingS),
            ) {
                ParamCardHeader(
                    label = label,
                    fieldName = fieldName,
                    exposedKey = exposed?.key,
                    expanded = expandExpose,
                    highlighted = highlighted,
                    onToggleExpose = { expandExpose = !expandExpose },
                )
                ParamValueEditor(
                    doc = doc,
                    nodeId = nodeId,
                    fieldName = fieldName,
                    label = label,
                    value = value,
                    metadata = metadata,
                    choices = choices,
                    highlighted = highlighted,
                    change = change,
                )
                val instant = LocalReducedMotion.current ||
                    LocalMioStyleKit.current.tokens.motion.paradigm == MotionParadigm.Instant
                AnimatedVisibility(
                    visible = expandExpose,
                    enter = if (instant) {
                        EnterTransition.None
                    } else {
                        expandVertically(mioTween(ExposeExpandTransitionMillis)) + fadeIn(mioTween(ExposeExpandTransitionMillis))
                    },
                    exit = if (instant) {
                        ExitTransition.None
                    } else {
                        shrinkVertically(mioTween(ExposeExpandTransitionMillis)) + fadeOut(mioTween(ExposeExpandTransitionMillis))
                    },
                ) {
                    ExposeParameterInlineEditor(
                        doc = doc,
                        nodeId = nodeId,
                        fieldName = fieldName,
                        value = value,
                        choices = choices,
                        exposed = exposed,
                        onSave = { updated ->
                            change(updated)
                            expandExpose = false
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun ParamCardHeader(
    label: String,
    fieldName: String,
    exposedKey: String?,
    expanded: Boolean,
    highlighted: Boolean,
    onToggleExpose: () -> Unit,
) {
    val selectedFg = LocalMioStyleKit.current.controlRenderer.selectedCardContentColor()
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Dimens.spacingS),
    ) {
        Row(
            modifier = Modifier.weight(1f),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(MaterialTheme.mioSpacing.sm),
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (label != fieldName) {
                Text(
                    text = fieldName,
                    style = MaterialTheme.typography.labelSmall,
                    fontFamily = MaterialTheme.mioCodeFontFamily,
                    color = if (highlighted) selectedFg.copy(alpha = 0.78f) else MaterialTheme.textColors.tertiary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        val active = exposedKey != null || expanded
        val pillShape = MaterialTheme.mioShapes.pill
        val pillStyle = LocalSurfaceEngine.current.surface(
            if (active) SurfaceSlot.CardSelected else SurfaceSlot.ControlInset,
            null,
        )
        Box(
            modifier = Modifier
                .surface(pillStyle, pillShape)
                .clip(pillShape)
                .clickable(role = Role.Button, onClick = onToggleExpose)
                .padding(horizontal = ParamExposePadH, vertical = MaterialTheme.mioSpacing.xs),
        ) {
            Text(
                text = exposedKey?.let { "对外 · $it" } ?: "对外参数",
                style = MaterialTheme.typography.labelSmall,
                color = if (active) selectedFg else MaterialTheme.textColors.secondary,
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun ParamValueEditor(
    doc: ComfyWorkflow,
    nodeId: String,
    fieldName: String,
    label: String,
    value: JsonPrimitive,
    metadata: kotlinx.serialization.json.JsonArray?,
    choices: List<String>,
    highlighted: Boolean,
    change: (ComfyWorkflow) -> Unit,
) {
    val secondaryFg = if (highlighted) {
        LocalMioStyleKit.current.controlRenderer.selectedCardContentColor().copy(alpha = 0.78f)
    } else {
        MaterialTheme.textColors.secondary
    }
    var raw by remember(value) { mutableStateOf(value.content) }
    when {
        choices.isNotEmpty() && value.isString -> ComfyChoiceField(
            label = label,
            value = raw,
            choices = choices,
            inlineExpand = true,
            onSelect = { change(doc.setInput(nodeId, fieldName, JsonPrimitive(it))) },
        )
        value.booleanOrNull != null -> Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = if (value.booleanOrNull == true) "已开启" else "已关闭",
                style = MaterialTheme.typography.bodySmall,
                color = secondaryFg,
            )
            MioSwitch(
                checked = value.booleanOrNull == true,
                onCheckedChange = { change(doc.setInput(nodeId, fieldName, JsonPrimitive(it))) },
            )
        }
        !value.isString && (value.longOrNull != null || value.doubleOrNull != null) -> NumericParamEditor(
            raw = raw,
            isInt = value.longOrNull != null,
            step = ComfyCatalogMeta.numericStep(fieldName, value.longOrNull != null, metadata),
            onRawChange = { next ->
                raw = next
                parseNumericParamPrimitive(next)?.let { change(doc.setInput(nodeId, fieldName, it)) }
            },
            onStep = { delta ->
                val stepped = applyStep(value, delta)
                if (stepped != null) change(doc.setInput(nodeId, fieldName, stepped))
            },
        )
        ComfyCatalogMeta.isMultilineField(fieldName, value, metadata) -> EditorTextField(
            label = null,
            value = raw,
            onValueChange = { next ->
                raw = next
                change(doc.setInput(nodeId, fieldName, JsonPrimitive(next)))
            },
            minLines = 3,
            maxLines = 8,
            placeholder = "输入 $label",
        )
        else -> EditorTextField(
            label = null,
            value = raw,
            onValueChange = { next ->
                raw = next
                change(doc.setInput(nodeId, fieldName, JsonPrimitive(next)))
            },
            placeholder = "输入 $label",
        )
    }
    if (doc.type(nodeId) == "KSampler" && fieldName == "seed") {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text("每次任务随机种子", style = MaterialTheme.typography.bodySmall, color = secondaryFg)
            MioSwitch(
                checked = nodeId in doc.randomSeeds,
                onCheckedChange = { checked ->
                    val seeds = if (checked) doc.randomSeeds + nodeId else doc.randomSeeds - nodeId
                    change(doc.copy(randomSeeds = seeds))
                },
            )
        }
    }
}

internal fun parseNumericParamPrimitive(raw: String): JsonPrimitive? {
    val trimmed = raw.trim()
    if (trimmed.isEmpty()) return null
    val parsed = runCatching { Json.parseToJsonElement(trimmed) }.getOrNull() as? JsonPrimitive ?: return null
    if (parsed.isString) return null
    val validLong = parsed.longOrNull != null
    val validDouble = parsed.doubleOrNull?.isFinite() == true
    return if (validLong || validDouble) parsed else null
}

@Preview(showBackground = true)
@Composable
private fun ComfyInspectorParamCardPreview() {
    val graph = remember {
        WorkflowImport.read("""{"1":{"class_type":"KSampler","inputs":{"steps":20}}}""")
    }
    MioTheme {
        Box(Modifier.padding(Dimens.pageSideInset)) {
            ComfyInspectorParamCard(
                doc = graph,
                nodeId = "1",
                fieldName = "steps",
                value = JsonPrimitive(20),
                definition = null,
                highlighted = true,
                change = {},
            )
        }
    }
}
