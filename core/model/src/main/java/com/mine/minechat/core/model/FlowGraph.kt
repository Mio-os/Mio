package com.mine.minechat.core.model

import kotlinx.serialization.Serializable

/** 图的入口伪节点 id（[FlowEdge.from] 可取本值；不允许任何边指向它）。 */
const val FLOW_START = "START"

/** 流程节点类型：LLM = 模型请求步；TOOL = 工具直调步（0 次模型请求）。 */
@Serializable
enum class FlowNodeType { LLM, TOOL }

/**
 * 节点历史策略（方案 §3 / D3）：挂的是**会话树历史**，与边传的中间产出是两条通道。
 * NONE（默认）= 隔离——只看自己的提示词 + 上游产出（ADK 1.5.0 同款默认，防多节点共享历史互污）。
 */
@Serializable
enum class FlowHistoryStrategy { NONE, RECENT, FULL }

/** 边语义：UNCONDITIONAL = 前驱完成即走；TAG = 前驱吐出 [FlowEdge.tag] 才走；DEFAULT = 兜底边。 */
@Serializable
enum class FlowEdgeKind { UNCONDITIONAL, TAG, DEFAULT }

/**
 * 流程节点（纯数据）。LLM 节点的提示词 = SIMPLE 语义 + 宏（{{user}}/{{persona}} 照常；
 * PREST 不进图——D4：ST 注入位按线性历史定义，与图上下文不兼容）。
 */
@Serializable
data class FlowNode(
    val id: String,
    val name: String,
    val type: FlowNodeType = FlowNodeType.LLM,
    /** 画布坐标（dp 单位，画布空间；0/0 = 未布局——加载时走自动分层布局兜底，M4 起用户可拖改）。 */
    val x: Float = 0f,
    val y: Float = 0f,
    /** LLM 节点提示词模板（空 = 无系统提示，仅历史策略 + 上游产出）。 */
    val promptTemplate: String = "",
    /** 会话历史策略（RECENT 配 [recentTurns]）。 */
    val historyStrategy: FlowHistoryStrategy = FlowHistoryStrategy.NONE,
    /** RECENT 策略携带的最近轮数；非 RECENT 忽略。 */
    val recentTurns: Int = 0,
    /** LLM 节点模型覆盖（空串 = 用会话自己的模型）。 */
    val modelOverride: String = "",
    /** TOOL 节点绑定的工具名（M0 自由填写；M1 引擎按注册表 fail-closed 校验，未知工具拒跑）。 */
    val toolName: String = "",
    /** 声明本节点可吐的路由标签集（边按标签匹配；空 = 无出边路由语义）。 */
    val routes: List<String> = emptyList(),
)

/** 流程边（[from] 可为 [FLOW_START]；无条件环由 M1 装配期验证拒收）。 */
@Serializable
data class FlowEdge(
    val from: String,
    val to: String,
    val kind: FlowEdgeKind = FlowEdgeKind.UNCONDITIONAL,
    /** [FlowEdgeKind.TAG] 的匹配标签；其余 kind 忽略本字段。 */
    val tag: String = "",
)

/**
 * 流程图（用户资产，#65 M0）：节点 + 边 + 条件路由的纯数据模型，整包 JSON 序列化
 * （主库 `flow` 表 payload 列单列存取，**单一真相**：id/名称/描述都住 payload，表列只存投影时间戳）。
 * 装配期验证（连通性 / 无条件环 / 路由完备）住执行器（M1），本模型只承载数据。
 */
@Serializable
data class FlowGraph(
    val id: String = "",
    val name: String = "",
    val description: String = "",
    val nodes: List<FlowNode> = emptyList(),
    val edges: List<FlowEdge> = emptyList(),
)
