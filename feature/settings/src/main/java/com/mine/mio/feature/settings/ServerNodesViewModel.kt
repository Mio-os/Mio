package com.mine.mio.feature.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mine.mio.core.domain.remote.LOCAL_SERVER_NODE_ID
import com.mine.mio.core.domain.remote.LocalNodeServerController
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
    private val localServer: LocalNodeServerController,
) : ViewModel() {

    private val switchingNodeId = MutableStateFlow<String?>(null)
    private val localServerBusy = MutableStateFlow(false)
    private val bannerMessage = MutableStateFlow<String?>(null)
    private val editor = MutableStateFlow<ServerNodeEditorState?>(null)
    private val portEditor = MutableStateFlow<LocalServerPortEditorState?>(null)

    val uiState: StateFlow<ServerNodesUiState> = combine(
        combine(controller.activeState, controller.nodes, localServer.state, localServerBusy) { a, n, l, b ->
            Quad(a, n, l, b)
        },
        combine(switchingNodeId, bannerMessage, editor, portEditor) { s, m, e, p ->
            Quad(s, m, e, p)
        },
    ) { left, right ->
        ServerNodesUiState(
            loaded = true,
            activeState = left.first,
            nodes = left.second,
            localServer = left.third,
            localServerBusy = left.fourth,
            switchingNodeId = right.first,
            bannerMessage = right.second ?: left.first.errorMessage,
            editor = right.third,
            portEditor = right.fourth,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), ServerNodesUiState(loaded = false))

    init {
        viewModelScope.launch { localServer.refreshStatus() }
    }

    fun onToggleLocalServerMode(enabled: Boolean) {
        if (localServerBusy.value) return
        localServerBusy.value = true
        viewModelScope.launch {
            localServer.setServerModeEnabled(enabled)
                .onSuccess { bannerMessage.value = null }
                .onFailure { err -> bannerMessage.value = err.message ?: "切换运行模式失败" }
            localServerBusy.value = false
        }
    }

    fun onToggleRustEngine(enabled: Boolean) {
        if (localServerBusy.value) return
        localServerBusy.value = true
        viewModelScope.launch {
            localServer.setRustEngineEnabled(enabled)
                .onSuccess { bannerMessage.value = null }
                .onFailure { err -> bannerMessage.value = err.message ?: "切换内核引擎失败" }
            localServerBusy.value = false
        }
    }

    fun onToggleLocalServerExposeLan(exposeLan: Boolean) {
        if (localServerBusy.value) return
        localServerBusy.value = true
        val port = localServer.state.value.port
        viewModelScope.launch {
            localServer.updateConfig(port = port, exposeLan = exposeLan)
                .onSuccess { bannerMessage.value = null }
                .onFailure { err -> bannerMessage.value = err.message ?: "更新监听地址失败" }
            localServerBusy.value = false
        }
    }

    fun openPortEditor() {
        bannerMessage.value = null
        portEditor.value = LocalServerPortEditorState(portText = localServer.state.value.port.toString())
    }

    fun onPortTextChange(value: String) {
        portEditor.update { it?.copy(portText = value.filter(Char::isDigit), errorMessage = null) }
    }

    fun dismissPortEditor() {
        portEditor.value = null
    }

    fun savePortEditor() {
        val current = portEditor.value ?: return
        val port = current.portText.toIntOrNull()
        if (port == null || port !in 1024..65535) {
            portEditor.value = current.copy(errorMessage = "端口范围需为 1024～65535")
            return
        }
        if (localServerBusy.value) return
        localServerBusy.value = true
        val exposeLan = localServer.state.value.exposeLan
        viewModelScope.launch {
            localServer.updateConfig(port = port, exposeLan = exposeLan)
                .onSuccess {
                    portEditor.value = null
                    bannerMessage.value = null
                }
                .onFailure { err -> portEditor.update { it?.copy(errorMessage = err.message ?: "修改端口失败") } }
            localServerBusy.value = false
        }
    }

    fun onRotateLocalServerToken() {
        if (localServerBusy.value) return
        localServerBusy.value = true
        viewModelScope.launch {
            localServer.rotateToken()
                .onSuccess { bannerMessage.value = null }
                .onFailure { err -> bannerMessage.value = err.message ?: "重置令牌失败" }
            localServerBusy.value = false
        }
    }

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
        editor.value = current.copy(testing = true)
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
                        cur.copy(testing = false, probeMessage = null, errorMessage = err.message ?: "连接失败")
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
        viewModelScope.launch {
            controller.switchToLocal()
                .onSuccess { bannerMessage.value = null }
                .onFailure { err -> bannerMessage.value = err.message ?: "切回本机失败" }
            switchingNodeId.value = null
        }
    }

    fun switchToNode(id: String) {
        if (switchingNodeId.value != null) return
        switchingNodeId.value = id
        viewModelScope.launch {
            controller.switchToNode(id)
                .onSuccess { bannerMessage.value = null }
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

    private data class Quad<A, B, C, D>(val first: A, val second: B, val third: C, val fourth: D)
}
