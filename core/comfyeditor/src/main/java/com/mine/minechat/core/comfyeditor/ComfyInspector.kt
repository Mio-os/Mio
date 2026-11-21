package com.mine.minechat.core.comfyeditor

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import com.mine.minechat.core.comfy.*
import kotlinx.serialization.json.*

private val ParameterKeyPattern = Regex("[a-zA-Z_][a-zA-Z0-9_]*")

@Composable
internal fun ComfyInspector(doc: ComfyWorkflow, id: String, definition: JsonObject?, change: (ComfyWorkflow) -> Unit) {
    val fields = doc.inputs(id)
    val inputs = definition?.get("input") as? JsonObject
    for ((name,value) in fields) if (value is JsonPrimitive) key(id,name) {
        var raw by remember(value) { mutableStateOf(value.content) }
        val metadata = (inputs?.get("required") as? JsonObject)?.get(name)
            ?: (inputs?.get("optional") as? JsonObject)?.get(name)
        val parts = metadata as? JsonArray
        val choices = ((parts?.firstOrNull() as? JsonArray) ?: ((parts?.getOrNull(1) as? JsonObject)?.get("options") as? JsonArray))
            .orEmpty().filterIsInstance<JsonPrimitive>().map { it.content }
        if (choices.isNotEmpty() && value.isString) ComfyChoice(name,raw,choices) { change(doc.setInput(id,name,JsonPrimitive(it))) }
        else OutlinedTextField(raw, { new ->
            raw = new
            val v = if (value.isString) JsonPrimitive(new) else runCatching { Json.parseToJsonElement(new) }.getOrNull()
            if (v is JsonPrimitive && (value.isString || !v.isString)) change(doc.setInput(id,name,v))
        }, label = { Text(name) }, supportingText = if (choices.isEmpty()) null else {{ Text(choices.take(8).joinToString()) }})
        if (doc.type(id) == "KSampler" && name == "seed") Row {
            Checkbox(id in doc.randomSeeds,{ checked -> change(doc.copy(randomSeeds = if (checked) doc.randomSeeds+id else doc.randomSeeds-id)) })
            Text("每次任务随机种子")
        }
        val target = ComfyField(id,name)
        val exposed = doc.parameters.find { target in it.targets }
        var editing by remember { mutableStateOf(false) }
        TextButton(onClick={ editing=true }) { Text(exposed?.let { "调用参数 · ${it.key}" } ?: "暴露为调用参数") }
        if (editing) {
            val kind = when {
                doc.type(id) == "LoadImage" && name == "image" -> "image"
                value.isString -> "string"
                value.booleanOrNull != null -> "boolean"
                value.longOrNull != null -> "integer"
                else -> "number"
            }
            var keyName by remember { mutableStateOf(exposed?.key ?: when {
                name == "text" -> "prompt"
                kind == "image" -> "first_frame"
                else -> name
            }) }
            var desc by remember { mutableStateOf(exposed?.description.orEmpty()) }
            var required by remember { mutableStateOf(exposed?.required ?: true) }
            fun without() = doc.parameters.mapNotNull { p ->
                val left = p.targets-target
                if (left.isEmpty()) null else p.copy(targets=left)
            }
            val same = without().find { it.key == keyName }
            AlertDialog(onDismissRequest={editing=false},title={Text("调用参数")},text={
                Column {
                    OutlinedTextField(keyName,{keyName=it},label={Text("参数名")})
                    OutlinedTextField(desc,{desc=it},label={Text("说明")})
                    Row { Checkbox(required,{required=it}); Text("必填") }
                    if (exposed != null) TextButton(onClick={change(doc.copy(parameters=without()));editing=false}) { Text("取消暴露") }
                }
            },confirmButton={
                TextButton(enabled=keyName.matches(ParameterKeyPattern) && (same == null || same.type == kind),onClick={
                    val p = ComfyParameter(keyName,kind,same?.targets.orEmpty()+target,required,
                        if (required || kind=="image") null else value,desc,choices)
                    change(doc.copy(parameters=without().filterNot { it.key==keyName }+p));editing=false
                }) { Text("保存") }
            },dismissButton={TextButton(onClick={editing=false}){Text("返回")}})
        }
    }
}
