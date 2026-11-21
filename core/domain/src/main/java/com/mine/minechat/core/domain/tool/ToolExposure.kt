package com.mine.minechat.core.domain.tool

import com.mine.minechat.core.model.ToolSource

// 工具按需暴露（#67）的常量/纯函数面：本地工具全入池，常驻与否由助手/会话勾选组决定。
// 默认全关（2026-11-06 用户拍板）：无恒驻通道；search_tools 归 "search" 组（可被关闭 = 模型失去揭示通道）。
const val SEARCH_TOOL_NAME = "search_tools"

// 常驻解析：池内本地与插件工具按勾选组进上下文（插件组 id = manifest id，勾选面在工具集合页插件分区）；
// MCP 工具不常驻。常驻例外表（D7）已退役——常驻只认勾选组（2026-11-10）。
fun residentTools(
    pool: List<Tool>,
    residentGroups: Collection<String>,
): List<Tool> =
    pool.filter {
        (it.definition.source == ToolSource.LOCAL || it.definition.source == ToolSource.PLUGIN) &&
            it.definition.group in residentGroups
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
fun modelVisibleTool(
    definition: com.mine.minechat.core.model.ToolDefinition,
    identity: TurnIdentity,
    excludedGroups: Set<String> = emptySet(),
): Boolean = definition.name != com.mine.minechat.core.domain.prompt.memory.StorySceneMemory.TOOL &&
    definition.group !in excludedGroups &&
    !(definition.group == SCHEDULE_TOOL_ID &&
        (identity.runSource == com.mine.minechat.core.model.RunSource.SCHEDULE || identity.context.automationTaskId != null))
