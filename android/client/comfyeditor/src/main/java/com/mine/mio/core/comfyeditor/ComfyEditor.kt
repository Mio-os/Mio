package com.mine.mio.core.comfyeditor

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.window.PopupProperties
import com.mine.mio.core.comfy.WorkflowImport
import com.mine.mio.core.comfy.canvasJson
import com.mine.mio.core.designsystem.component.AppPopover
import com.mine.mio.core.designsystem.component.SegmentTabAction
import com.mine.mio.core.designsystem.component.rememberAppPopoverState
import com.mine.mio.core.designsystem.icon.AppIcons
import com.mine.mio.core.designsystem.theme.style.mioShapes
import com.mine.mio.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.mio.core.model.readStreamBounded
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject

private const val MAX_COMFY_WORKFLOW_BYTES = 16 * 1024 * 1024

@Composable
internal fun ComfyEditorActions(state: ComfyEditorState, definitions: JsonObject) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val menu = rememberAppPopoverState()
    var pairing by remember { mutableStateOf(false) }
    var exportingApi by remember { mutableStateOf(false) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            try {
                val before = state.doc
                val loaded = withContext(Dispatchers.IO) {
                    val json = requireNotNull(context.contentResolver.openInputStream(uri))
                        .use { readStreamBounded(it, MAX_COMFY_WORKFLOW_BYTES, "工作流文件") }
                        .toString(Charsets.UTF_8)
                    if (pairing) WorkflowImport.pair(before, json)
                    else ComfyGraphLayout.importDocument(json, definitions)
                }
                state.undo = before
                state.replace(loaded)
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (e: Exception) {
                state.error = e.message ?: "无法导入工作流"
            }
        }
    }
    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) scope.launch {
            try {
                val doc = state.doc
                withContext(Dispatchers.IO) {
                    val json = if (exportingApi) doc.exportApi() else doc.canvasJson()
                    requireNotNull(context.contentResolver.openOutputStream(uri, "wt"))
                        .bufferedWriter().use { it.write(json.toString()) }
                }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (e: Exception) {
                state.error = e.message ?: "无法导出工作流"
            }
        }
    }
    AppPopover(state = menu) {
        SegmentTabAction(
            icon = AppIcons.More_Vertical,
            contentDescription = "更多工作流操作",
            onClick = menu::toggle,
        )
        DropdownMenu(
            expanded = menu.expanded,
            onDismissRequest = menu::dismiss,
            shape = MaterialTheme.mioShapes.shapeFor(MaterialTheme.mioShapes.largeCorner),
            containerColor = LocalSurfaceEngine.current.dialogContainerColor(MenuDefaults.containerColor),
            properties = PopupProperties(
                focusable = false,
                dismissOnClickOutside = false,
                dismissOnBackPress = false,
            ),
        ) {
            DropdownMenuItem(
                text = { Text("导入 JSON") },
                onClick = { menu.dismiss(); pairing = false; picker.launch(arrayOf("*/*")) },
            )
            if (state.doc.issues.isNotEmpty()) {
                DropdownMenuItem(
                    text = { Text("补充 API 导出") },
                    onClick = { menu.dismiss(); pairing = true; picker.launch(arrayOf("*/*")) },
                )
            }
            DropdownMenuItem(
                text = { Text("导出画布") },
                onClick = { menu.dismiss(); exportingApi = false; export.launch("workflow.json") },
            )
            DropdownMenuItem(
                text = { Text("导出 API") },
                enabled = state.doc.issues.isEmpty(),
                onClick = { menu.dismiss(); exportingApi = true; export.launch("workflow_api.json") },
            )
            state.undo?.let { prev ->
                DropdownMenuItem(
                    text = { Text("撤销上次导入或删除") },
                    onClick = { menu.dismiss(); state.replace(prev); state.undo = null },
                )
            }
        }
    }
}

@Composable
internal fun ComfyEditorDialogs(state: ComfyEditorState, layout: ComfyGraphLayout, definitions: JsonObject) {
    state.addingAt?.let { point ->
        ComfyAddNodeSheet(
            definitions = definitions,
            onAdd = { type -> state.addNode(type, point, layout, definitions) },
            onDismiss = { state.addingAt = null },
        )
    }
    val card = layout.cards[state.selected]
    if (state.inspecting && card != null) {
        ComfyInspectorSheet(
            state = state,
            card = card,
            layout = layout,
            definitions = definitions,
        )
    }
}
