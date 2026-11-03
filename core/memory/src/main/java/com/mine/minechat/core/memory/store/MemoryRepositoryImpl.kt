package com.mine.minechat.core.memory.store

import com.mine.minechat.core.memory.dao.MemoryFileDao
import com.mine.minechat.core.memory.dao.MemoryProgressDao
import com.mine.minechat.core.memory.dao.MemoryRunDao
import com.mine.minechat.core.memory.entity.MemoryFileEntity
import com.mine.minechat.core.memory.entity.MemoryProgressEntity
import com.mine.minechat.core.memory.guard.findForbiddenMemoryContent
import com.mine.minechat.core.domain.repository.MemoryRepository
import com.mine.minechat.core.model.MemoryCategory
import com.mine.minechat.core.model.MemoryConsolidationRun
import com.mine.minechat.core.model.MemoryFile
import com.mine.minechat.core.model.MemoryScope
import com.mine.minechat.core.model.MemoryWriteResult
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * [MemoryRepository] 实现：读-校-写全部在写锁内一次完成（两个写入方并发覆盖的根治位）；
 * 四元组定位 = scope + category + name（栏是一等列，名字唯一性在同一级同一栏内）。
 */
internal class MemoryRepositoryImpl(
    private val fileDao: MemoryFileDao,
    private val progressDao: MemoryProgressDao,
    private val runDao: MemoryRunDao,
) : MemoryRepository {

    companion object {
        /** "new" = 新建（domain 无此常量——UI 不该用，只在模型工具与实现层之间约定）。 */
        const val NEW_FILE_VERSION = "new"

        /** SQLite 变量上限保守批（对齐 knowledge getTextsByIds 的 900 分块）。 */
        private const val DELETE_BATCH = 900

        private val EDITABLE_KEYS = setOf(
            MemoryFrontmatter.KEY_NAME,
            MemoryFrontmatter.KEY_DESCRIPTION,
            MemoryFrontmatter.KEY_ALIASES,
        )
    }

    private val fileLock = Mutex()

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
        // 重命名 = 写新删旧一次完成（同栏同名冲突先查）
        if (target != normalized) {
            val existing = fileDao.getFile(type, id, category.toColumn(), target)
            if (existing != null) {
                return@withLock MemoryWriteResult.Rejected("已存在同名文件「$target」，无法重命名。")
            }
            fileDao.delete(type, id, category.toColumn(), normalized)
        }
        // 旧名/新名都传 current（upsertContent 只取其常驻/顺序两列）：改名 = 同一条记忆换名，
        // 置顶状态跟着走，不随「写新删旧」丢失。
        upsertContent(type, id, category, target, content, current)
    }

    override suspend fun deleteScopeFiles(scope: MemoryScope) {
        val (type, id) = scope.toColumns()
        fileDao.deleteByScope(type, id)
    }

    // ---- 注入池（三级 × 两栏六宏）----

    override suspend fun setPinned(
        scope: MemoryScope,
        category: MemoryCategory,
        name: String,
        pinned: Boolean,
        sortOrder: Int,
    ) = fileLock.withLock {
        val normalized = normalizeMemoryName(name) ?: return@withLock
        val (type, id) = scope.toColumns()
        fileDao.setPinned(type, id, category.toColumn(), normalized, pinned, sortOrder)
    }

    override suspend fun reorderPinned(
        scope: MemoryScope,
        category: MemoryCategory,
        orderedNames: List<String>,
    ) = fileLock.withLock {
        val (type, id) = scope.toColumns()
        orderedNames.forEachIndexed { index, raw ->
            val normalized = normalizeMemoryName(raw) ?: return@forEachIndexed
            fileDao.setSortOrder(type, id, category.toColumn(), normalized, index)
        }
    }

    // ---- 会话级清理 ----

    override suspend fun deleteSessionMemory(sessionId: String) {
        fileDao.deleteByScope("SESSION", sessionId)
        progressDao.deleteSessionProgress(sessionId)
    }

    override suspend fun deleteGlobalProgressByMessages(messageIds: List<String>) {
        messageIds.chunked(DELETE_BATCH).forEach { progressDao.deleteGlobalProgressByMessages(it) }
    }

    // ---- 沉淀历史（memory_runs，三域键各查各的）----

    override fun runsFlow(scope: MemoryScope): Flow<List<MemoryConsolidationRun>> {
        val (type, id) = scope.toColumns()
        return runDao.runsByScope(type, id).map { entities -> entities.map { it.toDomain() } }
    }

    override suspend fun clearRuns(scope: MemoryScope) {
        val (type, id) = scope.toColumns()
        runDao.clearByScope(type, id)
    }

    // ---- 内部收口 ----

    /**
     * 内容两道闸（敏感护栏 + 48KB）通过后落库，返回 Success；闸不过返回 Rejected。
     *
     * ⚠ 常驻/顺序**必须**从 [current]（已有行）继承：[fileDao.upsert] 是 `@Upsert` **整行替换**，
     * 构造实体时漏带这两列 = 被默认值（关/0）清零——置顶的记忆被一次编辑或沉淀改写就**静默掉出
     * 注入池**（复现路径含模型的 memory 写入工具）。[current] = null = 新建文件 → 默认关/0。
     */
    private suspend fun upsertContent(
        type: String,
        id: String,
        category: MemoryCategory,
        normalized: String,
        content: String,
        current: MemoryFileEntity?,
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
            sortOrder = current?.sortOrder ?: 0,
        )
        fileDao.upsert(entity)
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

/** 整理进度写入（consolidate/ 沉淀器专用口，不经 domain 接口）。 */
internal suspend fun recordProgress(
    progressDao: MemoryProgressDao,
    scope: MemoryScope,
    messageIds: List<String>,
    at: Long = System.currentTimeMillis(),
) {
    if (messageIds.isEmpty()) return
    val (type, id) = scope.toColumns()
    progressDao.insertAll(messageIds.map { MemoryProgressEntity(type, id, it, at) })
}

/** 删的是完整一行时连换行一起去掉，不留空行（rikkahub 同款语义）。 */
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
