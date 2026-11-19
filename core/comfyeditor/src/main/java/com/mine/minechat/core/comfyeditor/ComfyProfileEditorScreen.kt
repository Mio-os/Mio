package com.mine.minechat.core.comfyeditor

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import com.mine.minechat.core.comfy.*
import com.mine.minechat.core.designsystem.component.EditorTextField
import com.mine.minechat.core.designsystem.component.SettingsTabsPage
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.domain.generation.*
import kotlinx.coroutines.*
import kotlinx.serialization.json.*
import org.koin.compose.koinInject
import java.util.UUID

@Composable
fun ComfyProfileEditorScreen(id: String?, title: String?, base: String?, storedKey: String?, initial: ComfyWorkflow?, video: Boolean,
    busy: Boolean, onBack: ()->Unit, status: String?, save: (String,String,String,String,ComfyWorkflow)->Unit, delete: (String)->Unit) {
    val record=rememberSaveable(id,video) { id ?: UUID.randomUUID().toString() }
    val draft = viewModel<ComfyProfileDraft>(key="comfy/$video/$record") {
        ComfyProfileDraft(title,base,storedKey,initial)
    }
    val editor = draft.editor
    val definitions = draft.definitions
    val measure = rememberTextMeasurer()
    val density = LocalDensity.current
    val label = MaterialTheme.typography.labelMedium.copy(fontFamily=FontFamily.Monospace)
    val layout = remember(editor.doc.nodes, editor.doc.original, definitions, density, label, measure) {
        ComfyGraphLayout(editor.doc, definitions, density.fontScale.coerceAtLeast(1f)) { name ->
            measure.measure(name, style=label, maxLines=1).size.width / density.density
        }
    }
    SettingsTabsPage(title=(if(video) "视频生成" else "图片生成")+" · "+draft.name.ifBlank { "ComfyUI" },onBack=onBack,tabs=listOf("画布","设置"),
        selectedTab=draft.tab,onTabSelect=draft::selectTab,contentSwipeEnabled=false,
        topBarActions={ if(draft.tab==0) ComfyEditorActions(editor,definitions) }) { page ->
        if(page==0) ComfyCanvas(editor,layout)
        else Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())
            .padding(start=Dimens.pageSideInset,end=Dimens.pageSideInset,bottom=Dimens.segmentTabClearance),
            verticalArrangement=Arrangement.spacedBy(Dimens.spacingM)) {
            SettingsGroup(if(video) "视频配置" else "图片配置") {
                EditorTextField(label="配置名称",value=draft.name,onValueChange={draft.name=it})
            }
            ComfyConnectionSettings(draft.url,draft::address,draft.secret,draft::credential,draft::received)
            ComfyOutputSettings(editor,video)
            ComfyTestSettings(editor.doc,draft.url,draft.secret,video)
            status?.let { Text(it,color=MaterialTheme.colorScheme.error) }
            Button(enabled=!busy && draft.name.isNotBlank() && draft.url.isNotBlank(),
                onClick={save(record,draft.name,draft.url,draft.secret,editor.doc)}) { Text("保存配置") }
            if(id!=null) DeleteProfile(busy) { delete(id) }
        }
    }
    ComfyEditorDialogs(editor,layout,definitions)
}

@Composable
private fun SettingsGroup(title: String,content: @Composable ColumnScope.()->Unit) {
    Surface(shape=MaterialTheme.shapes.large,color=MaterialTheme.colorScheme.surfaceContainerHigh) {
        Column(Modifier.fillMaxWidth().padding(Dimens.spacingM),verticalArrangement=Arrangement.spacedBy(Dimens.spacingS)) {
            Text(title,style=MaterialTheme.typography.titleMedium)
            content()
        }
    }
}

@Composable
private fun ComfyConnectionSettings(url: String,editUrl: (String)->Unit,secret: String,editSecret: (String)->Unit,
    receive: (String,String,JsonObject)->Unit) {
    val discovery=koinInject<ComfyDefinitions>()
    val scope=rememberCoroutineScope()
    var message by remember(url,secret) { mutableStateOf("") }
    var request by remember { mutableStateOf<Job?>(null) }
    SettingsGroup("实例连接") {
        EditorTextField(label="基础地址 URL",value=url,onValueChange={request?.cancel();editUrl(it)},
            keyboardType=KeyboardType.Uri,placeholder="http://192.168.1.10:8188")
        EditorTextField(label="API Key（可选）",value=secret,onValueChange={request?.cancel();editSecret(it)},
            keyboardType=KeyboardType.Password,visualTransformation=PasswordVisualTransformation())
        TextButton(enabled=url.isNotBlank(),onClick={
            request?.cancel()
            request=scope.launch {
                try { val defs=discovery.read(url.trim(),secret.trim());receive(url,secret,defs);message="已读取 "+defs.size+" 种节点" }
                catch(cancel: CancellationException) { throw cancel }
                catch(_: Exception) { message="无法读取实例节点" }
            }
        }) { Text("读取实例节点") }
        if(message.isNotEmpty()) Text(message)
    }
}

@Composable
private fun ComfyOutputSettings(editor: ComfyEditorState,video: Boolean) {
    val doc=editor.doc
    val allowed=if(video) "SaveVideo" else "SaveImage"
    val options=doc.nodes.keys.filter { doc.type(it)==allowed || doc.type(it) !in ComfyNodes.catalog }
    SettingsGroup("工作流输出") {
        val labels=options.associateWith { doc.type(it)+" · #"+it }
        if(options.isEmpty()) Text("暂无输出节点")
        else ComfyChoice("最终节点",labels[doc.output].orEmpty(),labels.values.toList()) { selection ->
            editor.doc=doc.copy(output=labels.entries.first { it.value==selection }.key)
        }
        var index by remember(doc.output,doc.resultIndex) { mutableStateOf(doc.resultIndex.toString()) }
        EditorTextField(label="结果序号（从 0 开始）",value=index,onValueChange={ value ->
            index=value
            value.toIntOrNull()?.takeIf { it>=0 }?.let { editor.doc=doc.copy(resultIndex=it) }
        },keyboardType=KeyboardType.Number)
        if(doc.issues.isNotEmpty()) Text(doc.issues.values.joinToString("\n"))
        for(p in doc.parameters) if(p.targets.any { !doc.mapped(it) }) {
            TextButton(onClick={
                editor.doc=doc.copy(parameters=doc.parameters.mapNotNull { item ->
                    if(item.key!=p.key) item else item.targets.filter(doc::mapped).takeIf { it.isNotEmpty() }?.let { item.copy(targets=it) }
                })
            }) { Text("清除失效映射 · "+p.key) }
        }
    }
}

@Composable
private fun ComfyTestSettings(doc: ComfyWorkflow,url: String,secret: String,video: Boolean) {
    val tester=koinInject<ComfyProfileTest>()
    val scope=rememberCoroutineScope()
    var testing by remember { mutableStateOf(false) }
    var running by remember { mutableStateOf(false) }
    var prompt by remember(doc.parameters) { mutableStateOf("") }
    var fields by remember(doc.parameters) { mutableStateOf(emptyMap<String,String>()) }
    var message by remember { mutableStateOf("") }
    SettingsGroup("试运行") {
        TextButton(enabled=!running && url.isNotBlank() && doc.output.isNotEmpty(),onClick={testing=!testing}) {
            Text(if(testing) "收起测试参数" else "测试当前配置")
        }
        if(testing) {
            if(doc.parameters.any { it.key=="prompt" && it.type=="string" })
                EditorTextField(label="提示词",value=prompt,onValueChange={prompt=it})
            ComfyArguments(doc,fields) { k,v -> fields=fields+(k to v) }
            TextButton(enabled=!running,onClick={scope.launch {
                running=true;message="测试中"
                try { message=tester.verify(url.trim(),secret.trim(),doc,doc.formArguments(prompt,fields),video) }
                catch(cancel: CancellationException) { throw cancel }
                catch(e: Exception) { message=e.message ?: "试运行失败" }
                finally { running=false }
            }}) { Text("提交测试") }
            if(message.isNotEmpty()) Text(message)
        }
    }
}

@Composable
private fun DeleteProfile(busy: Boolean,delete: ()->Unit) {
    var confirm by remember { mutableStateOf(false) }
    TextButton(enabled=!busy,onClick={confirm=true}) { Text("删除配置") }
    if(confirm) AlertDialog(onDismissRequest={confirm=false},title={Text("删除此配置？")},
        confirmButton={TextButton(onClick={confirm=false;delete()}){Text("删除")}},
        dismissButton={TextButton(onClick={confirm=false}){Text("取消")}})
}

@androidx.compose.ui.tooling.preview.Preview
@Composable
private fun ComfyEditorPreview() {
    val graph = remember {
        WorkflowImport.read("""{"1":{"class_type":"LoadImage","inputs":{"image":"frame.png"}},"2":{"class_type":"SaveImage","inputs":{"images":["1",0]}}}""")
    }
    val editor = remember { ComfyEditorState(graph) }
    com.mine.minechat.core.designsystem.theme.MineChatTheme {
        SettingsTabsPage(title="图片生成 · ComfyUI",onBack={},tabs=listOf("画布","设置")) { page ->
            if (page==0) ComfyCanvas(editor,remember { ComfyGraphLayout(graph,JsonObject(emptyMap())) })
        }
    }
}
