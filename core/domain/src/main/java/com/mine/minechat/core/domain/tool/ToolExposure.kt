package com.mine.minechat.core.domain.tool

import com.mine.minechat.core.model.ToolSource

/**
 * 工具按需暴露（#67）的常量/纯函数面（2026-11-04 用户拍板终版）：
 * - **本地工具 100% 入池**（无入池开关，随时可调）——只是有些**常驻**（进上下文）、有些要**搜索才得到**；
 * - **MCP 准入 = server.enabled**（MCP 管理页开关 = 入不入池；关 = 断连 + 清缓存，天然 fail-closed）；
 * - **常驻 = 助手/会话的本地工具组开关**（原勾组语义不变：勾 = 进上下文，不勾 = 沉进池子靠 search_tools 揭示）；
 * - 助手与会话**不再承载任何 MCP 配置**（MCP 只有全局 server 开关）。
 *
 * 设计权威 = `design/功能/工具按需暴露/方案.md`（含修订块）。审批轴（ASK）不动。
 */
const val SEARCH_TOOL_NAME = "search_tools"

/** 搜索工具组 id（助手/会话工具页的普通组之一：不勾 = 搜索器沉池子，模型失去揭示通道〔事实不可达 ≠ 被禁〕）。 */
const val SEARCH_TOOL_ID = "search"

/**
 * 常驻解析（组级）：池内**本地**工具按勾选组进上下文；MCP 工具不常驻（准入 = server.enabled，
 * 全部靠 `search_tools` 揭示后直接调）。[residentGroups] = 助手/会话勾选的本地工具组 id
 * （解析序见 `resolveLocalTools`：无头 scope > 会话快照 > 助手当前值）。
 *
 * **揭示通道恒驻**：[SEARCH_TOOL_ID] 无论勾选与否恒并入（它是第 7 件必要工具——关掉它
 * 整套按需暴露失效，故不设开关、不在勾选语义管辖；子代理同理恒在场）。
 */
fun residentTools(pool: List<Tool>, residentGroups: Collection<String>): List<Tool> {
    val groups = residentGroups + SEARCH_TOOL_ID
    return pool.filter { it.definition.source == ToolSource.LOCAL && it.definition.group in groups }
}

/**
 * **常驻 ∪ 激活**（#67 激活制，D4 修订口）：常驻集 + [revealedNames]（`search_tools` 命中、
 * 经 [ToolRevealRegistry] 记入会话激活集的名字）在池内对应的 definition——激活件下一轮起被
 * 正式声明进 tools 数组，模型可调（function calling 硬边界：可调用 ⇔ 在请求声明里）。
 * MCP 工具同样可被激活（准入 = server.enabled，激活只补声明）。
 */
fun residentToolsWithRevealed(
    pool: List<Tool>,
    residentGroups: Collection<String>,
    revealedNames: Set<String>,
): List<Tool> {
    val resident = residentTools(pool, residentGroups)
    if (revealedNames.isEmpty()) return resident
    val residentNames = resident.map { it.definition.name }.toSet()
    val revealed = pool.filter { it.definition.name in revealedNames && it.definition.name !in residentNames }
    return resident + revealed
}
