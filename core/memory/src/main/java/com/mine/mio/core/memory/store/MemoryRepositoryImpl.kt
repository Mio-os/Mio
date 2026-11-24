package com.mine.mio.core.memory.store

import com.mine.mio.core.memory.dao.MemoryFileDao
import com.mine.mio.core.memory.entity.MemoryFileEntity
import com.mine.mio.core.memory.guard.findForbiddenMemoryContent
import com.mine.mio.core.domain.repository.MemoryRepository
import com.mine.mio.core.model.MemoryCategory
import com.mine.mio.core.model.MemoryFile
import com.mine.mio.core.model.MemoryScope
import com.mine.mio.core.model.MemoryWriteResult
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

// MemoryRepository 实现：读-校-写在写锁内一次完成；四元组定位 = scope + category + name。
internal class MemoryRepositoryImpl(
    private val fileDao: MemoryFileDao,
    private val changes: com.mine.mio.core.memory.dao.MemoryChangeDao? = null,
) : MemoryRepository {

    companion object {
        // "new" = 新建（模型工具与实现层之间约定，domain 无此常量）。
        const val NEW_FILE_VERSION = "new"

        private val EDITABLE_KEYS = setOf(
            MemoryFrontmatter.KEY_NAME,
            MemoryFrontmatter.KEY_DESCRIPTION,
            MemoryFrontmatter.KEY_ALIASES,
        )
    }

    internal val fileLock = Mutex()

    // ---- 文件库（三级 × 两栏）----

    override fun filesFlow(scope: MemoryScope): Flow<List<MemoryFile>> {
        val (type, id) = scope.toColumns()
        return fileDao.observeByScope(type, id).map { entities -> entities.map { it.toDomain() } }
    }

    override suspend fun getFiles(scope: MemoryScope): List<MemoryFile> {
        val (type, id) = scope.toColumns()
        return fileDao.getByScope(type, id).map { it.toDomain() }
    }

    override suspend fun getFile(scope: MemoryScope, category: MemoryCategory, name: String): MemoryFile? {
        val normalized = normalizeMemoryName(name) ?: return null
        val (type, id) = scope.toColumns()
        return fileDao.getFile(type, id, category.toColumn(), normalized)?.toDomain()
    }

    override suspend fun writeFile(
        scope: MemoryScope,
        category: MemoryCategory,
        name: String,
        content: String,
        ifVersion: String?,
    ): MemoryWriteResult = fileLock.withLock {
        val normalized = normalizeMemoryName(name) ?: return@withLock rejectedName(name)
        val (type, id) = scope.toColumns()
        val current = fileDao.getFile(type, id, category.toColumn(), normalized)
        if (!versionMatches(ifVersion, current, allowCreate = true)) {
            return@withLock MemoryWriteResult.Conflict(current?.toDomain())
        }
        upsertContent(type, id, category, normalized, content, current)
    }

    override suspend fun replaceInFile(
        scope: MemoryScope,
        category: MemoryCategory,
        name: String,
        oldStr: String,
        newStr: String,
        ifVersion: String?,
    ): MemoryWriteResult = fileLock.withLock {
        val normalized = normalizeMemoryName(name) ?: return@withLock rejectedName(name)
        val (type, id) = scope.toColumns()
        val current = fileDao.getFile(type, id, category.toColumn(), normalized)
            ?: return@withLock MemoryWriteResult.Conflict(null)
        if (!versionMatches(ifVersion, current, allowCreate = false)) {
            return@withLock MemoryWriteResult.Conflict(current.toDomain())
        }
        if (oldStr.isEmpty()) return@withLock MemoryWriteResult.Rejected("old_str 不能为空。")
        val index = current.content.indexOf(oldStr)
        val content = when {
            index < 0 -> return@withLock MemoryWriteResult.Rejected("$normalized 中找不到 old_str。")
            current.content.indexOf(oldStr, index + oldStr.length) >= 0 ->
                return@withLock MemoryWriteResult.Rejected("old_str 在 $normalized 中匹配多处，请加上下文让它唯一。")
            else -> current.content.replaceAt(index, oldStr.length, newStr)
        }
        upsertContent(type, id, category, normalized, content, current)
    }

    override suspend fun appendToFile(
        scope: MemoryScope,
        category: MemoryCategory,
        name: String,
        line: String,
        ifVersion: String?,
    ): MemoryWriteResult = fileLock.withLock {
        val normalized = normalizeMemoryName(name) ?: return@withLock rejectedName(name)
        val (type, id) = scope.toColumns()
        val current = fileDao.getFile(type, id, category.toColumn(), normalized)
            ?: return@withLock MemoryWriteResult.Conflict(null)
        if (!versionMatches(ifVersion, current, allowCreate = false)) {
            return@withLock MemoryWriteResult.Conflict(current.toDomain())
        }
        val separator = if (current.content.isEmpty() || current.content.endsWith("\n")) "" else "\n"
        val content = current.content + separator + line.trimEnd('\n', '\r') + "\n"
        upsertContent(type, id, category, normalized, content, current)
    }

    override suspend fun deleteFile(
        scope: MemoryScope,
        category: MemoryCategory,
        name: String,
        ifVersion: String?,
    ): MemoryWriteResult = fileLock.withLock {
        val normalized = normalizeMemoryName(name) ?: return@withLock rejectedName(name)
        val (type, id) = scope.toColumns()
        val current = fileDao.getFile(type, id, category.toColumn(), normalized)
            ?: return@withLock MemoryWriteResult.Conflict(null)
        if (ifVersion != null && ifVersion != current.toDomain().version) {
            return@withLock MemoryWriteResult.Conflict(current.toDomain())
        }
        fileDao.delete(type, id, category.toColumn(), normalized)
        MemoryWriteResult.Success(null)
    }

    override suspend fun updateFileFields(
        scope: MemoryScope,
        category: MemoryCategory,
        name: String,
        newName: String,
        description: String,
        aliases: List<String>,
        body: String,
    ): MemoryWriteResult = fileLock.withLock {
        val normalized = normalizeMemoryName(name) ?: return@withLock rejectedName(name)
        val target = normalizeMemoryName(newName) ?: return@withLock rejectedName(newName)
        val (type, id) = scope.toColumns()
        val current = fileDao.getFile(type, id, category.toColumn(), normalized)
            ?: return@withLock MemoryWriteResult.Rejected("记忆文件不存在：$normalized")
        val extra = MemoryFrontmatter.parse(current.content).values.filterKeys { it !in EDITABLE_KEYS }
        val content = MemoryFrontmatter.compose(
            name = target,
            description = description,
            aliases = aliases,
            body = body,
            extra = extra,
        )
        // 重命名 = 先校冲突与正文、再单事务写新删旧；
        // 常驻/顺序从 current 继承：置顶状态跟着改名走，不随写新删旧丢失。
        if (target != normalized) {
            val existing = fileDao.getFile(type, id, category.toColumn(), target)
            if (existing != null) {
                return@withLock MemoryWriteResult.Rejected("已存在同名文件「$target」，无法重命名。")
            }
        }
        upsertContent(
            type = type,
            id = id,
            category = category,
            normalized = target,
            content = content,
            current = current,
            replaceOldName = normalized.takeIf { it != target },
        )
    }

    override suspend fun deleteScopeFiles(scope: MemoryScope) = fileLock.withLock {
        val (type, id) = scope.toColumns()
        fileDao.deleteByScope(type, id)
        changes?.deleteScope(type, id)
        Unit
    }

    // ---- 注入池（三级 × 两栏六宏）----

    override suspend fun setPinned(
        scope: MemoryScope,
        category: MemoryCategory,
        name: String,
        pinned: Boolean,
    ) = fileLock.withLock {
        val normalized = normalizeMemoryName(name) ?: return@withLock
        val (type, id) = scope.toColumns()
        fileDao.setPinned(type, id, category.toColumn(), normalized, pinned)
    }

    override suspend fun reorder(
        scope: MemoryScope,
        category: MemoryCategory,
        orderedNames: List<String>,
    ) = fileLock.withLock {
        val (type, id) = scope.toColumns()
        val normalized = orderedNames.mapNotNull(::normalizeMemoryName)
        fileDao.reorder(type, id, category.toColumn(), normalized)
    }

    // ---- 会话级清理 ----

    override suspend fun deleteSessionMemory(sessionId: String) = fileLock.withLock {
        changes?.deleteScope("SESSION", sessionId)
        fileDao.deleteByScope("SESSION", sessionId)
    }

    override suspend fun listNonGlobalScopes(): List<MemoryScope> =
        fileDao.listNonGlobalScopes().mapNotNull { row ->
            when (row.scope_type.uppercase()) {
                "SESSION" -> MemoryScope.session(row.scope_id)
                "ASSISTANT" -> MemoryScope.assistant(row.scope_id)
                else -> null
            }
        }

    // ---- 沉淀历史（memory_runs，三域键各查各的）----

    // ---- 内部收口 ----

    // 内容两道闸（敏感护栏 + 48KB）通过后落库；常驻/顺序必须从 current 继承（@Upsert 整行替换，漏带即被默认值清零）；
    // 新文件（current 空）排到该级该栏全列末尾（max sort_order + 1），常驻与否不影响排位。
    private suspend fun upsertContent(
        type: String,
        id: String,
        category: MemoryCategory,
        normalized: String,
        content: String,
        current: MemoryFileEntity?,
        replaceOldName: String? = null,
    ): MemoryWriteResult {
        findForbiddenMemoryContent(content)?.let {
            return MemoryWriteResult.Rejected("内容疑似包含 $it，已拒绝写入记忆。")
        }
        if (content.toByteArray().size > MemoryFile.MAX_BYTES) {
            return MemoryWriteResult.Rejected(
                "文件将超过 ${MemoryFile.MAX_BYTES / 1024}KB 上限，请合并重复条目、淘汰过时细节。",
            )
        }
        val entity = MemoryFileEntity(
            type, id, category.toColumn(), normalized, content, System.currentTimeMillis(),
            pinned = current?.pinned ?: false,
            sortOrder = current?.sortOrder ?: (fileDao.maxSortOrder(type, id, category.toColumn()) ?: -1) + 1,
        )
        if (replaceOldName != null && replaceOldName != normalized) {
            fileDao.replaceRenamed(replaceOldName, entity)
        } else {
            fileDao.upsert(entity)
        }
        return MemoryWriteResult.Success(entity.toDomain())
    }

    private fun versionMatches(ifVersion: String?, current: MemoryFileEntity?, allowCreate: Boolean): Boolean = when {
        ifVersion == null -> current != null || allowCreate
        ifVersion == NEW_FILE_VERSION -> current == null && allowCreate
        else -> current != null && MemoryFile.versionOf(current.content) == ifVersion
    }

    private fun rejectedName(name: String) =
        MemoryWriteResult.Rejected("文件名不合法 \"$name\"：请用简洁主题词（中文或英文，≤40 字，不带路径/特殊符号）。")
}

// 删的是完整一行时连换行一起去掉，不留空行。
private fun String.replaceAt(index: Int, length: Int, replacement: String): String {
    var start = index
    var end = index + length
    if (replacement.isEmpty()) {
        val atLineStart = start == 0 || this[start - 1] == '\n'
        val atLineEnd = end == this.length || this[end] == '\n'
        if (atLineStart && atLineEnd) {
            if (end < this.length) end++ else if (start > 0) start--
        }
    }
    return substring(0, start) + replacement + substring(end)
}
