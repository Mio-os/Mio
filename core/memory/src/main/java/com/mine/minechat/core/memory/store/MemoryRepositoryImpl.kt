package com.mine.minechat.core.memory.store

import com.mine.minechat.core.memory.dao.MemoryFileDao
import com.mine.minechat.core.memory.dao.MemoryProgressDao
import com.mine.minechat.core.memory.dao.MemoryRunDao
import com.mine.minechat.core.memory.dao.MemorySceneDao
import com.mine.minechat.core.memory.entity.MemoryFileEntity
import com.mine.minechat.core.memory.entity.MemoryProgressEntity
import com.mine.minechat.core.memory.entity.MemorySceneEntity
import com.mine.minechat.core.memory.guard.findForbiddenMemoryContent
import com.mine.minechat.core.domain.repository.MemoryRepository
import com.mine.minechat.core.model.MemoryConsolidationRun
import com.mine.minechat.core.model.MemoryFile
import com.mine.minechat.core.model.MemorySceneCard
import com.mine.minechat.core.model.MemoryScope
import com.mine.minechat.core.model.MemoryWriteResult
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.UUID

/**
 * [MemoryRepository] 实现（方案 D4/D6）：读-校-写全部在写锁内一次完成（两个写入方并发覆盖的根治位）；
 * SESSION 域现场卡走版本链（写入锚链尾消息 id、读取按调用方给的祖先集选版，分叉各自演进）。
 * 文件库三域全放行（M3 后演进：SESSION 也能存文件——会话级手动新建/模型 session scope 直写）。
 */
internal class MemoryRepositoryImpl(
    private val fileDao: MemoryFileDao,
    private val sceneDao: MemorySceneDao,
    private val progressDao: MemoryProgressDao,
    private val runDao: MemoryRunDao,
) : MemoryRepository {

    companion object {
        /** "new" = 新建（domain 无此常量——UI 不该用，只在模型工具与实现层之间约定）。 */
        const val NEW_FILE_VERSION = "new"

        /** 会话卡版本保留数（方案 D6）。 */
        const val SCENE_KEEP_VERSIONS = 20

        /** SQLite 变量上限保守批（对齐 knowledge getTextsByIds 的 900 分块）。 */
        private const val DELETE_BATCH = 900

        private val EDITABLE_KEYS = setOf(
            MemoryFrontmatter.KEY_NAME,
            MemoryFrontmatter.KEY_TITLE,
            MemoryFrontmatter.KEY_DESCRIPTION,
            MemoryFrontmatter.KEY_ALIASES,
        )
    }

    private val fileLock = Mutex()
    private val sceneLock = Mutex()

    // ---- 文件库（三域：GLOBAL / ASSISTANT / SESSION〔M3 后演进放行，会话文件与本会话生命周期同寿〕）----

    override fun filesFlow(scope: MemoryScope): Flow<List<MemoryFile>> {
        val (type, id) = scope.toColumns()
        return fileDao.observeByScope(type, id).map { entities -> entities.map { it.toDomain() } }
    }

    override suspend fun getFiles(scope: MemoryScope): List<MemoryFile> {
        val (type, id) = scope.toColumns()
        return fileDao.getByScope(type, id).map { it.toDomain() }
    }

    override suspend fun getFile(scope: MemoryScope, path: String): MemoryFile? {
        val normalized = normalizeMemoryPath(path) ?: return null
        val (type, id) = scope.toColumns()
        return fileDao.getFile(type, id, normalized)?.toDomain()
    }

    override suspend fun writeFile(scope: MemoryScope, path: String, content: String, ifVersion: String?): MemoryWriteResult =
        fileLock.withLock {
            val normalized = normalizeMemoryPath(path) ?: return@withLock rejectedPath(path)
            val (type, id) = scope.toColumns()
            val current = fileDao.getFile(type, id, normalized)
            if (!versionMatches(ifVersion, current, allowCreate = true)) {
                return@withLock MemoryWriteResult.Conflict(current?.toDomain())
            }
            upsertContent(type, id, normalized, content, current)
        }

    override suspend fun replaceInFile(
        scope: MemoryScope,
        path: String,
        oldStr: String,
        newStr: String,
        ifVersion: String?,
    ): MemoryWriteResult = fileLock.withLock {
        val normalized = normalizeMemoryPath(path) ?: return@withLock rejectedPath(path)
        val (type, id) = scope.toColumns()
        val current = fileDao.getFile(type, id, normalized)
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
        upsertContent(type, id, normalized, content, current)
    }

    override suspend fun appendToFile(scope: MemoryScope, path: String, line: String, ifVersion: String?): MemoryWriteResult =
        fileLock.withLock {
            val normalized = normalizeMemoryPath(path) ?: return@withLock rejectedPath(path)
            val (type, id) = scope.toColumns()
            val current = fileDao.getFile(type, id, normalized)
                ?: return@withLock MemoryWriteResult.Conflict(null)
            if (!versionMatches(ifVersion, current, allowCreate = false)) {
                return@withLock MemoryWriteResult.Conflict(current.toDomain())
            }
            val separator = if (current.content.isEmpty() || current.content.endsWith("\n")) "" else "\n"
            val content = current.content + separator + line.trimEnd('\n', '\r') + "\n"
            upsertContent(type, id, normalized, content, current)
        }

    override suspend fun deleteFile(scope: MemoryScope, path: String, ifVersion: String?): MemoryWriteResult =
        fileLock.withLock {
            val normalized = normalizeMemoryPath(path) ?: return@withLock rejectedPath(path)
            val (type, id) = scope.toColumns()
            val current = fileDao.getFile(type, id, normalized)
                ?: return@withLock MemoryWriteResult.Conflict(null)
            if (ifVersion != null && ifVersion != current.toDomain().version) {
                return@withLock MemoryWriteResult.Conflict(current.toDomain())
            }
            fileDao.delete(type, id, normalized)
            MemoryWriteResult.Success(null)
        }

    override suspend fun updateFileFields(
        scope: MemoryScope,
        path: String,
        title: String,
        description: String,
        aliases: List<String>,
        body: String,
    ): MemoryWriteResult = fileLock.withLock {
        val normalized = normalizeMemoryPath(path) ?: return@withLock rejectedPath(path)
        val (type, id) = scope.toColumns()
        val current = fileDao.getFile(type, id, normalized)
            ?: return@withLock MemoryWriteResult.Rejected("记忆文件不存在：$normalized")
        val extra = MemoryFrontmatter.parse(current.content).values.filterKeys { it !in EDITABLE_KEYS }
        val content = MemoryFrontmatter.compose(
            name = memoryNameOf(normalized),
            title = title,
            description = description,
            aliases = aliases,
            body = body,
            extra = extra,
        )
        upsertContent(type, id, normalized, content, current)
    }

    override suspend fun deleteScopeFiles(scope: MemoryScope) {
        val (type, id) = scope.toColumns()
        fileDao.deleteByScope(type, id)
    }

    // ---- 会话状态卡（SESSION）----

    override suspend fun readSceneCard(sessionId: String, ancestorMessageIds: Set<String>): MemorySceneCard? {
        val versions = sceneDao.getVersionsOfSession(sessionId)
        return pickSceneVersion(versions, ancestorMessageIds)?.toDomain()
    }

    override suspend fun readLatestSceneCard(sessionId: String): MemorySceneCard? =
        sceneDao.getVersionsOfSession(sessionId).firstOrNull()?.toDomain()

    override suspend fun writeSceneCard(sessionId: String, anchorMessageId: String, content: String): MemorySceneCard =
        sceneLock.withLock {
            findForbiddenMemoryContent(content)?.let { error("内容疑似包含 $it，已拒绝写入记忆。") }
            if (content.toByteArray().size > MemoryFile.MAX_BYTES) {
                error("状态卡将超过 ${MemoryFile.MAX_BYTES / 1024}KB 上限，请精简事件列表。")
            }
            // 版本序必须严格递增（同毫秒连写会让 created_at 倒排不稳定——分叉切换写卡可能踩中）
            val latestAt = sceneDao.getVersionsOfSession(sessionId).firstOrNull()?.createdAt ?: 0L
            val entity = MemorySceneEntity(
                id = UUID.randomUUID().toString(),
                sessionId = sessionId,
                anchorMessageId = anchorMessageId,
                content = content,
                createdAt = maxOf(System.currentTimeMillis(), latestAt + 1),
            )
            sceneDao.insert(entity)
            sceneDao.trimToRecent(sessionId, SCENE_KEEP_VERSIONS)
            entity.toDomain()
        }

    override suspend fun deleteSessionMemory(sessionId: String) {
        sceneDao.deleteBySession(sessionId)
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

    /** 内容两道闸（敏感护栏 + 48KB）通过后落库，返回 Success；闸不过返回 Rejected。 */
    private suspend fun upsertContent(
        type: String,
        id: String,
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
        val entity = MemoryFileEntity(type, id, normalized, content, System.currentTimeMillis())
        fileDao.upsert(entity)
        return MemoryWriteResult.Success(entity.toDomain())
    }

    private fun versionMatches(ifVersion: String?, current: MemoryFileEntity?, allowCreate: Boolean): Boolean = when {
        ifVersion == null -> current != null || allowCreate
        ifVersion == NEW_FILE_VERSION -> current == null && allowCreate
        else -> current != null && MemoryFile.versionOf(current.content) == ifVersion
    }

    private fun rejectedPath(path: String) =
        MemoryWriteResult.Rejected("路径不合法 \"$path\"：请用以 .md 结尾的绝对路径，如 /topics/food.md。")
}

/** 版本链选版：祖先集内最新的锚（分叉各自演进互不污染，方案 D6；DAO 已按 created_at 倒排）。 */
internal fun pickSceneVersion(
    versions: List<MemorySceneEntity>,
    ancestorMessageIds: Set<String>,
): MemorySceneEntity? = versions.firstOrNull { it.anchorMessageId in ancestorMessageIds }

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
