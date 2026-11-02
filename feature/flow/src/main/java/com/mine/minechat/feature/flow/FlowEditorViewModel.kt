package com.mine.minechat.feature.flow

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mine.minechat.core.domain.repository.FlowRepository
import com.mine.minechat.core.flow.FlowGraphNormalizer
import com.mine.minechat.core.model.FlowEdge
import com.mine.minechat.core.model.FLOW_END
import com.mine.minechat.core.model.FLOW_START
import com.mine.minechat.core.model.FlowGraph
import com.mine.minechat.core.model.FlowNode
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
)

/**
 * 流程图编辑页 ViewModel（#65 画布主编辑器）。
 *
 * **变更即存**：任何 upsert/remove/改名都同步 `save`（小资产整包写，无中间态丢失）；
 * 删除节点连带删其关联边（防悬空边——验证器是引擎的事，编辑器先把明显脏数据挡在源头）。
 * D13 后节点 = Agent 协作块（工具由模型在协作内自主调用）——工具目录注入已随 TOOL 节点退役。
 */
class FlowEditorViewModel(
    private val flowRepo: FlowRepository,
) : ViewModel() {

    private val _uiState = MutableStateFlow(FlowEditorUiState())
    val uiState: StateFlow<FlowEditorUiState> = _uiState.asStateFlow()

    fun load(flowId: String) {
        viewModelScope.launch {
            flowRepo.getById(flowId)?.let { raw ->
                // 旧图兼容两件：无坐标 → 自动布局；无终局边 → 补「最终输出」边（均已存在则引用不变）
                val g = FlowGraphNormalizer.ensureEnd(autoLayout(raw))
                if (g !== raw) flowRepo.save(g)
                _uiState.update { it.copy(graph = g, loaded = true) }
            }
        }
    }

    /** 画布点击空白加节点（M4）：默认名 + 坐标即位，落库后返回节点给页面开配置弹窗。 */
    fun addNodeAt(x: Float, y: Float): FlowNode {
        val node = FlowNode(
            id = UUID.randomUUID().toString(),
            name = "节点 ${_uiState.value.graph.nodes.size + 1}",
            x = x,
            y = y,
        )
        mutate { it.copy(nodes = it.nodes + node) }
        return node
    }

    /** 拖卡摆位（拖结束才落库——拖动中是画布本地态，不刷库）。 */
    fun moveNode(id: String, x: Float, y: Float) = mutate { g ->
        g.copy(nodes = g.nodes.map { if (it.id == id) it.copy(x = x, y = y) else it })
    }

    /** 拖动「用户输入」卡（特殊节点：系统永不自动改坐标，只有用户拖才动）。 */
    fun moveStart(x: Float, y: Float) = mutate { it.copy(startX = x, startY = y) }

    /** 拖动「最终输出」卡（同上）。 */
    fun moveEnd(x: Float, y: Float) = mutate { it.copy(endX = x, endY = y) }

    /**
     * 端口拖线成边（无条件边为默认；标签/兜底由点边标签编辑）。自环与重复边拒收。
     * 终局语义（M3）：连到「最终输出」= 该节点唯一出口（旧的其它出边让位）；反向亦然——
     * 已是终局节点的又连出普通边，则终局边让位（最后一次连线为准，避免留下双出口脏图）。
     */
    fun connect(from: String, to: String) {
        if (from == to || from == FLOW_END) return
        if (from == FLOW_START && to == FLOW_END) return // 空图直达终局无意义
        mutate { g ->
            val base = g.edges.filterNot { e ->
                e.from == from && (e.to == to || (to == FLOW_END || e.to == FLOW_END))
            }
            g.copy(edges = base + FlowEdge(from = from, to = to))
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

    fun upsertEdge(edge: FlowEdge) = mutate { g ->
        // 与 connect 同款终局语义 + 同 (from,to) 去重（编辑既有边 = 替换而非新增）
        val base = g.edges.filterNot { e ->
            (e.from == edge.from && e.to == edge.to) ||
                (if (edge.to == FLOW_END) e.from == edge.from else e.from == edge.from && e.to == FLOW_END)
        }
        g.copy(edges = base + edge)
    }

    fun removeEdge(edge: FlowEdge) = mutate { g -> g.copy(edges = g.edges.filterNot { it == edge }) }

    private fun mutate(block: (FlowGraph) -> FlowGraph) {
        // 特殊节点位置只「补一次」：定过即不变——用户删终局边也不自动补回（边只在载入时归一化）
        _uiState.update { s -> s.copy(graph = FlowGraphNormalizer.ensureSpecialPositions(block(s.graph))) }
        val graph = _uiState.value.graph
        if (graph.id.isNotBlank()) {
            viewModelScope.launch { flowRepo.save(graph) }
        }
    }
}

/** 画布起点伪节点坐标（固定，不可拖；所有 START 出边从此出发）。 */
internal val FlowStartPos = 40f to 16f

/**
 * 旧图无坐标（全部 0/0）⇒ BFS 分层自动布局：深度 = 离 START 的边距；同层横排。
 * 任一节点已有坐标（用户拖过）= 整图以用户布局为准，不再自动重排。
 */
internal fun autoLayout(g: FlowGraph): FlowGraph {
    if (g.nodes.isEmpty() || g.nodes.any { it.x != 0f || it.y != 0f }) return g
    val depth = mutableMapOf<String, Int>()
    val queue = ArrayDeque<Pair<String, Int>>()
    queue.add(FLOW_START to 0)
    while (queue.isNotEmpty()) {
        val (id, d) = queue.removeFirst()
        g.edges.filter { it.from == id }.forEach { edge ->
            if (edge.to != FLOW_START && edge.to !in depth && g.nodes.any { it.id == edge.to }) {
                depth[edge.to] = d + 1
                queue.add(edge.to to d + 1)
            }
        }
    }
    val byDepth = g.nodes.groupBy { depth[it.id] ?: (depth.values.maxOrNull()?.plus(1) ?: 1) }
    val laid = g.nodes.map { node ->
        val d = depth[node.id] ?: (depth.values.maxOrNull()?.plus(1) ?: 1)
        val index = byDepth[d].orEmpty().indexOfFirst { it.id == node.id }
        node.copy(
            x = FlowStartPos.first + index * 200f,
            y = FlowStartPos.second + 160f + d * 180f,
        )
    }
    return g.copy(nodes = laid)
}
