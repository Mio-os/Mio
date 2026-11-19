package com.mine.minechat.core.comfyeditor

import androidx.compose.runtime.*
import androidx.lifecycle.ViewModel
import com.mine.minechat.core.comfy.ComfyWorkflow
import kotlinx.serialization.json.JsonObject

/** The navigation entry owns this draft; the pager can recycle either page. */
internal class ComfyProfileDraft(title: String?, base: String?, key: String?, document: ComfyWorkflow?) : ViewModel() {
    val editor = ComfyEditorState(document ?: ComfyWorkflow())
    var name by mutableStateOf(title ?: "ComfyUI")
    var url by mutableStateOf(base.orEmpty())
        private set
    var secret by mutableStateOf(key.orEmpty())
        private set
    var definitions by mutableStateOf(JsonObject(emptyMap()))
        private set
    var tab by mutableIntStateOf(0)
        private set

    fun selectTab(page: Int) {
        tab = page
        editor.cancelConnection()
    }
    fun address(value: String) {
        if (url != value) { url=value; definitions=JsonObject(emptyMap()) }
    }
    fun credential(value: String) {
        if (secret != value) { secret=value; definitions=JsonObject(emptyMap()) }
    }
    fun received(base: String,key: String,nodes: JsonObject) {
        if (base==url && key==secret) definitions=nodes
    }
}
