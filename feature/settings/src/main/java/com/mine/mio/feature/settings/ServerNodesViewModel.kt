package com.mine.mio.feature.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mine.mio.core.domain.remote.LOCAL_SERVER_NODE_ID
import com.mine.mio.core.domain.remote.LocalNodeServerController
import com.mine.mio.core.domain.remote.RemoteServerNode
import com.mine.mio.core.domain.remote.RemoteServerNodeDraft
import com.mine.mio.core.domain.remote.ServerNodesController
import com.mine.mio.core.model.log.MineLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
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
    private var probeJob: Job? = null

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
    }.catch { e ->
        MineLog.w(TAG, "聚合服务器节点状态失败", e)
        emit(ServerNodesUiState(loaded = true, bannerMessage = e.message ?: "加载节点状态失败"))
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), ServerNodesUiState(loaded = false))

    init {
        viewModelScope.launch {
            try {
                localServer.refreshStatus()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                MineLog.w(TAG, "刷新本机服务状态失败", e)
                bannerMessage.value = e.message?.takeIf { it.isNotBlank() } ?: "刷新本机服务状态失败"
            }
        }
    }

    fun onToggleRustEngine(enabled: Boolean) {
        if (!localServerBusy.compareAndSet(false, true)) return
        viewModelScope.launch {
            try {
                localServer.setRustEngineEnabled(enabled)
                    .onSuccess { bannerMessage.value = null }
                    .onFailure { err ->
                        MineLog.w(TAG, "切换内核引擎失败: enabled=$enabled", err)
                        bannerMessage.value = err.message ?: "切换内核引擎失败"
                    }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                MineLog.w(TAG, "切换内核引擎异常: enabled=$enabled", e)
                bannerMessage.value = e.message ?: "切换内核引擎失败"
            } finally {
                localServerBusy.value = false
            }
        }
    }

    fun onToggleLocalServerExposeLan(exposeLan: Boolean) {
        if (!localServerBusy.compareAndSet(false, true)) return
        val port = localServer.state.value.port
        viewModelScope.launch {
            try {
                localServer.updateConfig(port = port, exposeLan = exposeLan)
                    .onSuccess { bannerMessage.value = null }
                    .onFailure { err ->
                        MineLog.w(TAG, "更新监听地址失败: exposeLan=$exposeLan", err)
                        bannerMessage.value = err.message ?: "更新监听地址失败"
                    }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                MineLog.w(TAG, "更新监听地址异常: exposeLan=$exposeLan", e)
                bannerMessage.value = e.message ?: "更新监听地址失败"
            } finally {
                localServerBusy.value = false
            }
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
        if (!localServerBusy.compareAndSet(false, true)) return
        val exposeLan = localServer.state.value.exposeLan
        viewModelScope.launch {
            try {
                localServer.updateConfig(port = port, exposeLan = exposeLan)
                    .onSuccess {
                        portEditor.value = null
                        bannerMessage.value = null
                    }
                    .onFailure { err ->
                        MineLog.w(TAG, "修改端口失败: port=$port", err)
                        portEditor.update { it?.copy(errorMessage = err.message ?: "修改端口失败") }
                    }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                MineLog.w(TAG, "修改端口异常: port=$port", e)
                portEditor.update { it?.copy(errorMessage = e.message ?: "修改端口失败") }
            } finally {
                localServerBusy.value = false
            }
        }
    }

    fun onRotateLocalServerToken() {
        if (!localServerBusy.compareAndSet(false, true)) return
        viewModelScope.launch {
            try {
                localServer.rotateToken()
                    .onSuccess { bannerMessage.value = null }
                    .onFailure { err ->
                        MineLog.w(TAG, "重置本机令牌失败", err)
                        bannerMessage.value = err.message ?: "重置令牌失败"
                    }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                MineLog.w(TAG, "重置本机令牌异常", e)
                bannerMessage.value = e.message ?: "重置令牌失败"
            } finally {
                localServerBusy.value = false
            }
        }
    }

    private fun cancelInFlightProbe() {
        probeJob?.cancel()
        probeJob = null
    }

    fun openAddEditor() {
        cancelInFlightProbe()
        bannerMessage.value = null
        editor.value = ServerNodeEditorState()
    }

    fun openEditEditor(node: RemoteServerNode) {
        cancelInFlightProbe()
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
        cancelInFlightProbe()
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
        if (current.testing || current.saving) return
        if (!editor.compareAndSet(current, current.copy(testing = true, errorMessage = null))) return
        cancelInFlightProbe()
        val job = viewModelScope.launch(start = CoroutineStart.LAZY) {
            val self = coroutineContext[Job]
            try {
                val result = controller.probe(current.toDraft())
                if (probeJob !== self) return@launch
                editor.update { cur ->
                    if (cur == null || probeJob !== self) return@update cur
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
                            MineLog.w(TAG, "探测远端节点失败: ${current.baseUrl}", err)
                            cur.copy(testing = false, probeMessage = null, errorMessage = err.message ?: "连接失败")
                        },
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                MineLog.w(TAG, "探测远端节点异常: ${current.baseUrl}", e)
                if (probeJob === self) {
                    editor.update { cur ->
                        cur?.copy(testing = false, probeMessage = null, errorMessage = e.message ?: "连接失败")
                    }
                }
            } finally {
                if (probeJob === self) {
                    probeJob = null
                    editor.update { cur -> cur?.takeIf { it.testing }?.copy(testing = false) ?: cur }
                }
            }
        }
        probeJob = job
        job.start()
    }

    fun saveEditorNode() {
        val current = editor.value ?: return
        if (current.testing || current.saving) return
        if (!editor.compareAndSet(current, current.copy(saving = true, errorMessage = null))) return
        viewModelScope.launch {
            try {
                controller.saveNode(current.toDraft())
                    .onSuccess {
                        editor.value = null
                        bannerMessage.value = null
                    }
                    .onFailure { err ->
                        MineLog.w(TAG, "保存远端节点失败: ${current.baseUrl}", err)
                        editor.update { it?.copy(saving = false, errorMessage = err.message ?: "保存失败") }
                    }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                MineLog.w(TAG, "保存远端节点异常: ${current.baseUrl}", e)
                editor.update { it?.copy(saving = false, errorMessage = e.message ?: "保存失败") }
            } finally {
                editor.update { cur -> cur?.takeIf { it.saving }?.copy(saving = false) ?: cur }
            }
        }
    }

    fun switchToLocal() {
        if (!switchingNodeId.compareAndSet(null, LOCAL_SERVER_NODE_ID)) return
        viewModelScope.launch {
            try {
                controller.switchToLocal()
                    .onSuccess { bannerMessage.value = null }
                    .onFailure { err ->
                        MineLog.w(TAG, "切回本机节点失败", err)
                        bannerMessage.value = err.message ?: "切回本机失败"
                    }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                MineLog.w(TAG, "切回本机节点异常", e)
                bannerMessage.value = e.message ?: "切回本机失败"
            } finally {
                switchingNodeId.compareAndSet(LOCAL_SERVER_NODE_ID, null)
            }
        }
    }

    fun switchToNode(id: String) {
        if (!switchingNodeId.compareAndSet(null, id)) return
        viewModelScope.launch {
            try {
                controller.switchToNode(id)
                    .onSuccess { bannerMessage.value = null }
                    .onFailure { err ->
                        MineLog.w(TAG, "切换远端节点失败: $id", err)
                        bannerMessage.value = err.message ?: "连接失败"
                    }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                MineLog.w(TAG, "切换远端节点异常: $id", e)
                bannerMessage.value = e.message ?: "连接失败"
            } finally {
                switchingNodeId.compareAndSet(id, null)
            }
        }
    }

    fun deleteNode(id: String) {
        viewModelScope.launch {
            try {
                controller.deleteNode(id)
                    .onFailure { err ->
                        MineLog.w(TAG, "删除远端节点失败: $id", err)
                        bannerMessage.value = err.message ?: "删除失败"
                    }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                MineLog.w(TAG, "删除远端节点异常: $id", e)
                bannerMessage.value = e.message ?: "删除失败"
            }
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

    private companion object {
        const val TAG = "ServerNodesVM"
    }
}
