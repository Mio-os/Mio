package com.mine.minechat.core.model

import kotlinx.serialization.Serializable

// 图的入口伪节点 id（FlowEdge.from 可取本值；不允许任何边指向它）
const val FLOW_START = "START"

// 图的出口伪节点 id：连到它的边 = 终局边（该节点产出即最终答案）；只有入口没有出口，零存储
const val FLOW_END = "END"

// 节点历史策略：NONE=纯管道（默认），RECENT=会话链尾 k 轮，FULL=全量会话
@Serializable
enum class FlowHistory { NONE, RECENT, FULL }

// 流程节点：一次完整 Agent 协作（预设 + 多步工具循环 + 收口），模型恒用会话 modelId
@Serializable
data class FlowNode(
    val id: String,
    val name: String,
    val x: Float = 0f,
    val y: Float = 0f,
    // 预设绑定（2026-11-12 取代 SIMPLE 提示词槽）：空 = 沿用会话原预设；非空 = 本节点协作换用该预设
    // （提示词管线整体跟预设走：条目/宏/预设正则；悬空 id 由 PromptRouteResolver 回落内置默认）
    val presetId: String = "",
    // 历史策略（RECENT 配 recentTurns）
    val history: FlowHistory = FlowHistory.NONE,
    val recentTurns: Int = 0,
    // 输入消息：null = 上游收口产出（默认信物）；非 null = 自定义文本（可含 flow 宏）
    val input: String? = null,
    // 非空 = 本节点请求前强制并行提取，全部返回后按本节点预设继续主逻辑。
    val parallelTasks: List<FlowInfoTask> = emptyList(),
    val parallelism: Int = 4,
)

@Serializable
data class FlowInfoTask(
    val id: String,
    val name: String,
    val presetId: String = "",
    val instruction: String = "",
    val toolsEnabled: Boolean = false,
)

// 流程边：from 可为 FLOW_START；route = 分支标签（空 = 无条件/默认边），引擎按 [ROUTE:标签] 选边
@Serializable
data class FlowEdge(
    val from: String,
    val to: String,
    val route: String = "",
)

// 流程图（用户资产）：节点 + 边的纯数据模型，整包 JSON 序列化落主库 flow 表；装配期验证住 core:flow
@Serializable
data class FlowGraph(
    val id: String = "",
    val name: String = "",
    val description: String = "",
    val nodes: List<FlowNode> = emptyList(),
    val edges: List<FlowEdge> = emptyList(),
    // 「用户输入」（起点）伪节点位置（画布 dp）：只有用户拖它才会变；null = 首次归一化填默认值
    val startX: Float? = null,
    val startY: Float? = null,
    // 「最终输出」（终点）伪节点位置（画布 dp）：只有用户拖它才会变；null = 尚未定过，画布用兜底坐标
    val endX: Float? = null,
    val endY: Float? = null,
)
