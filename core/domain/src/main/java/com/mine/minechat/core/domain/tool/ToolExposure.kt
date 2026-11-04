package com.mine.minechat.core.domain.tool

import com.mine.minechat.core.model.ToolSource

/**
 * 工具按需暴露（#67）的常驻与揭示常量/纯函数——**三轴切分的纯函数面**：
 * - 准入（入池）：全局开关（本地组 `pooledLocalGroups` + MCP `server.enabled`）⇒ 可搜可调；
 * - 常驻：全局开关（`residentToolNames`）∩ 准入池 ⇒ 直接进请求体 `tools` 数组；
 * - 揭示：`search_tools` 搜池子（排除常驻）返回 schema，模型直接调——不做激活制。
 *
 * 审批轴（ASK 弹卡）不动，见 [com.mine.minechat.core.model.ToolApprovalPolicy]。
 * 设计权威 = `design/功能/工具按需暴露/方案.md`。
 */
const val SEARCH_TOOL_NAME = "search_tools"

/** 搜索工具组 id（池子成员之一：关掉该组 ⇒ 模型失去揭示通道〔事实不可达≠被禁，方案 D2 修订〕）。 */
const val SEARCH_TOOL_ID = "search"

/** `agent_run` 工具名常量（子代理深度到顶的排除集用它；core:agent 不依赖 core:tools，常量住 domain）。 */
const val AGENT_RUN_TOOL_NAME = "agent_run"

/**
 * 常驻缺省名录（方案 D2）：6 件——搜索器 + 工作环境读写 shell + 任务清单 + 子代理。
 * 用户动过任一常驻开关后即脱离缺省（DataStore 存显式全量集，可为空 = 纯聊天）。
 */
val DEFAULT_RESIDENT_TOOL_NAMES: Set<String> = setOf(
    SEARCH_TOOL_NAME,
    "workenv_read_file",
    "workenv_write_file",
    "workenv_shell",
    "todo_write",
    AGENT_RUN_TOOL_NAME,
)

/**
 * 常驻解析：池子 ∩ 常驻开关集（null = 缺省名录）- 本次运行的排除集（如子代理深度顶摘 `agent_run`）。
 * **纯函数**：读设置在调用方（resolveTurn / 搜索器各自第一步现取——中途拨开关下一步生效）。
 */
fun residentTools(
    pool: List<Tool>,
    residentNames: Set<String>?,
    excluded: Set<String> = emptySet(),
): List<Tool> {
    val names = residentNames ?: DEFAULT_RESIDENT_TOOL_NAMES
    if (names.isEmpty()) return emptyList() // 显式全关 = 纯聊天（空集短路，省一遍全表过滤）
    return pool.filter { it.definition.name in names && it.definition.name !in excluded }
}
