package com.mine.minechat.core.memory.tool

import com.mine.minechat.core.domain.ChatSelection
import com.mine.minechat.core.domain.repository.MemoryRepository
import com.mine.minechat.core.domain.tool.Tool

/**
 * memory 组工具装配（app DI ToolCatalog localTools 第六组；3 级 × 2 栏模型）。
 * 主对话绑定 ChatSelection（当前会话）；沉淀整理用 [memoryAutoTools]（显式钉 scope）。
 */
fun memoryTools(
    selection: ChatSelection,
    memoryRepo: MemoryRepository,
): List<Tool> {
    val resolver = SelectionMemoryContextResolver(selection)
    return listOf(
        MemoryReadTool(resolver, memoryRepo),
        MemoryWriteTool(resolver, memoryRepo),
        MemoryEditTool(resolver, memoryRepo),
        MemoryDeleteTool(resolver, memoryRepo),
    )
}

/** 沉淀整理用工具集（方案 §3.6：自动整理摘 delete——推翻删除必须人裁）。 */
internal fun memoryAutoTools(
    resolver: MemoryContextResolver,
    memoryRepo: MemoryRepository,
): List<Tool> = listOf(
    MemoryReadTool(resolver, memoryRepo),
    MemoryWriteTool(resolver, memoryRepo),
    MemoryEditTool(resolver, memoryRepo),
)
