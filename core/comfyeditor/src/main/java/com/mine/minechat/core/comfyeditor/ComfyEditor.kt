package com.mine.minechat.core.comfyeditor

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.center
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.window.PopupProperties
import com.mine.minechat.core.comfy.*
import com.mine.minechat.core.designsystem.component.*
import com.mine.minechat.core.designsystem.icon.AppIcons
import com.mine.minechat.core.designsystem.theme.Dimens
import kotlinx.coroutines.*
import kotlinx.serialization.json.*

@Composable
internal fun ComfyEditorActions(state: ComfyEditorState, definitions: JsonObject) {
    val context=LocalContext.current
    val scope=rememberCoroutineScope()
    val menu=rememberAppPopoverState()
    var pairing by remember { mutableStateOf(false) }
    var exportingApi by remember { mutableStateOf(false) }
    val picker=rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if(uri!=null) scope.launch {
            try {
                val before=state.doc
                val loaded=withContext(Dispatchers.IO) {
                    val json=requireNotNull(context.contentResolver.openInputStream(uri)).bufferedReader().use { it.readText() }
                    if(pairing) WorkflowImport.pair(before,json) else ComfyGraphLayout.importDocument(json,definitions)
                }
                state.undo=before
                state.replace(loaded)
            } catch(cancel: CancellationException) { throw cancel }
            catch(e: Exception) { state.error=e.message ?: "无法导入工作流" }
        }
    }
    val export=rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if(uri!=null) scope.launch {
            try {
                val doc=state.doc
                withContext(Dispatchers.IO) {
                    val json=if(exportingApi) doc.exportApi() else doc.canvasJson()
                    requireNotNull(context.contentResolver.openOutputStream(uri,"wt")).bufferedWriter().use { it.write(json.toString()) }
                }
            } catch(cancel: CancellationException) { throw cancel }
            catch(e: Exception) { state.error=e.message ?: "无法导出工作流" }
        }
    }
    IconButton(onClick={state.addingAt=state.world(state.viewport.center)}) { Icon(AppIcons.Add,"添加节点") }
    AppPopover(state=menu) {
        IconButton(onClick=menu::toggle) { Icon(AppIcons.More_Vertical,"更多工作流操作") }
        DropdownMenu(expanded=menu.expanded,onDismissRequest=menu::dismiss,properties=PopupProperties(focusable=false)) {
            DropdownMenuItem(text={Text("导入 JSON")},onClick={menu.dismiss();pairing=false;picker.launch(arrayOf("*/*"))})
            if(state.doc.issues.isNotEmpty()) DropdownMenuItem(text={Text("补充 API 导出")},onClick={
                menu.dismiss();pairing=true;picker.launch(arrayOf("*/*"))
            })
            DropdownMenuItem(text={Text("导出画布")},onClick={menu.dismiss();exportingApi=false;export.launch("workflow.json")})
            DropdownMenuItem(text={Text("导出 API")},enabled=state.doc.issues.isEmpty(),onClick={
                menu.dismiss();exportingApi=true;export.launch("workflow_api.json")
            })
            state.undo?.let { prev -> DropdownMenuItem(text={Text("撤销上次导入或删除")},onClick={
                menu.dismiss();state.replace(prev);state.undo=null
            }) }
        }
    }
}

@Composable
internal fun ComfyEditorDialogs(state: ComfyEditorState, layout: ComfyGraphLayout, definitions: JsonObject) {
    state.addingAt?.let { point ->
        AlertDialog(onDismissRequest={state.addingAt=null},title={Text("添加节点")},text={
            LazyColumn { items(ComfyNodes.catalog.keys.toList(),key={it}) { type ->
                TextButton(onClick={
                    state.addNode(type, point, layout, definitions)
                }) { Text(type) }
            } }
        },confirmButton={TextButton(onClick={state.addingAt=null}) { Text("关闭") }})
    }
    val card=layout.cards[state.selected]
    if (state.inspecting && card!=null) key(card.id) {
        ModalBottomSheet(onDismissRequest={state.inspecting=false}) {
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(Dimens.pageSideInset),
                verticalArrangement=Arrangement.spacedBy(Dimens.spacingS)) {
                Text(card.title,style=MaterialTheme.typography.titleLarge)
                Text(card.type+" · #"+card.id,style=MaterialTheme.typography.labelMedium)
                for(port in card.inputs) {
                    val edge=layout.wires.find { it.to==port }
                    if (edge!=null) TextButton(onClick={state.disconnect(card.id,port.name)}) {
                        Text(port.name+" ← "+edge.from.name+" (#"+edge.from.node+") · 断开")
                    } else Text(port.name+" · "+port.type,style=MaterialTheme.typography.bodySmall)
                }
                ComfyInspector(state.doc,card.id,definitions[card.type] as? JsonObject) { state.doc=it }
                TextButton(onClick={
                    state.undo=state.doc; state.replace(state.doc.remove(card.id));state.centerOnOpen=false
                }) { Text("删除节点") }
            }
        }
    }
}
