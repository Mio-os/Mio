package com.mine.mio.feature.tools

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mine.mio.core.domain.remote.ServerNodesController
import com.mine.mio.core.domain.tool.Tool
import com.mine.mio.core.domain.tool.ToolCatalog
import com.mine.mio.core.model.ToolSource
import com.mine.mio.core.model.log.MineLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

// 本地工具列表页 VM：按工具组聚合出「工具集」，一行一个；切节点或远端目录到达时异步刷新。
class LocalToolsViewModel(
    private val catalog: ToolCatalog,
    serverNodes: ServerNodesController? = null,
) : ViewModel() {
    val toolSets: List<ToolSet> = buildToolSets(catalog.all())

    private val _toolSetsFlow = MutableStateFlow(toolSets)
    val toolSetsFlow: StateFlow<List<ToolSet>> = _toolSetsFlow.asStateFlow()

    val showPluginsTab: StateFlow<Boolean> = serverNodes?.activeState
        ?.map { it.hasCapability("plugins") }
        ?.catch { err ->
            MineLog.w(TAG, "观察节点插件能力失败: ${err.message}", err)
            emit(true)
        }
        ?.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), true)
        ?: MutableStateFlow(true)

    init {
        if (serverNodes != null) {
            viewModelScope.launch {
                serverNodes.activeState
                    .catch { err -> MineLog.w(TAG, "观察节点切换流失败: ${err.message}", err) }
                    .collectLatest {
                        try {
                            _toolSetsFlow.value = buildToolSets(catalog.currentTools())
                        } catch (e: CancellationException) {
                            throw e
                        } catch (err: Exception) {
                            MineLog.w(TAG, "切节点刷新工具目录失败: ${err.message}", err)
                        }
                    }
            }
        } else {
            viewModelScope.launch {
                try {
                    _toolSetsFlow.value = buildToolSets(catalog.currentTools())
                } catch (e: CancellationException) {
                    throw e
                } catch (err: Exception) {
                    MineLog.w(TAG, "拉取工具目录失败: ${err.message}", err)
                }
            }
        }
    }

    private fun buildToolSets(tools: List<Tool>): List<ToolSet> = tools
        .filter { it.definition.source == ToolSource.LOCAL }
        .groupBy { it.definition.group }
        .map { (group, members) -> ToolSet(id = group, tools = members) }

    private companion object {
        const val TAG = "LocalToolsViewModel"
    }
}

// 一个工具集（= 一个工具组，如「萌娘百科」三子工具）。
data class ToolSet(
    val id: String,
    val tools: List<Tool>,
)