package com.mine.minechat.core.model

import kotlinx.serialization.Serializable

/** 图的入口伪节点 id（[FlowEdge.from] 可取本值；不允许任何边指向它）。 */
const val FLOW_START = "START"

/**
 * 图的出口伪节点 id（2026-11-03 用户裁定：画布显式「最终输出」卡）：
 * 节点连到它的边 = 终局边（该节点产出即最终答案，落库为唯一 assistant 消息）；
 * 它只有入口没有出口，不允许任何边从它出发；它本身不入 [FlowGraph.nodes]（伪节点，零存储）。
 */
const val FLOW_END = "END"

/**
 * 节点历史策略（D15 槽2/3，M1 实现会话来源；NODE:X 协作转录来源 = 二期）：
 * NONE（默认）= 纯管道（只看提示词+上游信物）；RECENT(k) = 会话链尾 k 轮（含用户输入）；FULL = 全量会话。
 */
@Serializable
enum class FlowHistory { NONE, RECENT, FULL }

/**
 * 流程节点（#65 D13/D15 节点语义 v2）：**一次完整 Agent 协作**（SIMPLE 提示词管线 + 多步工具循环 + 收口），
 * 模型恒用会话 modelId；工具由模型在协作内自主调用（会话勾组门控）。
 *
 * 上下文五槽的 M1 子集：[prompt]（槽1 SYSTEM 档，宏就地展开——`{{node.<名>.output}}`/`{{flow.input}}`/`{{user}}` 等）
 * + [history]/[recentTurns]（槽2/3 会话来源）+ [input]（槽4：null = 上游信物，非 null = 自定义文本含宏）。
 */
@Serializable
data class FlowNode(
    val id: String,
    val name: String,
    val x: Float = 0f,
    val y: Float = 0f,
    /** 系统提示词（SIMPLE 语义；PRESET 档 = 二期）。 */
    val prompt: String = "",
    /** 历史策略（RECENT 配 [recentTurns]）。 */
    val history: FlowHistory = FlowHistory.NONE,
    val recentTurns: Int = 0,
    /** 输入消息：null = 上游收口产出（默认信物）；非 null = 自定义文本（可含 flow 宏）。 */
    val input: String? = null,
)

/**
 * 流程边（D13 后顺序边 + M2 分支回归）：`from` 可为 [FLOW_START]；
 * [route] = 分支标签（空 = 无条件/默认边）——节点出度 >1 时引擎按收口产出里的
 * `[ROUTE:标签]` 选择走哪条，未命中回落默认边（详 core:flow FlowEngine）。
 */
@Serializable
data class FlowEdge(
    val from: String,
    val to: String,
    val route: String = "",
)

/**
 * 流程图（用户资产，#65）：节点 + 边的纯数据模型，整包 JSON 序列化（主库 `flow` 表 payload 单列单一真相）。
 * 装配期验证（连通 / 无环 / 出度≤1 / 端点存在）住 `core:flow` 验证器。
 */
@Serializable
data class FlowGraph(
    val id: String = "",
    val name: String = "",
    val description: String = "",
    val nodes: List<FlowNode> = emptyList(),
    val edges: List<FlowEdge> = emptyList(),
    /**
     * 「用户输入」（起点）伪节点位置（画布 dp）：可空，首次归一化填默认值。
     * 系统永不自动改它；**只有用户拖它才会变**（2026-11-03 用户裁定：节点位置只有用户能动）。
     */
    val startX: Float? = null,
    val startY: Float? = null,
    /**
     * 「最终输出」（终点）伪节点位置（画布 dp）：首次归一化按内容底部算一次，之后系统不再改；
     * 同样**只有用户拖它才会变**。null = 尚未定过（空图/老图），画布用兜底坐标。
     */
    val endX: Float? = null,
    val endY: Float? = null,
)
