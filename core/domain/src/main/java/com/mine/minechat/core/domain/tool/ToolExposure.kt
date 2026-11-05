package com.mine.minechat.core.domain.tool

import com.mine.minechat.core.model.ToolSource

// 工具按需暴露（#67）的常量/纯函数面：本地工具全入池，常驻与否由助手/会话勾选组决定，MCP 准入 = server.enabled。
const val SEARCH_TOOL_NAME = "search_tools"

// 搜索工具组 id：不勾时搜索器沉池子，模型失去揭示通道。
const val SEARCH_TOOL_ID = "search"

// 常驻解析：池内本地工具按勾选组进上下文；MCP 工具不常驻，靠 search_tools 揭示后调用。
// 揭示通道 [SEARCH_TOOL_ID] 恒并入，不设开关。
fun residentTools(pool: List<Tool>, residentGroups: Collection<String>): List<Tool> {
    val groups = residentGroups + SEARCH_TOOL_ID
    return pool.filter { it.definition.source == ToolSource.LOCAL && it.definition.group in groups }
}

// 常驻 ∪ 激活：常驻集加上 search_tools 命中记入激活集的工具，下一轮起正式声明进 tools 供模型调用。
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
