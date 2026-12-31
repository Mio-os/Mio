package com.mine.mio.core.comfyeditor

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.mine.mio.core.comfy.ComfyWorkflow
import com.mine.mio.core.comfy.WorkflowImport
import com.mine.mio.core.designsystem.component.CardGroup
import com.mine.mio.core.designsystem.component.EmptyStateHint
import com.mine.mio.core.designsystem.component.MioIconButton
import com.mine.mio.core.designsystem.component.MioModalBottomSheet
import com.mine.mio.core.designsystem.icon.LocalMioIconPack
import com.mine.mio.core.designsystem.icon.MioIconKey
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.extendColors
import com.mine.mio.core.designsystem.theme.mioSpacing
import com.mine.mio.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.mio.core.designsystem.theme.style.SurfaceSlot
import com.mine.mio.core.designsystem.theme.style.colorSwatchSurface
import com.mine.mio.core.designsystem.theme.style.mioCodeFontFamily
import com.mine.mio.core.designsystem.theme.style.mioShapes
import com.mine.mio.core.designsystem.theme.style.surface
import com.mine.mio.core.designsystem.theme.textColors
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import com.mine.mio.core.designsystem.theme.mioBaselines

private val InspectorMaxHeight = 560.dp
private val InspectorPortDotSize = 10.dp
private val InspectorActionIconSize = 20.dp
private val InspectorDisconnectIconSize = 18.dp

@Composable
internal fun ComfyInspectorSheet(
    state: ComfyEditorState,
    card: GraphCard,
    layout: ComfyGraphLayout,
    definitions: JsonObject,
) {
    val definition = definitions[card.type] as? JsonObject
    MioModalBottomSheet(onDismissRequest = state::closeInspector) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = InspectorMaxHeight)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = MaterialTheme.mioBaselines.pageSideInset)
                .padding(bottom = MaterialTheme.mioBaselines.pageBottomInset),
            verticalArrangement = Arrangement.spacedBy(MaterialTheme.mioSpacing.m),
        ) {
            InspectorHeader(
                card = card,
                isOutput = state.doc.output == card.id,
                onDelete = {
                    state.undo = state.doc
                    state.replace(state.doc.remove(card.id))
                    state.centerOnOpen = false
                },
            )
            if (card.inputs.isNotEmpty()) {
                InspectorConnectionsSection(
                    card = card,
                    layout = layout,
                    onDisconnect = { field -> state.disconnect(card.id, field) },
                )
            }
            ComfyInspectorParams(
                doc = state.doc,
                id = card.id,
                definition = definition,
                focusedField = state.inspectField,
                change = { state.doc = it },
            )
        }
    }
}

@Composable
private fun InspectorHeader(
    card: GraphCard,
    isOutput: Boolean,
    onDelete: () -> Unit,
) {
    val engine = LocalSurfaceEngine.current
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(MaterialTheme.mioSpacing.s),
    ) {
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(MaterialTheme.mioSpacing.xxs)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(MaterialTheme.mioSpacing.sm)) {
                Text(
                    text = card.title,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (isOutput) {
                    val badgeShape = MaterialTheme.mioShapes.shapeFor(MaterialTheme.mioShapes.xsCorner)
                    Text(
                        text = "最终输出",
                        style = MaterialTheme.typography.labelSmall,
                        color = engine.badgeContentColor(),
                        modifier = Modifier
                            .surface(engine.surface(SurfaceSlot.Badge, null), badgeShape)
                            .padding(horizontal = MaterialTheme.mioSpacing.sm, vertical = MaterialTheme.mioSpacing.xxs),
                    )
                }
            }
            Text(
                text = "${card.type} · #${card.id}",
                style = MaterialTheme.typography.labelSmall,
                fontFamily = MaterialTheme.mioCodeFontFamily,
                color = MaterialTheme.textColors.secondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        MioIconButton(onClick = onDelete) {
            Icon(
                imageVector = LocalMioIconPack.current.resolve(MioIconKey.Delete),
                contentDescription = "删除节点",
                tint = MaterialTheme.textColors.danger,
                modifier = Modifier.size(InspectorActionIconSize),
            )
        }
    }
}

@Composable
private fun InspectorConnectionsSection(
    card: GraphCard,
    layout: ComfyGraphLayout,
    onDisconnect: (String) -> Unit,
) {
    val ext = MaterialTheme.extendColors
    CardGroup(title = { Text("端口连接") }) {
        for (port in card.inputs) {
            val edge = layout.wires.find { it.to == port }
            val sourceTitle = edge?.let { layout.cards[it.from.node]?.title ?: "#${it.from.node}" }
            item(
                leadingContent = {
                    Box(
                        Modifier
                            .size(InspectorPortDotSize)
                            .surface(
                                colorSwatchSurface(socketColor(port.type, ext)),
                                CircleShape, // geometric-primitive: ComfyUI node port socket dot
                            ),
                    )
                },
                headlineContent = { Text(ComfyCatalogMeta.portDisplayName(port.name)) },
                supportingContent = {
                    Text(
                        text = if (edge != null) {
                            "来自 $sourceTitle · ${ComfyCatalogMeta.portDisplayName(edge.from.name)}"
                        } else {
                            "未连接 · ${port.type}"
                        },
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                trailingContent = edge?.let {
                    {
                        MioIconButton(onClick = { onDisconnect(port.name) }) {
                            Icon(
                                imageVector = LocalMioIconPack.current.resolve(MioIconKey.Close),
                                contentDescription = "断开连接",
                                tint = MaterialTheme.textColors.secondary,
                                modifier = Modifier.size(InspectorDisconnectIconSize),
                            )
                        }
                    }
                },
            )
        }
    }
}

@Composable
internal fun ComfyInspectorParams(
    doc: ComfyWorkflow,
    id: String,
    definition: JsonObject?,
    focusedField: String? = null,
    change: (ComfyWorkflow) -> Unit,
) {
    val primitiveFields = remember(doc, id) {
        doc.inputs(id).entries.mapNotNull { (k, v) -> (v as? JsonPrimitive)?.let { k to it } }
    }
    if (primitiveFields.isEmpty()) {
        Box(Modifier.fillMaxWidth().padding(vertical = MaterialTheme.mioSpacing.m), contentAlignment = Alignment.Center) {
            EmptyStateHint(text = "暂无")
        }
        return
    }
    Column(verticalArrangement = Arrangement.spacedBy(MaterialTheme.mioSpacing.s)) {
        Text(
            text = "参数配置",
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.textColors.secondary,
            modifier = Modifier.padding(horizontal = MaterialTheme.mioSpacing.xs),
        )
        for ((name, value) in primitiveFields) {
            key(id, name) {
                ComfyInspectorParamCard(
                    doc = doc,
                    nodeId = id,
                    fieldName = name,
                    value = value,
                    definition = definition,
                    highlighted = focusedField == name,
                    change = change,
                )
            }
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun ComfyInspectorParamsPreview() {
    val graph = remember {
        WorkflowImport.read(
            """{"1":{"class_type":"KSampler","inputs":{"seed":0,"steps":20,"cfg":8.0,"sampler_name":"euler"}}}""",
        )
    }
    MioTheme {
        Column(Modifier.padding(MaterialTheme.mioBaselines.pageSideInset)) {
            ComfyInspectorParams(graph, "1", null, focusedField = "steps") {}
        }
    }
}
