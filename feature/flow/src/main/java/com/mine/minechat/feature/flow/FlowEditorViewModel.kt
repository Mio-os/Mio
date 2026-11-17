package com.mine.minechat.feature.flow

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mine.minechat.core.domain.repository.FlowRepository
import com.mine.minechat.core.domain.repository.PresetRepository
import com.mine.minechat.core.flow.FlowGraphNormalizer
import com.mine.minechat.core.model.FlowEdge
import com.mine.minechat.core.model.FLOW_END
import com.mine.minechat.core.model.FLOW_START
import com.mine.minechat.core.model.FlowGraph
import com.mine.minechat.core.model.FlowNode
import com.mine.minechat.core.model.TavernPreset
import java.util.UUID
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

// 流程图编辑页 UI 状态：graph 为编辑中的整图，每次变更即落库。
data class FlowEditorUiState(
    val graph: FlowGraph = FlowGraph(),
    val loaded: Boolean = false,
)

// 流程图编辑页 ViewModel：变更即整包落库；删节点连带删其关联边。
class FlowEditorViewModel(
    private val flowRepo: FlowRepository,
    presetRepo: PresetRepository,
) : ViewModel() {

    private val _uiState = MutableStateFlow(FlowEditorUiState())
    val uiState: StateFlow<FlowEditorUiState> = _uiState.asStateFlow()

    // 预设头表（节点编辑弹窗选择器用；仅头，明细不占内存）
    val presets: StateFlow<List<TavernPreset>> = presetRepo.presets
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private var seeded = false

    // 首帧兜底：列表页快照随路由送入、组合期一次种进（幂等）——转场首帧即终态；
    // 归一化与 load 同款（无坐标自动布局 + 补终局边），load() 到场以库真值接管。
    fun seed(graph: FlowGraph) {
        if (seeded || _uiState.value.loaded) return
        seeded = true
        _uiState.update { it.copy(graph = FlowGraphNormalizer.ensureEnd(autoLayout(graph)), loaded = true) }
    }

    fun load(flowId: String) {
        viewModelScope.launch {
            flowRepo.getById(flowId)?.let { raw ->
                // 旧图兼容：无坐标自动布局，无终局边补「最终输出」边
                val g = FlowGraphNormalizer.ensureEnd(autoLayout(raw))
                if (g !== raw) flowRepo.save(g)
                _uiState.update { it.copy(graph = g, loaded = true) }
            }
        }
    }

    // 画布点击空白加节点：默认名 + 坐标即位，返回节点给页面开配置弹窗。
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

    // 拖卡摆位：拖结束才落库，拖动中是画布本地态。
    fun moveNode(id: String, x: Float, y: Float) = mutate { g ->
        g.copy(nodes = g.nodes.map { if (it.id == id) it.copy(x = x, y = y) else it })
    }

    // 拖动「用户输入」卡（特殊节点，只有用户拖才动）。
    fun moveStart(x: Float, y: Float) = mutate { it.copy(startX = x, startY = y) }

    // 拖动「最终输出」卡。
    fun moveEnd(x: Float, y: Float) = mutate { it.copy(endX = x, endY = y) }

    // 连到最终输出时保留唯一出边，重新连向普通节点时移除原终局边。
    fun connect(from: String, to: String) {
        if (!_uiState.value.graph.canConnectPorts(from, to)) return
        mutate { g ->
            val base = g.edges.filterNot { e ->
                e.from == from && (to == FLOW_END || e.to == FLOW_END)
            }
            g.copy(edges = base + FlowEdge(from = from, to = to))
        }
    }

    fun onNameChange(name: String) = mutate { it.copy(name = name) }

    fun onDescriptionChange(description: String) = mutate { it.copy(description = description) }

    // 新建节点入图（id 缺失时由本侧生成）。
    fun upsertNode(node: FlowNode) = mutate { g ->
        val fixed = if (node.id.isBlank()) node.copy(id = UUID.randomUUID().toString()) else node
        if (g.nodes.any { it.id == fixed.id }) g.copy(nodes = g.nodes.map { if (it.id == fixed.id) fixed else it })
        else g.copy(nodes = g.nodes + fixed)
    }

    fun removeNode(nodeId: String) = mutate { g ->
        g.copy(
            nodes = g.nodes.filterNot { it.id == nodeId },
            // 连带清边：指向被删节点的一并删
            edges = g.edges.filterNot { it.from == nodeId || it.to == nodeId },
        )
    }

    fun upsertEdge(edge: FlowEdge) = mutate { g ->
        // 与 connect 同款终局语义 + 同 (from,to) 去重（编辑既有边 = 替换）
        val base = g.edges.filterNot { e ->
            (e.from == edge.from && e.to == edge.to) ||
                (if (edge.to == FLOW_END) e.from == edge.from else e.from == edge.from && e.to == FLOW_END)
        }
        g.copy(edges = base + edge)
    }

    fun removeEdge(edge: FlowEdge) = mutate { g -> g.copy(edges = g.edges.filterNot { it == edge }) }

    private fun mutate(block: (FlowGraph) -> FlowGraph) {
        // 特殊节点位置只补一次，定过即不变
        _uiState.update { s -> s.copy(graph = FlowGraphNormalizer.ensureSpecialPositions(block(s.graph))) }
        val graph = _uiState.value.graph
        if (graph.id.isNotBlank()) {
            viewModelScope.launch { flowRepo.save(graph) }
        }
    }
}

internal fun FlowGraph.canConnectPorts(from: String, to: String): Boolean =
    from != to && from != FLOW_END && to != FLOW_START &&
        !(from == FLOW_START && to == FLOW_END) && edges.none { it.from == from && it.to == to }

// 画布起点伪节点坐标（固定，不可拖）。
internal val FlowStartPos = 40f to 16f

// 旧图无坐标时 BFS 分层自动布局（深度 = 离 START 的边距，同层横排）；用户拖过则不再重排。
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
