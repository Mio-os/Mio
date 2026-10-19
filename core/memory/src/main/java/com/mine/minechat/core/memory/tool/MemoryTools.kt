package com.mine.minechat.core.memory.tool

import com.mine.minechat.core.domain.ChatSelection
import com.mine.minechat.core.domain.repository.MemoryRepository
import com.mine.minechat.core.domain.repository.MessageRepository
import com.mine.minechat.core.domain.tool.Tool

/** 会话状态卡伪路径（方案 D3：文件命名空间保留名，工具层翻译、仓库不感知）。 */
internal const val SCENE_PSEUDO_PATH = "scene"

/**
 * memory 组工具装配（app DI ToolCatalog localTools 第六组；方案 D3）。
 * 主对话绑定 ChatSelection（当前会话）；做梦整理用 [memoryAutoTools]（显式钉 scope）。
 */
fun memoryTools(
    selection: ChatSelection,
    messageRepo: MessageRepository,
    memoryRepo: MemoryRepository,
): List<Tool> {
    val resolver = SelectionSceneResolver(selection, messageRepo)
    return listOf(
        MemoryReadTool(resolver, memoryRepo),
        MemoryWriteTool(resolver, memoryRepo),
        MemoryEditTool(resolver, memoryRepo),
        MemoryDeleteTool(resolver, memoryRepo),
    )
}

/** 做梦整理用工具集（方案 §3.6：自动整理摘 delete——推翻删除必须人裁）。 */
internal fun memoryAutoTools(
    resolver: SceneResolver,
    memoryRepo: MemoryRepository,
): List<Tool> = listOf(
    MemoryReadTool(resolver, memoryRepo),
    MemoryWriteTool(resolver, memoryRepo),
    MemoryEditTool(resolver, memoryRepo),
)
