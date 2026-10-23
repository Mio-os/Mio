package com.mine.minechat.core.domain.prompt.memory

import com.mine.minechat.core.domain.repository.MemoryRepository
import com.mine.minechat.core.model.MemoryCategory
import com.mine.minechat.core.model.MemoryScope

/**
 * 记忆注入池装配（`{{memory_*}}` / `{{profile_*}}` 六宏的取值源）。
 *
 * 每级每栏取「常驻开关开启」的文件，按 sortOrder 升序，把**正文（body）**拼成一池。
 * **格式约定（用户 2026-10-23 拍板）**：只放 body，**不加标题、不加分隔标签**；
 * 多文件之间一个空行（`\n\n`）分隔；空池 = 空串（宏展开为空，由预设丢空步骤决定去留）。
 *
 * 三级顺序（会话 → 助手 → 全局）**不在此处体现**：每级是独立宏，跳序由用户在预设里摆位决定。
 *
 * 住 core:domain 而非 core:memory：只依赖 [MemoryRepository] 接口，
 * 由 `ChatPromptAssembler`（同在 domain）直接调用，避免 domain → 实现模块的反向依赖。
 */
class MemoryPoolBuilder(private val repo: MemoryRepository) {

    /** 六级一次查齐（6 次 DAO 读；命中缓存由 Room 承担，池拼装在 IO 线程）。 */
    suspend fun build(sessionId: String?, assistantId: String?): MemoryPools {
        val session = sessionId?.let { MemoryScope.session(it) }
        val assistant = assistantId?.let { MemoryScope.assistant(it) }
        val global = MemoryScope.global()
        return MemoryPools(
            session = poolOf(session, MemoryCategory.COMPREHENSIVE),
            assistant = poolOf(assistant, MemoryCategory.COMPREHENSIVE),
            global = poolOf(global, MemoryCategory.COMPREHENSIVE),
            profileSession = poolOf(session, MemoryCategory.PROFILE),
            profileAssistant = poolOf(assistant, MemoryCategory.PROFILE),
            profileGlobal = poolOf(global, MemoryCategory.PROFILE),
        )
    }

    /** 一个池：该级该栏常驻文件的正文按序拼接（空则空串）。 */
    private suspend fun poolOf(scope: MemoryScope?, category: MemoryCategory): String {
        if (scope == null) return ""
        return repo.getFiles(scope)
            .filter { it.category == category && it.pinned }
            .sortedWith(compareBy({ it.sortOrder }, { it.name }))
            .mapNotNull { it.body.trim().ifEmpty { null } }
            .joinToString("\n\n")
    }
}
