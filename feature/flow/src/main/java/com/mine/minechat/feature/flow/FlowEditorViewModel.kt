package com.mine.minechat.feature.flow

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mine.minechat.core.domain.repository.FlowRepository
import com.mine.minechat.core.domain.tool.ToolCatalog
import com.mine.minechat.core.model.FlowEdge
import com.mine.minechat.core.model.FlowGraph
import com.mine.minechat.core.model.FlowNode
import com.mine.minechat.core.model.ToolDefinition
import java.util.UUID
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** 流程图编辑页 UI 状态：graph = 编辑中的整图（每次变更即落库，无「保存」按钮）。 */
data class FlowEditorUiState(
    val graph: FlowGraph = FlowGraph(),
    val loaded: Boolean = false,
    /** 当前目录里可绑定的工具（本地全集 + 已发现的 MCP；TOOL 节点选择器数据源，D12 裁决）。 */
    val availableTools: List<ToolDefinition> = emptyList(),
)

/**
 * 流程图编辑页 ViewModel（#65 M0 表单编辑器）。
 *
 * **变更即存**：任何 upsert/remove/改名都同步 `save`（小资产整包写，无中间态丢失）；
 * 删除节点连带删其关联边（防悬空边——验证器是 M1 的事，编辑器先把明显脏数据挡在源头）。
 * **工具枚举（D12 裁决，对齐 ADK asNode 语义）**：TOOL 节点从 [ToolCatalog] 全目录挑选，
 * 不受会话工具勾组门控（勾组管的是 LLM 能看见什么；TOOL 节点是作者点名的确定性步骤）；
 * 手打名字不可达 ⇒ 编辑器标红 + M1 运行期 fail-closed。
 */
class FlowEditorViewModel(
    private val flowRepo: FlowRepository,
    toolCatalog: ToolCatalog,
) : ViewModel() {

    private val _uiState = MutableStateFlow(FlowEditorUiState())
    val uiState: StateFlow<FlowEditorUiState> = _uiState.asStateFlow()

    init {
        // 同步快照（本地全集 + 已发现的 MCP）；不主动 refreshMCP——发现语义跟 server 启用集走，
        // 编辑器不掺和会话勾选，只列"现在目录里有什么"。
        _uiState.update { it.copy(availableTools = toolCatalog.all().map { t -> t.definition }) }
    }

    fun load(flowId: String) {
        viewModelScope.launch {
            flowRepo.getById(flowId)?.let { g ->
                _uiState.update { it.copy(graph = g, loaded = true) }
            }
        }
    }

    fun onNameChange(name: String) = mutate { it.copy(name = name) }

    fun onDescriptionChange(description: String) = mutate { it.copy(description = description) }

    /** 新建节点入图（id 由本侧生成，编辑弹窗只管内容）。 */
    fun upsertNode(node: FlowNode) = mutate { g ->
        val fixed = if (node.id.isBlank()) node.copy(id = UUID.randomUUID().toString()) else node
        if (g.nodes.any { it.id == fixed.id }) g.copy(nodes = g.nodes.map { if (it.id == fixed.id) fixed else it })
        else g.copy(nodes = g.nodes + fixed)
    }

    fun removeNode(nodeId: String) = mutate { g ->
        g.copy(
            nodes = g.nodes.filterNot { it.id == nodeId },
            // 连带清边：from 或 to 指向被删节点的一并删（悬空边留给 M1 验证器只能是兜底）
            edges = g.edges.filterNot { it.from == nodeId || it.to == nodeId },
        )
    }

    fun upsertEdge(edge: FlowEdge) = mutate { g -> g.copy(edges = g.edges + edge) }

    fun removeEdge(edge: FlowEdge) = mutate { g -> g.copy(edges = g.edges.filterNot { it == edge }) }

    private fun mutate(block: (FlowGraph) -> FlowGraph) {
        _uiState.update { s -> s.copy(graph = block(s.graph)) }
        val graph = _uiState.value.graph
        if (graph.id.isNotBlank()) {
            viewModelScope.launch { flowRepo.save(graph) }
        }
    }
}
