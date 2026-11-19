package com.mine.minechat.core.comfyeditor

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.text.input.PasswordVisualTransformation
import com.mine.minechat.core.comfy.*
import com.mine.minechat.core.domain.generation.ComfyDefinitions
import kotlinx.coroutines.*
import kotlinx.serialization.json.*
import org.koin.compose.koinInject
import java.util.UUID

@Composable
fun ComfyProfileForm(id: String?, title: String?, base: String?, storedKey: String?, initial: ComfyWorkflow?, video: Boolean,
    busy: Boolean, save: (String,String,String,String,ComfyWorkflow)->Unit, delete: (String)->Unit) {
    val record = rememberSaveable(id) { id ?: UUID.randomUUID().toString() }
    var name by rememberSaveable(record) { mutableStateOf(title ?: "ComfyUI") }
    var url by rememberSaveable(record) { mutableStateOf(base.orEmpty()) }
    var key by remember(record) { mutableStateOf(storedKey.orEmpty()) }
    var workflow by remember(record) { mutableStateOf(initial ?: ComfyWorkflow()) }
    var definitions by remember(url) { mutableStateOf(JsonObject(emptyMap())) }
    val discovery = koinInject<ComfyDefinitions>()
    val scope = rememberCoroutineScope()
    var message by remember { mutableStateOf("") }
    var confirm by remember { mutableStateOf(false) }
    OutlinedTextField(name,{name=it},label={Text("配置名称")})
    OutlinedTextField(url,{url=it},label={Text("ComfyUI 基础地址")},placeholder={Text("http://192.168.1.10:8188")})
    OutlinedTextField(key,{key=it},label={Text("API Key（可选）")},visualTransformation=PasswordVisualTransformation())
    TextButton(enabled=url.isNotBlank(),onClick={scope.launch {
        try { definitions=discovery.read(url.trim(),key.trim());message="已读取 ${definitions.size} 种节点" }
        catch (cancel: CancellationException) { throw cancel }
        catch (_: Exception) { message="无法读取实例节点" }
    }}) { Text("读取实例节点") }
    if (message.isNotBlank()) Text(message)
    ComfyEditor(workflow,video,definitions) { workflow=it }
    var testing by remember { mutableStateOf(false) }
    var running by remember { mutableStateOf(false) }
    var prompt by remember(workflow.parameters) { mutableStateOf("") }
    var fields by remember(workflow.parameters) { mutableStateOf(emptyMap<String,String>()) }
    val tester = koinInject<com.mine.minechat.core.domain.generation.ComfyProfileTest>()
    TextButton(enabled=url.isNotBlank() && workflow.output.isNotBlank() && !running,onClick={testing=!testing}) { Text("试运行") }
    if (testing) {
        if (workflow.parameters.any { it.key=="prompt" && it.type=="string" })
            OutlinedTextField(prompt,{prompt=it},label={Text("提示词")})
        ComfyArguments(workflow,fields) { k,v -> fields=fields+(k to v) }
        TextButton(enabled=!running,onClick={scope.launch {
            running=true; message="测试中"
            try { message=tester.verify(url.trim(),key.trim(),workflow,workflow.formArguments(prompt,fields),video) }
            catch (cancel: CancellationException) { throw cancel }
            catch (e: Exception) { message=e.message ?: "试运行失败" }
            finally { running=false }
        }}) { Text("提交测试") }
    }
    Button(enabled=!busy && name.isNotBlank() && url.isNotBlank(), onClick={save(record,name,url,key,workflow)}) {Text("保存配置")}
    if (id != null) TextButton(onClick={confirm=true}) {Text("删除配置")}
    if (confirm && id != null) AlertDialog(onDismissRequest={confirm=false},title={Text("删除此配置？")},confirmButton={
        TextButton(onClick={confirm=false;delete(id)}){Text("删除")}
    },dismissButton={TextButton(onClick={confirm=false}){Text("取消")}})
}
