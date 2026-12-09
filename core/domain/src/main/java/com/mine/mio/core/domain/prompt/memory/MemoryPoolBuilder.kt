package com.mine.mio.core.domain.prompt.memory

import com.mine.mio.core.domain.repository.MemoryRepository
import com.mine.mio.core.domain.repository.SessionRepository
import com.mine.mio.core.domain.session.resolveMemoryOwner
import com.mine.mio.core.model.MemoryCategory
import com.mine.mio.core.model.MemoryScope

// 记忆注入池装配：{{memory_*}} / {{profile_*}} 六宏的取值源，由 ChatPromptAssembler 调用。
// 每级每栏取常驻文件正文按序拼接，只放 body、空池为空串；跨级不合并，顺序由预设摆位决定。
class MemoryPoolBuilder(private val repo: MemoryRepository) {

    suspend fun buildForSession(sessions: SessionRepository, sessionId: String): MemoryPools {
        val owner = sessions.resolveMemoryOwner(sessionId)
        return build(owner?.sessionId, owner?.workspaceId)
    }

    // 六级一次查齐，池拼装在 IO 线程。
    suspend fun build(sessionId: String?, workspaceId: String?): MemoryPools {
        val session = sessionId?.takeIf { it.isNotBlank() }?.let { MemoryScope.session(it) }
        val workspace = workspaceId?.takeIf { it.isNotBlank() }?.let { MemoryScope.workspace(it) }
        val global = MemoryScope.global()
        return MemoryPools(
            session = poolOf(session, MemoryCategory.COMPREHENSIVE),
            workspace = poolOf(workspace, MemoryCategory.COMPREHENSIVE),
            global = poolOf(global, MemoryCategory.COMPREHENSIVE),
            profileSession = poolOf(session, MemoryCategory.PROFILE),
            profileWorkspace = poolOf(workspace, MemoryCategory.PROFILE),
            profileGlobal = poolOf(global, MemoryCategory.PROFILE),
        )
    }

    // 一个池：该级该栏常驻文件的正文按序拼接（空则空串）。
    private suspend fun poolOf(scope: MemoryScope?, category: MemoryCategory): String {
        if (scope == null) return ""
        return repo.getFiles(scope)
            .filter { it.category == category && it.pinned }
            .sortedWith(compareBy({ it.sortOrder }, { it.name }))
            .mapNotNull { it.body.trim().ifEmpty { null } }
            .joinToString("\n\n")
    }
}