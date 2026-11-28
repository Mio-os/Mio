package com.mine.mio.feature.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mine.mio.core.domain.remote.LOCAL_SERVER_NODE_ID
import com.mine.mio.core.domain.remote.RemoteServerNode
import com.mine.mio.core.domain.remote.RemoteServerNodeDraft
import com.mine.mio.core.domain.remote.ServerNodesController
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

class ServerNodesViewModel(
    private val controller: ServerNodesController,
) : ViewModel() {

    private val switchingNodeId = MutableStateFlow<String?>(null)
    private val bannerMessage = MutableStateFlow<String?>(null)
    private val editor = MutableStateFlow<ServerNodeEditorState?>(null)

    val uiState: StateFlow<ServerNodesUiState> = combine(
        controller.activeState,
        controller.nodes,
        switchingNodeId,
        bannerMessage,
        editor,
    ) { active, nodes, switching, banner, edit ->
        ServerNodesUiState(
            activeState = active,
            nodes = nodes,
            switchingNodeId = switching,
            bannerMessage = banner ?: active.errorMessage,
            editor = edit,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), ServerNodesUiState())

    fun openAddEditor() {
        bannerMessage.value = null
        editor.value = ServerNodeEditorState()
    }

    fun openEditEditor(node: RemoteServerNode) {
        bannerMessage.value = null
        editor.value = ServerNodeEditorState(
            editingId = node.id,
            name = node.name,
            baseUrl = node.baseUrl,
            token = "",
            hasExistingToken = node.hasToken,
        )
    }

    fun dismissEditor() {
        editor.value = null
    }

    fun onEditorNameChange(value: String) {
        editor.update { it?.copy(name = value, errorMessage = null) }
    }

    fun onEditorUrlChange(value: String) {
        editor.update { it?.copy(baseUrl = value, errorMessage = null, probeMessage = null) }
    }

    fun onEditorTokenChange(value: String) {
        editor.update { it?.copy(token = value, errorMessage = null, probeMessage = null) }
    }

    fun testEditorConnection() {
        val current = editor.value ?: return
        if (current.testing) return
        editor.value = current.copy(testing = true, errorMessage = null, probeMessage = null)
        viewModelScope.launch {
            val result = controller.probe(current.toDraft())
            editor.update { cur ->
                if (cur == null) return@update null
                result.fold(
                    onSuccess = { info ->
                        cur.copy(
                            testing = false,
                            name = cur.name.ifBlank { info.name },
                            probeMessage = "${info.name} · ${info.osName}".trim().trimEnd('·').trim(),
                            errorMessage = null,
                        )
                    },
                    onFailure = { err ->
                        cur.copy(testing = false, errorMessage = err.message ?: "连接失败")
                    },
                )
            }
        }
    }

    fun saveEditorNode() {
        val current = editor.value ?: return
        if (current.testing) return
        viewModelScope.launch {
            controller.saveNode(current.toDraft())
                .onSuccess {
                    editor.value = null
                    bannerMessage.value = null
                }
                .onFailure { err ->
                    editor.update { it?.copy(errorMessage = err.message ?: "保存失败") }
                }
        }
    }

    fun switchToLocal() {
        if (switchingNodeId.value != null) return
        switchingNodeId.value = LOCAL_SERVER_NODE_ID
        bannerMessage.value = null
        viewModelScope.launch {
            controller.switchToLocal()
                .onFailure { err -> bannerMessage.value = err.message ?: "切回本机失败" }
            switchingNodeId.value = null
        }
    }

    fun switchToNode(id: String) {
        if (switchingNodeId.value != null) return
        switchingNodeId.value = id
        bannerMessage.value = null
        viewModelScope.launch {
            controller.switchToNode(id)
                .onFailure { err -> bannerMessage.value = err.message ?: "连接失败" }
            switchingNodeId.value = null
        }
    }

    fun deleteNode(id: String) {
        viewModelScope.launch {
            controller.deleteNode(id)
                .onFailure { err -> bannerMessage.value = err.message ?: "删除失败" }
        }
    }

    private fun ServerNodeEditorState.toDraft() = RemoteServerNodeDraft(
        id = editingId,
        name = name,
        baseUrl = baseUrl,
        token = token,
        keepExistingToken = hasExistingToken && token.isBlank(),
    )
}
