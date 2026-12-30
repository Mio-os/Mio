package com.mine.mio.core.comfyeditor

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.mine.mio.core.comfy.ComfyField
import com.mine.mio.core.comfy.ComfyParameter
import com.mine.mio.core.comfy.ComfyWorkflow
import com.mine.mio.core.comfy.WorkflowImport
import com.mine.mio.core.designsystem.component.EditorTextField
import com.mine.mio.core.designsystem.component.MioDivider
import com.mine.mio.core.designsystem.component.MioSwitch
import com.mine.mio.core.designsystem.component.MioTextButton
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.mio.core.designsystem.theme.style.SurfaceSlot
import com.mine.mio.core.designsystem.theme.style.mioShapes
import com.mine.mio.core.designsystem.theme.style.surface
import com.mine.mio.core.designsystem.theme.styleColors
import com.mine.mio.core.designsystem.theme.textColors
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.longOrNull
import kotlin.math.round

private val ParameterKeyPattern = Regex("[a-zA-Z_][a-zA-Z0-9_]*")
private val StepButtonSize = 36.dp

@Composable
internal fun ExposeParameterInlineEditor(
    doc: ComfyWorkflow,
    nodeId: String,
    fieldName: String,
    value: JsonPrimitive,
    choices: List<String>,
    exposed: ComfyParameter?,
    onSave: (ComfyWorkflow) -> Unit,
) {
    val target = ComfyField(nodeId, fieldName)
    val kind = when {
        doc.type(nodeId) == "LoadImage" && fieldName == "image" -> "image"
        value.isString -> "string"
        value.booleanOrNull != null -> "boolean"
        value.longOrNull != null -> "integer"
        else -> "number"
    }
    var keyName by remember(exposed, fieldName) {
        mutableStateOf(
            exposed?.key ?: when {
                fieldName == "text" -> "prompt"
                kind == "image" -> "first_frame"
                else -> fieldName
            },
        )
    }
    var desc by remember(exposed) { mutableStateOf(exposed?.description.orEmpty()) }
    var required by remember(exposed) { mutableStateOf(exposed?.required ?: true) }
    fun without() = doc.parameters.mapNotNull { p ->
        val left = p.targets - target
        if (left.isEmpty()) null else p.copy(targets = left)
    }
    val same = without().find { it.key == keyName }
    val canSave = keyName.matches(ParameterKeyPattern) && (same == null || same.type == kind)

    Column(verticalArrangement = Arrangement.spacedBy(Dimens.spacingS)) {
        MioDivider(color = MaterialTheme.styleColors.colorScheme.outlineVariant.copy(alpha = 0.5f))
        EditorTextField(label = "调用参数名", value = keyName, onValueChange = { keyName = it })
        EditorTextField(label = "参数说明", value = desc, onValueChange = { desc = it })
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text("调用时必填", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.textColors.secondary)
            MioSwitch(checked = required, onCheckedChange = { required = it })
        }
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            if (exposed != null) {
                MioTextButton(onClick = { onSave(doc.copy(parameters = without())) }) {
                    Text("取消暴露", color = MaterialTheme.textColors.danger)
                }
            }
            MioTextButton(
                enabled = canSave,
                onClick = {
                    val param = ComfyParameter(
                        key = keyName,
                        type = kind,
                        targets = same?.targets.orEmpty() + target,
                        required = required,
                        default = if (required || kind == "image") null else value,
                        description = desc,
                        choices = choices,
                    )
                    onSave(doc.copy(parameters = without().filterNot { it.key == keyName } + param))
                },
            ) { Text("保存映射") }
        }
    }
}

@Composable
internal fun NumericParamEditor(
    raw: String,
    isInt: Boolean,
    step: Double,
    onRawChange: (String) -> Unit,
    onStep: (Double) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Dimens.spacingS),
    ) {
        StepCircleButton(label = "−", onClick = { onStep(-step) })
        EditorTextField(
            label = null,
            value = raw,
            onValueChange = onRawChange,
            keyboardType = if (isInt) KeyboardType.Number else KeyboardType.Decimal,
            modifier = Modifier.weight(1f),
        )
        StepCircleButton(label = "+", onClick = { onStep(step) })
    }
}

@Composable
private fun StepCircleButton(label: String, onClick: () -> Unit) {
    val colors = MaterialTheme.styleColors.colorScheme
    val shape = MaterialTheme.mioShapes.pill
    Box(
        modifier = Modifier
            .size(StepButtonSize)
            .surface(LocalSurfaceEngine.current.surface(SurfaceSlot.ControlRaised), shape)
            .clip(shape)
            .clickable(role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, style = MaterialTheme.typography.titleMedium, color = colors.onSurface)
    }
}

internal fun applyStep(value: JsonPrimitive, delta: Double): JsonPrimitive? {
    value.longOrNull?.let { current ->
        return JsonPrimitive((current + delta.toLong()).coerceAtLeast(0L))
    }
    val current = value.doubleOrNull ?: return null
    val next = round((current + delta) * 1000.0) / 1000.0
    return JsonPrimitive(next)
}

@Preview(showBackground = true)
@Composable
private fun ExposeParameterInlineEditorPreview() {
    val graph = remember { WorkflowImport.read("""{"1":{"class_type":"KSampler","inputs":{"steps":20}}}""") }
    MioTheme {
        ExposeParameterInlineEditor(graph, "1", "steps", JsonPrimitive(20), emptyList(), null) {}
    }
}
