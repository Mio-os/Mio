package com.mine.minechat.core.workenv.changes

import com.mine.minechat.core.domain.workspace.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.concurrent.read
import kotlin.concurrent.write
import java.util.concurrent.locks.ReentrantReadWriteLock
import java.util.concurrent.ConcurrentHashMap

class WorkspaceChangeHistory(
    root: File,
    private val workspaceRoot: (String) -> File?,
    private val workspaceName: (String) -> String?,
) : WorkspaceChanges {
    private val storage = ChangeStorage(root)
    private val live = ConcurrentHashMap.newKeySet<String>()
    private val archiveLock = ReentrantReadWriteLock()
    private val locks = ConcurrentHashMap<String, Any>()
    private val activeShells = ConcurrentHashMap<String, Int>()
    fun <T> locked(env: String, action: () -> T): T = archiveLock.read {
        synchronized(locks.computeIfAbsent(env) { Any() }) { action() }
    }

    suspend fun <T> whileShellRuns(env: String, action: suspend () -> T): T {
        locked(env) { activeShells.merge(env, 1, Int::plus) }
        return try { action() } finally { locked(env) { activeShells.computeIfPresent(env) { _, n -> (n - 1).takeIf { it > 0 } } } }
    }

    /** Caller supplies normalized, already authorized paths inside the private mount. */
    internal fun <T> record(
        anchor: ChangeAnchor, env: String, name: String, paths: List<String>, content: String?,
        parentId: String?, regenerateId: String?, unsupported: (UnsupportedEntry) -> T, action: () -> T,
    ): T = archiveLock.read { locked(env) {
        val root = requireNotNull(workspaceRoot(env)) { "原工作区已删除" }
        val file = storage.manifest(anchor, env)
        val tree = ChangeTree(root.canonicalFile, storage, storage.blobs(file))
        var record = if (file.exists()) recover(file, storage.read(file)) else
            Manifest(anchor.sessionId, anchor.replyId, env, name, parentId = parentId, regenerateId = regenerateId)
        check(record.state == "ready" && record.pending == null) { "变更记录待恢复" }
        val before = try { tree.snapshot(paths, true) } catch (entry: UnsupportedEntry) { return@locked unsupported(entry) }
        val parents = tree.missingParents(paths)
        val expected = when {
            content != null -> {
                val bytes = content.toByteArray()
                mapOf(paths.single() to storage.capture(bytes.inputStream(), tree.blobs, bytes.size.toLong()))
            }
            paths.size == 2 -> before.filterKeys { it == paths[0] || it.startsWith(paths[0] + "/") }
                .mapKeys { (path, _) -> paths[1] + path.removePrefix(paths[0]) }
            else -> emptyMap()
        } + parents.associateWith { directory }
        val intent = Operation(paths, before, expected, parents, paths.size == 2)
        record = record.copy(pending = intent, summary = null)
        live.add(record.changeSetId)
        storage.save(file, record)
        try {
            action()
        } finally {
            settle(file, record, tree)
        }
    } }

    private fun settle(file: File, record: Manifest, tree: ChangeTree): Manifest {
        val op = requireNotNull(record.pending)
        val actual = tree.snapshot(op.paths, false) + op.parents.mapNotNull { p -> tree.node(p)?.let { p to it } }
        // Recovery may encounter later, unobserved writes. Never adopt their bytes as the agent's work.
        val unknown = (actual.keys + op.before.keys + op.after.keys).filter { path ->
            actual[path] != op.before[path] && actual[path] != op.after[path]
        }
        val known = if (unknown.isEmpty()) actual else actual.toMutableMap().apply {
            for (path in unknown) {
                val old = op.before[path]
                if (old == null) remove(path) else put(path, old)
            }
        }
        val operations = if (op.before == known) record.operations else record.operations + op.copy(after = known)
        return record.copy(operations = operations, pending = null, conflict = record.conflict ?: unknown.firstOrNull())
            .also { storage.save(file, it) }
    }

    private fun recover(file: File, value: Manifest): Manifest {
        if (value.pending == null && value.state != "undoing") return value
        val root = workspaceRoot(value.workenvId) ?: return value
        val tree = ChangeTree(root.canonicalFile, storage, storage.blobs(file))
        if (value.pending != null) return settle(file, value, tree)
        val versions = ChangeVersions(value.operations)
        if (activeShells.containsKey(value.workenvId)) return value
        val recovered = try {
            ChangeUndo(tree, versions).restore(versions.after, versions.before)
            value.copy(state = "ready")
        } catch (conflict: UndoConflict) {
            value.copy(state = "blocked", conflict = conflict.path)
        } catch (unsupported: UnsupportedEntry) {
            value.copy(state = "blocked", conflict = unsupported.rel)
        }
        return recovered.also { storage.save(file, it) }
    }

    private fun files(anchor: ChangeAnchor) = storage.reply(anchor).listFiles { f -> f.extension == "json" }.orEmpty()
    private fun find(ref: ChangeRef): File = files(ref.anchor).firstOrNull {
        storage.read(it).changeSetId == ref.changeSetId
    } ?: error("变更记录不存在")

    private fun <T> access(file: File, anchor: ChangeAnchor, block: (Manifest) -> T): T {
        val id = storage.read(file).workenvId
        return locked(id) {
            val record = storage.read(file)
            require(record.sessionId == anchor.sessionId && record.replyId == anchor.replyId)
            block(recover(file, record))
        }
    }

    private fun summary(file: File, record: Manifest): List<ChangeFile> {
        record.summary?.let { return it.map(StoredRow::toFile) }
        val verified = ChangeVersions(record.operations).files(storage, storage.blobs(file))
        val conflict = record.conflict
        val rows = if (conflict == null || verified.any { it.path == conflict }) verified
            else (verified + ChangeFile(conflict, kind = "conflict")).sortedBy { it.path }
        storage.save(file, record.copy(summary = rows.map(::StoredRow)))
        return rows
    }

    override suspend fun cards(anchor: ChangeAnchor, limit: Int): List<ChangeCard> = withContext(Dispatchers.IO) {
        files(anchor).mapNotNull { file ->
            access(file, anchor) { record ->
                val rows = summary(file, record)
                val name = workspaceName(record.workenvId)
                if (rows.isEmpty()) null else ChangeCard(ChangeRef(anchor, record.changeSetId),
                    name ?: record.workenvNameAtWrite, record.state == "undone", name == null, rows.take(limit),
                    rows.sumOf { it.added }, rows.sumOf { it.removed }, rows.count { it.countsAsFile }, rows.size)
            }
        }
    }

    override suspend fun page(ref: ChangeRef, offset: Int, limit: Int): List<ChangeFile> = withContext(Dispatchers.IO) {
        val file = find(ref)
        access(file, ref.anchor) { record ->
            require(record.changeSetId == ref.changeSetId)
            val rows = record.summary ?: return@access summary(file, record).drop(offset).take(limit)
            rows.asSequence().drop(offset).take(limit).map(StoredRow::toFile).toList()
        }
    }

    override suspend fun detail(ref: ChangeRef, path: String): String = withContext(Dispatchers.IO) {
        val file = find(ref)
        access(file, ref.anchor) { record ->
            require(record.changeSetId == ref.changeSetId)
            val row = summary(file, record).first { it.path == path }
            val versions = ChangeVersions(record.operations)
            val source = row.previousPath ?: path
            val action = when {
                row.kind == "conflict" -> "待核对"
                row.previousPath != null -> "移动　$source → $path"
                versions.before[path] == null -> "新增"
                versions.after[path] == null -> "删除"
                else -> "修改"
            }
            val body = when (row.kind) {
                "directory" -> "目录"
                "conflict" -> "文件在操作中断后已变更，无法确定行数"
                "binary" -> {
                    val from = versions.before[source]?.bytes ?: 0L
                    val to = versions.after[path]?.bytes ?: 0L
                    "二进制文件　$from → $to 字节"
                }
                else -> versions.diff(storage, storage.blobs(file), source, path, true).preview.ifEmpty { "文件内容无行差异" }
            }
            "$action · ${record.workenvNameAtWrite}\n$body"
        }
    }

    override suspend fun undo(ref: ChangeRef): String? = withContext(Dispatchers.IO) {
        try {
            val file = find(ref)
            access(file, ref.anchor) { record ->
                require(record.changeSetId == ref.changeSetId)
                if (record.state == "undone") return@access null
                val root = workspaceRoot(record.workenvId) ?: return@access "原工作区已删除"
                if (activeShells.containsKey(record.workenvId)) return@access "工作区使用中"
                record.conflict?.let { return@access "文件已变更：$it" }
                val tree = ChangeTree(root.canonicalFile, storage, storage.blobs(file))
                ChangeUndo(tree, ChangeVersions(record.operations)).execute(storage, file, record)
            }
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            "无法撤销：" + (e.message ?: e.javaClass.simpleName)
        }
    }

    override suspend fun references(anchor: ChangeAnchor): List<ChangeRef> = withContext(Dispatchers.IO) {
        files(anchor).mapNotNull { file ->
            val (record, empty) = access(file, anchor) { it to summary(file, it).isEmpty() }
            if (empty) {
                if (!record.linked) discard(file, record)
                null
            } else ChangeRef(anchor, record.changeSetId)
        }
    }

    override suspend fun markLinked(ref: ChangeRef) = withContext(Dispatchers.IO) {
        val file = find(ref)
        access(file, ref.anchor) { record ->
            if (!record.linked) storage.save(file, record.copy(linked = true))
            live.remove(record.changeSetId)
            Unit
        }
    }

    override suspend fun recoverUnlinked(attach: suspend (ChangeRef, String?, String?, Long) -> Boolean) =
        withContext(Dispatchers.IO) {
            for (file in manifests()) try {
                val record = storage.read(file)
                val anchor = ChangeAnchor(record.sessionId, record.replyId)
                if (record.changeSetId in live || (record.linked && record.pending == null && record.state != "undoing")) continue
                val needsLink = access(file, anchor) { recovered ->
                    !recovered.linked && summary(file, recovered).isNotEmpty()
                }
                if (needsLink) {
                    val ref = ChangeRef(anchor, record.changeSetId)
                    if (attach(ref, record.parentId, record.regenerateId, record.createdAt)) markLinked(ref)
                    else discard(file, record)
                } else if (!record.linked) discard(file, record)
            } catch (e: kotlinx.coroutines.CancellationException) { throw e }
            catch (e: Exception) {
                com.mine.minechat.core.model.log.MineLog.w("WorkEnv", "无法恢复变更记录 " + file.name, e)
            }
            archiveLock.write {
                for (session in storage.root.listFiles().orEmpty().filter { it.isDirectory }) {
                    try { storage.prune(session) } catch (e: Exception) {
                        com.mine.minechat.core.model.log.MineLog.w("WorkEnv", "无法整理历史版本 " + session.name, e)
                    }
                }
            }
        }

    private fun discard(file: File, record: Manifest) = archiveLock.write {
        locked(record.workenvId) {
            if (file.isFile) {
                recover(file, storage.read(file))
                check(file.delete())
                live.remove(record.changeSetId)
                storage.prune(requireNotNull(file.parentFile.parentFile))
            }
        }
        Unit
    }

    internal fun manifests() = storage.root.listFiles().orEmpty().flatMap { session ->
        session.listFiles().orEmpty().filter { it.isDirectory && it.name != "blobs" }
            .flatMap { reply -> reply.listFiles { f -> f.extension == "json" }.orEmpty().toList() }
    }

    override suspend fun sweep(isRetained: suspend (ChangeAnchor) -> Boolean) = withContext(Dispatchers.IO) {
        for (file in manifests()) {
            val value = storage.read(file)
            val anchor = ChangeAnchor(value.sessionId, value.replyId)
            if (value.linked && !isRetained(anchor)) discard(file, value)
        }
    }
}
