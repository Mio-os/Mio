package com.mine.mio.core.comfyeditor

import com.mine.mio.core.designsystem.component.LocalSettingsTabsTopInset
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import com.mine.mio.core.comfy.*
import com.mine.mio.core.designsystem.component.EditorTextField
import com.mine.mio.core.designsystem.component.MioAlertDialog
import com.mine.mio.core.designsystem.component.MioTextButton
import com.mine.mio.core.designsystem.component.ProfileChoiceRow
import com.mine.mio.core.designsystem.component.ProfileConnectionSection
import com.mine.mio.core.designsystem.component.ProfileTemplatePath
import com.mine.mio.core.designsystem.component.SegmentTabAction
import com.mine.mio.core.designsystem.component.SheetDetailSection
import com.mine.mio.core.designsystem.component.SettingsTabsPage
import com.mine.mio.core.designsystem.icon.LocalMioIconPack
import com.mine.mio.core.designsystem.icon.MioIconKey
import com.mine.mio.core.designsystem.theme.style.mioCodeFontFamily
import com.mine.mio.core.domain.api.MioApi
import com.mine.mio.core.domain.generation.*
import com.mine.mio.core.model.log.MineLog
import kotlinx.coroutines.*
import kotlinx.serialization.json.*
import org.koin.compose.koinInject
import com.mine.mio.core.designsystem.theme.mioBaselines
import com.mine.mio.core.designsystem.theme.mioSpacing

@Composable
fun ComfyProfileEditorScreen(id: String, title: String, base: String?, storedKey: String?, requestPath: String, initial: ComfyWorkflow?, video: Boolean,
    busy: Boolean, onBack: ()->Unit, status: String?, save: (String,String,String,String,ComfyWorkflow)->Unit, delete: (String)->Unit = {}) {
    val draft = viewModel<ComfyProfileDraft>(key="comfy/$video/$id") {
        ComfyProfileDraft(title,base,storedKey,initial)
    }
    val editor = draft.editor
    val definitions = draft.definitions
    var showTestDialog by remember { mutableStateOf(false) }
    val measure = rememberTextMeasurer()
    val density = LocalDensity.current
    val label = MaterialTheme.typography.labelMedium.copy(fontFamily = MaterialTheme.mioCodeFontFamily)
    val layout = remember(editor.doc.nodes, editor.doc.original, editor.doc.parameters, editor.doc.randomSeeds, definitions, density, label, measure) {
        ComfyGraphLayout(editor.doc, definitions, density.fontScale.coerceAtLeast(1f)) { name ->
            measure.measure(name, style=label, maxLines=1).size.width / density.density
        }
    }
    SettingsTabsPage(
        title = title, onBack = onBack, tabs = listOf("画布", "设置"),
        selectedTab = draft.tab, onTabSelect = draft::selectTab, contentSwipeEnabled = false,
        bottomBarLeading = {
            if (draft.tab == 0) ComfyEditorActions(editor, definitions)
            else SegmentTabAction(LocalMioIconPack.current.resolve(MioIconKey.ModelTest), "测试", { showTestDialog = true },
                enabled = draft.url.isNotBlank() && editor.doc.output.isNotEmpty())
        },
        bottomBarTrailing = {
            SegmentTabAction(LocalMioIconPack.current.resolve(MioIconKey.Save), "保存", { save(id, draft.name, draft.url, draft.secret, editor.doc) },
                enabled = !busy && draft.name.isNotBlank())
        },
    ) { page ->
        if (page == 0) ComfyCanvas(editor, layout) else ComfySettingsBody(draft, editor, requestPath, video)
    }
    if (showTestDialog) ComfyTestDialog(editor.doc, draft.url, draft.secret, video) { showTestDialog = false }
    ComfyEditorDialogs(editor,layout,definitions)
}

@Composable
private fun ComfySettingsBody(draft: ComfyProfileDraft, editor: ComfyEditorState, requestPath: String, video: Boolean) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())
        .padding(start = MaterialTheme.mioBaselines.pageSideInset, end = MaterialTheme.mioBaselines.pageSideInset, top = LocalSettingsTabsTopInset.current, bottom = MaterialTheme.mioBaselines.segmentTabClearance),
        verticalArrangement = Arrangement.spacedBy(MaterialTheme.mioSpacing.m)) {
        SheetDetailSection("基本信息") { EditorTextField("名称", draft.name, { draft.name = it }) }
        ComfyConnectionSettings(requestPath, draft.url, draft::address, draft.secret, draft::credential, draft::received)
        ComfyOutputSettings(editor, video)
    }
}

@Composable
private fun ComfyConnectionSettings(requestPath: String, url: String,editUrl: (String)->Unit,secret: String,editSecret: (String)->Unit,
    receive: (String,String,JsonObject)->Unit) {
    val discovery=koinInject<MioApi>().media.comfyDefinitions
    val scope=rememberCoroutineScope()
    var message by remember(url,secret) { mutableStateOf("") }
    var request by remember { mutableStateOf<Job?>(null) }
    ProfileConnectionSection(
        address = {
            EditorTextField("API 地址", url, { request?.cancel(); editUrl(it) },
                keyboardType = KeyboardType.Uri, placeholder = "http://192.168.1.10:8188")
        },
        path = { ProfileTemplatePath(requestPath) },
        keyField = {
            EditorTextField("API Key", secret, { request?.cancel(); editSecret(it) },
                keyboardType = KeyboardType.Password, visualTransformation = PasswordVisualTransformation())
        },
        actions = {
            MioTextButton(enabled=url.isNotBlank(),onClick={
                request?.cancel()
                request=scope.launch {
                    try {
                        val defs = discovery.read(url.trim(), secret.trim())
                        receive(url, secret, defs)
                        message = "已读取 ${defs.size} 种节点"
                    } catch (cancel: CancellationException) {
                        throw cancel
                    } catch (e: Exception) {
                        MineLog.w("ComfyProfileEditor", "读取 ComfyUI 实例节点定义失败（url=${url.trim()}）：${e.message}")
                        message = "无法读取实例节点"
                    }
                }
            }) { Text("读取实例节点") }
            if(message.isNotEmpty()) Text(message)
        },
    )
}

@Composable
private fun ComfyOutputSettings(editor: ComfyEditorState,video: Boolean) {
    val doc=editor.doc
    val allowed=if(video) "SaveVideo" else "SaveImage"
    val options=doc.nodes.keys.filter { doc.type(it)==allowed || doc.type(it) !in ComfyNodes.catalog }
    SheetDetailSection("工作流输出") {
        val labels=options.associateWith { doc.type(it)+" · #"+it }
        if(options.isEmpty()) Text("暂无")
        else ProfileChoiceRow("最终节点", labels[doc.output] ?: "选择", labels.toList()) { id ->
            editor.doc = doc.copy(output = id)
        }
        var index by remember(doc.output,doc.resultIndex) { mutableStateOf(doc.resultIndex.toString()) }
        EditorTextField(label="结果序号（从 0 开始）",value=index,onValueChange={ value ->
            index=value
            value.toIntOrNull()?.takeIf { it>=0 }?.let { editor.doc=doc.copy(resultIndex=it) }
        },keyboardType=KeyboardType.Number)
        if(doc.issues.isNotEmpty()) Text(doc.issues.values.joinToString("\n"))
        for(p in doc.parameters) if(p.targets.any { !doc.mapped(it) }) {
            MioTextButton(onClick={
                editor.doc=doc.copy(parameters=doc.parameters.mapNotNull { item ->
                    if(item.key!=p.key) item else item.targets.filter(doc::mapped).takeIf { it.isNotEmpty() }?.let { item.copy(targets=it) }
                })
            }) { Text("清除失效映射 · "+p.key) }
        }
    }
}

@Composable
private fun ComfyTestDialog(doc: ComfyWorkflow, url: String, secret: String, video: Boolean, onDismiss: () -> Unit) {
    val tester = koinInject<MioApi>().media.comfyProfileTest
    val scope = rememberCoroutineScope()
    var running by remember { mutableStateOf(false) }
    var prompt by remember(doc.parameters) { mutableStateOf("") }
    var fields by remember(doc.parameters) { mutableStateOf(emptyMap<String, String>()) }
    var message by remember { mutableStateOf("") }
    MioAlertDialog(
        onDismissRequest = { if (!running) onDismiss() },
        title = { Text("测试当前配置") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(MaterialTheme.mioSpacing.s),
            ) {
                if (doc.parameters.any { it.key == "prompt" && it.type == "string" }) {
                    EditorTextField(label = "提示词", value = prompt, onValueChange = { prompt = it })
                }
                ComfyArguments(
                    graph = doc,
                    values = fields,
                    update = { k, v -> fields = fields + (k to v) },
                    inlineChoiceExpand = true,
                )
                if (message.isNotEmpty()) Text(message)
            }
        },
        confirmButton = {
            MioTextButton(
                enabled = !running,
                onClick = {
                    scope.launch {
                        running = true; message = "测试中…"
                        try { message = tester.verify(url.trim(), secret.trim(), doc, doc.formArguments(prompt, fields), video) }
                        catch (cancel: CancellationException) { throw cancel }
                        catch (e: Exception) {
                            MineLog.w("ComfyProfileEditor", "ComfyUI 配置试运行失败（url=${url.trim()}）：${e.message}")
                            message = e.message ?: "试运行失败"
                        }
                        finally { running = false }
                    }
                },
            ) { Text(if (running) "测试中…" else "提交测试") }
        },
        dismissButton = {
            MioTextButton(enabled = !running, onClick = onDismiss) { Text("关闭") }
        },
    )
}

@androidx.compose.ui.tooling.preview.Preview
@Composable
private fun ComfyEditorPreview() {
    val graph = remember {
        WorkflowImport.read("""{"1":{"class_type":"LoadImage","inputs":{"image":"frame.png"}},"2":{"class_type":"SaveImage","inputs":{"images":["1",0]}}}""")
    }
    val editor = remember { ComfyEditorState(graph) }
    com.mine.mio.core.designsystem.theme.MioTheme {
        SettingsTabsPage(title="ComfyUI",onBack={},tabs=listOf("画布","设置")) { page ->
            if (page==0) ComfyCanvas(editor,remember { ComfyGraphLayout(graph,JsonObject(emptyMap())) })
        }
    }
}
