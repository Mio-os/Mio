package com.mine.mio.feature.tools

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mine.mio.core.domain.remote.LOCAL_SERVER_NODE_ID
import com.mine.mio.core.domain.remote.ServerNodesController
import com.mine.mio.core.domain.repository.ToolDescriptionRepository
import com.mine.mio.core.domain.tool.Tool
import com.mine.mio.core.domain.tool.ToolCatalog
import com.mine.mio.core.model.ToolSource
import com.mine.mio.core.model.log.MineLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

// 本地工具集详情页 VM：展示该组工具（名称 + 可编辑「给模型的描述」），编辑防抖落盘、进请求体生效。
// per-tool 禁用/常驻两开关（D7）已于 2026-11-10 退役：所有工具存在即可搜，常驻 = 助手/会话勾选组。
class LocalToolsDetailViewModel(
    private val catalog: ToolCatalog,
    private val descriptionRepo: ToolDescriptionRepository,
    private val serverNodes: ServerNodesController? = null,
) : ViewModel() {

    private val boundNodeId: String? = serverNodes?.activeState?.value?.activeNodeId
    private fun isBoundNodeActive(): Boolean =
        boundNodeId == null || serverNodes?.activeState?.value?.activeNodeId == boundNodeId

    val isLocalAndroidNode: StateFlow<Boolean> = serverNodes?.activeState
        ?.map { it.activeNodeId == LOCAL_SERVER_NODE_ID }
        ?.stateIn(
            viewModelScope,
            SharingStarted.WhileSubscribed(5_000),
            serverNodes.activeState.value.activeNodeId == LOCAL_SERVER_NODE_ID,
        ) ?: MutableStateFlow(true)

    private val _tools = MutableStateFlow<List<Tool>>(emptyList())
    val tools: StateFlow<List<Tool>> = _tools.asStateFlow()

    // 覆盖表（内存态）：键 = 工具名，值 = 覆盖描述；无覆盖不占键（输入框回内置默认）
    private val _overrides = MutableStateFlow<Map<String, String>>(emptyMap())
    val overrides: StateFlow<Map<String, String>> = _overrides.asStateFlow()

    private val saveJobs = mutableMapOf<String, Job>()
    private val pendingDescriptions = mutableMapOf<String, String>()
    private var loadJob: Job? = null

    init {
        viewModelScope.launch {
            if (!isBoundNodeActive()) return@launch
            try {
                val stored = descriptionRepo.overrides.first()
                if (!isBoundNodeActive()) return@launch
                _overrides.update { stored + it }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                MineLog.w(TAG, "读取工具描述覆盖失败", e)
            }
        }
    }

    // 载入某工具组的工具清单（先同步读缓存，再异步对齐当前节点最新目录）。
    fun load(groupId: String) {
        if (!isBoundNodeActive()) return
        _tools.value = catalog.all().filter { it.definition.source == ToolSource.LOCAL && it.definition.group == groupId }
        loadJob?.cancel()
        loadJob = viewModelScope.launch {
            if (!isBoundNodeActive()) return@launch
            try {
                val latest = catalog.currentTools()
                if (!isBoundNodeActive()) return@launch
                _tools.value = latest.filter { it.definition.source == ToolSource.LOCAL && it.definition.group == groupId }
            } catch (e: CancellationException) {
                throw e
            } catch (err: Exception) {
                MineLog.w(TAG, "刷新工具组 $groupId 失败: ${err.message}", err)
            }
        }
    }

    override fun onCleared() {
        val pending = pendingDescriptions.toMap()
        pendingDescriptions.clear()
        saveJobs.values.forEach { it.cancel() }
        saveJobs.clear()
        if (pending.isNotEmpty() && isBoundNodeActive()) {
            CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
                pending.forEach { (toolName, description) ->
                    if (!isBoundNodeActive()) return@launch
                    try {
                        descriptionRepo.setOverride(toolName, description)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        MineLog.w(TAG, "onCleared 冲刷工具描述失败: tool=$toolName", e)
                    }
                }
            }
        }
        super.onCleared()
    }

    // 编辑某工具的「给模型的描述」：先即时回显，再防抖落盘。
    fun onDescriptionChange(toolName: String, text: String) {
        _overrides.update { it + (toolName to text) }
        pendingDescriptions[toolName] = text
        saveJobs.remove(toolName)?.cancel()
        val job = viewModelScope.launch(start = CoroutineStart.LAZY) {
            delay(300)
            if (isBoundNodeActive()) {
                try {
                    descriptionRepo.setOverride(toolName, text)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    MineLog.w(TAG, "保存工具描述失败: tool=$toolName", e)
                }
            }
            if (saveJobs[toolName] === coroutineContext[Job]) {
                if (pendingDescriptions[toolName] == text) pendingDescriptions.remove(toolName)
                saveJobs.remove(toolName)
            }
        }
        saveJobs[toolName] = job
        job.start()
    }

    private companion object {
        const val TAG = "LocalToolsDetailVM"
    }
}
