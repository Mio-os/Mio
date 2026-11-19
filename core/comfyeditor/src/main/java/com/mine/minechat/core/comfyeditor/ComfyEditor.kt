package com.mine.minechat.core.comfyeditor

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import com.mine.minechat.core.comfy.*
import kotlinx.coroutines.*
import kotlinx.serialization.json.*

@Composable
fun ComfyEditor(doc: ComfyWorkflow, video: Boolean, definitions: JsonObject, change: (ComfyWorkflow) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var selected by remember { mutableStateOf<String?>(null) }
    var pending by remember { mutableStateOf<Pair<String,Int>?>(null) }
    var adding by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }
    var undo by remember { mutableStateOf<ComfyWorkflow?>(null) }
    var pairing by remember { mutableStateOf(false) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            try {
                val loaded = withContext(Dispatchers.IO) {
                    val source = requireNotNull(context.contentResolver.openInputStream(uri)).bufferedReader().use { it.readText() }
                    if (pairing) WorkflowImport.pair(doc,source) else WorkflowImport.read(source,definitions)
                }
                undo = doc; change(loaded); selected = null; pending = null; error = ""
            } catch (cancel: CancellationException) { throw cancel }
            catch (e: Exception) { error = e.message.orEmpty() }
        }
    }
    var exportingApi by remember { mutableStateOf(false) }
    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    val data = if (exportingApi) doc.exportApi() else doc.canvasJson()
                    requireNotNull(context.contentResolver.openOutputStream(uri,"wt")).bufferedWriter().use { it.write(data.toString()) }
                }
            } catch (cancel: CancellationException) { throw cancel }
            catch (failure: Exception) { error = failure.message.orEmpty() }
        }
    }
    Row {
        TextButton(onClick={exportingApi=false;export.launch("workflow.json")}) { Text("导出画布") }
        TextButton(enabled=doc.issues.isEmpty(),onClick={exportingApi=true;export.launch("workflow_api.json")}) { Text("导出 API") }
    }
    Row {
        TextButton(onClick = { adding = true }) { Text("＋ 节点") }
        TextButton(onClick = { pairing = false; picker.launch(arrayOf("*/*")) }) { Text("导入 JSON") }
        if (undo != null) TextButton(onClick = { change(undo!!); undo = null; selected = null; pending = null }) { Text("撤销") }
    }
    if (adding) AlertDialog(onDismissRequest = { adding = false }, title = { Text("添加节点") }, text = {
        androidx.compose.foundation.lazy.LazyColumn { items(ComfyNodes.catalog.size) { index ->
            val type = ComfyNodes.catalog.keys.elementAt(index)
            TextButton(onClick = {
                val next = doc.add(type,NodePoint((doc.nodes.size%3)*225f,(doc.nodes.size/3)*115f))
                change(next); selected = next.nodes.keys.last(); adding = false
            }) { Text(type) }
        } }
    }, confirmButton = { TextButton(onClick = { adding = false }) { Text("关闭") } })
    ComfyCanvas(doc,selected,{ selected = it }) { id,p -> change(doc.copy(positions = doc.positions + (id to p))) }
    if (doc.issues.isNotEmpty()) {
        Text(doc.issues.values.joinToString("\n"))
        TextButton(onClick = { pairing = true; picker.launch(arrayOf("*/*")) }) { Text("补充 API 导出") }
    }
    for (p in doc.parameters) if (p.targets.any { !doc.mapped(it) }) {
        TextButton(onClick = {
            val retained = p.targets.filter(doc::mapped)
            change(doc.copy(parameters=doc.parameters.mapNotNull { item ->
                if (item.key != p.key) item else retained.takeIf { it.isNotEmpty() }?.let { item.copy(targets=it) }
            }))
        }) { Text("清除失效映射 · "+p.key) }
    }
    if (pending != null) TextButton(onClick = { pending = null }) { Text("选择目标节点和输入端口 · 取消连线") }
    selected?.takeIf { it in doc.nodes }?.let { id -> key(id) {
        val spec = ComfyNodes.catalog[doc.type(id)]
        val original = (doc.original?.get("nodes") as? JsonArray)?.firstOrNull { it.jsonObject.text("id") == id }?.jsonObject
        val def = definitions[doc.type(id)] as? JsonObject
        val remoteOut = (def?.get("output") as? JsonArray)?.map { it.jsonPrimitive.content }
        val importedOut = (original?.get("outputs") as? JsonArray)?.map { it.jsonObject.text("type") ?: "*" }
        val maxUsed = doc.nodes.keys.flatMap { doc.inputs(it).values }.filter { it.linkSource() == id }
            .maxOfOrNull { it.jsonArray[1].jsonPrimitive.int } ?: 0
        val outputs = spec?.outputs ?: remoteOut ?: importedOut ?: List(maxUsed+1) { "*" }
        Text(doc.type(id) + " · " + id)
        outputs.forEachIndexed { index,label ->
            TextButton(onClick = { pending = id to index }) { Text("输出 $index · $label →") }
        }
        val sockets = spec?.sockets?.keys.orEmpty() + (original?.get("inputs") as? JsonArray).orEmpty().mapNotNull { it.jsonObject.text("name") } +
            doc.inputs(id).filterValues { it.linkSource() != null }.keys
        for (field in sockets.distinct()) TextButton(onClick = {
            pending?.let { (src,slot) ->
                try { change(doc.connect(src,slot,id,field)); pending = null; error = "" }
                catch (e: Exception) { error = e.message.orEmpty() }
            }
        }) { Text("→ $field   " + (doc.inputs(id)[field]?.linkSource() ?: "未连接")) }
        for ((field,value) in doc.inputs(id)) if (value.linkSource() != null) {
            TextButton(onClick = {
                val entries = doc.inputs(id).toMutableMap()
                entries.remove(field)
                spec?.defaults?.get(field)?.let { entries[field] = it }
                change(doc.copy(nodes = doc.nodes.with(id,doc.node(id).with("inputs",JsonObject(entries)))))
            }) { Text("断开 $field") }
        }
        ComfyInspector(doc,id,def,change)
        val allowed = if (video) "SaveVideo" else "SaveImage"
        if (spec == null || doc.type(id) == allowed) {
            TextButton(onClick = { change(doc.copy(output=id)) }) { Text(if (doc.output == id) "✓ 最终输出" else "设为最终输出") }
            if (doc.output == id) OutlinedTextField(value=doc.resultIndex.toString(),onValueChange={ s ->
                s.toIntOrNull()?.takeIf { it >= 0 }?.let { change(doc.copy(resultIndex=it)) }
            },label={ Text("结果序号（从 0 开始）") })
        }
        TextButton(onClick = { undo = doc; change(doc.remove(id)); selected = null; pending = null }) { Text("删除节点") }
    } }
    if (error.isNotEmpty()) Text(error,color=MaterialTheme.colorScheme.error)
}
