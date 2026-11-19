package com.mine.minechat.core.comfyeditor

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import com.mine.minechat.core.comfy.*
import com.mine.minechat.core.designsystem.component.EditorTextField
import com.mine.minechat.core.domain.attachment.ImageBytes
import com.mine.minechat.core.domain.repository.MediaRepository
import kotlinx.coroutines.*
import org.koin.compose.koinInject

@Composable
fun ComfyArguments(graph: ComfyWorkflow, values: Map<String,String>, update: (String,String)->Unit) {
    val media = koinInject<MediaRepository>()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var error by remember { mutableStateOf("") }
    for (p in graph.parameters.filterNot { it.key == "prompt" && it.type == "string" }) key(p.key) {
        val value = values[p.key] ?: p.default?.toString()?.trim('"').orEmpty()
        val label = p.description.ifBlank { p.key }
        if (p.type == "image") {
            val picker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
                if (uri != null) scope.launch {
                    try {
                        val ref = withContext(Dispatchers.IO) {
                            media.importImage(ImageBytes { out -> requireNotNull(context.contentResolver.openInputStream(uri)).use { it.copyTo(out) } },label)
                        }
                        update(p.key,ref);error=""
                    } catch (cancel: CancellationException) { throw cancel }
                    catch (_: Exception) { error = "无法读取图片" }
                }
            }
            TextButton(onClick={picker.launch("image/*")}) { Text(label+if(value.isBlank()) " · 选择图片" else " · 已选择，更换") }
        } else if (p.type == "boolean") {
            Row { Checkbox(value.toBoolean(),{update(p.key,it.toString())}); Text(label) }
        } else if (p.choices.isNotEmpty()) ComfyChoice(label,value,p.choices) { update(p.key,it) }
        else EditorTextField(label, value, { update(p.key, it) })
    }
    if(error.isNotBlank()) Text(error)
}

@Composable
internal fun ComfyChoice(label: String, value: String, choices: List<String>, choose: (String)->Unit) {
    var open by remember { mutableStateOf(false) }
    TextButton(onClick={open=true}) { Text("$label · "+value.ifBlank { "选择" }) }
    if (open) AlertDialog(onDismissRequest={open=false}, title={Text(label)}, text={
        androidx.compose.foundation.lazy.LazyColumn { items(choices.size) { index ->
            TextButton(onClick={choose(choices[index]);open=false}) { Text(choices[index]) }
        } }
    },confirmButton={TextButton(onClick={open=false}){Text("关闭")}})
}
