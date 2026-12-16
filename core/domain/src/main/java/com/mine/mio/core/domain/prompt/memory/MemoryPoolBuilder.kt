package com.mine.mio.core.domain.prompt.memory

import com.mine.mio.core.domain.repository.MemoryRepository
import com.mine.mio.core.domain.repository.SessionRepository
import com.mine.mio.core.domain.session.resolveMemoryOwner
import com.mine.mio.core.model.MemoryCategory
import com.mine.mio.core.model.MemoryScope

// 记忆注入池装配：{{memory_workspace}} / {{memory_global}} / {{profile_workspace}} / {{profile_global}} 四宏取值源。
// 每级每栏取常驻文件正文按序拼接，只放 body、空池为空串；跨级不合并，顺序由预设摆位决定。
class MemoryPoolBuilder(private val repo: MemoryRepository) {

    suspend fun buildForSession(sessions: SessionRepository, sessionId: String): MemoryPools {
        val owner = sessions.resolveMemoryOwner(sessionId)
        return build(owner?.workspaceId)
    }

    // 两层（工作区 + 全局）× 两栏一次查齐；共享 48 KiB 常驻注入总预算（工作区优先，超限附 memory_read 索引）。
    suspend fun build(workspaceId: String?): MemoryPools {
        val workspace = workspaceId?.takeIf { it.isNotBlank() }?.let { MemoryScope.workspace(it) }
        val global = MemoryScope.global()
        val budget = intArrayOf(MAX_PINNED_MEMORY_INJECTION_BYTES)
        val wsMem = poolOf(workspace, MemoryCategory.COMPREHENSIVE, budget)
        val wsProf = poolOf(workspace, MemoryCategory.PROFILE, budget)
        val glMem = poolOf(global, MemoryCategory.COMPREHENSIVE, budget)
        val glProf = poolOf(global, MemoryCategory.PROFILE, budget)
        return MemoryPools(
            workspace = wsMem,
            global = glMem,
            profileWorkspace = wsProf,
            profileGlobal = glProf,
        )
    }

    // 一个池：该级该栏常驻文件的正文按序拼接（共享总字节预算；超限按排序截断并附 memory_read 索引）。
    private suspend fun poolOf(scope: MemoryScope?, category: MemoryCategory, remaining: IntArray): String {
        if (scope == null) return ""
        val pinned = repo.getFiles(scope)
            .filter { it.category == category && it.pinned }
            .sortedWith(compareBy({ it.sortOrder }, { it.name }))
        val blocks = ArrayList<String>()
        val omitted = ArrayList<String>()
        for (file in pinned) {
            val text = file.body.trim().ifEmpty { continue }
            val bytes = text.toByteArray(Charsets.UTF_8).size
            val sep = if (blocks.isEmpty()) 0 else 2
            if (bytes + sep <= remaining[0]) {
                remaining[0] -= (bytes + sep)
                blocks += text
            } else if (remaining[0] > 256 && blocks.isEmpty()) {
                val suffix = "...(已截断，完整内容请调用 memory_read)"
                val maxBytes = (remaining[0] - suffix.toByteArray(Charsets.UTF_8).size).coerceAtLeast(1)
                blocks += truncateUtf8Bytes(text, maxBytes) + suffix
                remaining[0] = 0
            } else {
                omitted += file.name
            }
        }
        if (omitted.isNotEmpty()) {
            blocks += "（常驻记忆已达 48 KiB 注入预算上限，以下常驻文件未内联，请按需调用 memory_read 查看：${omitted.joinToString("、")}）"
        }
        return blocks.joinToString("\n\n")
    }

    private fun truncateUtf8Bytes(text: String, maxBytes: Int): String {
        var used = 0
        var endIndex = 0
        var i = 0
        while (i < text.length) {
            val cp = text.codePointAt(i)
            val charCount = Character.charCount(cp)
            val byteCount = when {
                cp <= 0x7F -> 1
                cp <= 0x7FF -> 2
                cp <= 0xFFFF -> 3
                else -> 4
            }
            if (used + byteCount > maxBytes) break
            used += byteCount
            i += charCount
            endIndex = i
        }
        return text.substring(0, endIndex)
    }

    companion object {
        const val MAX_PINNED_MEMORY_INJECTION_BYTES = 48 * 1024
    }
}
