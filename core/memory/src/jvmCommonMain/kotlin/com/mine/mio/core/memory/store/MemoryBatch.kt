package com.mine.mio.core.memory.store

import androidx.room.immediateTransaction
import androidx.room.useWriterConnection
import com.mine.mio.core.domain.repository.SessionRepository
import com.mine.mio.core.domain.session.ConversationMemoryOwner
import com.mine.mio.core.domain.tool.ToolCallContext
import com.mine.mio.core.memory.db.MemoryDatabase
import com.mine.mio.core.memory.tool.*
import com.mine.mio.core.model.MemoryFile
import com.mine.mio.core.model.MemoryScope
import com.mine.mio.core.model.ToolResultContent
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.JsonObject

internal class MemoryVersionConflict(name: String) : IllegalStateException("版本冲突，请重新核对：$name")

internal class MemoryBatch(
    val id: String, val scope: MemoryScope, val sources: List<String>,
    private val owner: ConversationMemoryOwner, sessions: SessionRepository,
    private val db: MemoryDatabase, private val live: MemoryRepositoryImpl,
    private val sourceTimes: Map<String, Long> = emptyMap(),
    private val evidenceSession: String = owner.sessionId.orEmpty(),
) {
    private val fileDao = db.memoryFileDao()
    private val draft = MemoryDraftFiles(fileDao)
    private val edits = MemoryChangeSet(id)
    private val store = MemoryRepositoryImpl(draft)
    private val resolver = object : MemoryContextResolver {
        override suspend fun sessionId() = owner.sessionId
        override suspend fun assistantId() = owner.assistantId
    }
    private val fileTools = memoryFileTools(sessions, store, resolver).associateBy { it.definition.name }
    private val mutex = Mutex()
    private var readFiles = false
    private val errors = mutableMapOf<String, String>()

    var used = false
        private set

    suspend fun invoke(name: String, args: JsonObject, call: ToolCallContext): ToolResultContent = mutex.withLock {
        used = true
        val tool = fileTools.getValue(name)
        if (name == "memory_read") {
            val result = tool.invoke(args, call)
            if (!result.isError) readFiles = true
            return result
        }
        val target = resolver.resolveTarget(args.argString("scope"), args.argString("category"))
        val file = normalizeMemoryName(args.argString("name"))
        val key = target.scope?.let { FileKey(it.type.name, it.id, target.category!!.name, file.orEmpty()) }
        val errorKey = key.toString() + args.argString("scope")
        fun reject(reason: String): ToolResultContent {
            errors[errorKey] = reason
            return ToolResultContent(reason, isError = true)
        }
        if (target.error != null || key == null || file == null) return reject(target.error ?: "文件名不合法")
        val before = draft.getFile(key.type, key.owner, key.category, key.name)
        val ref = args.argString("source")
        val message = ref.takeIf { it in sources } ?: ref.toIntOrNull()?.let { sources.getOrNull(it - 1) }
            ?: sources.singleOrNull()?.takeIf { ref.isBlank() }
        val files = draft.originals.values.filterNotNull()
        val sourceFile = files.firstOrNull { it.sourceRef() == ref }
            ?: files.singleOrNull { ref.isNotBlank() && MemoryFile.versionOf(it.content) == ref }
            ?: before?.takeIf { sources.isEmpty() && ref.isBlank() }
        if (message == null && sourceFile == null) return reject("请提供本批消息编号 source 或读过的来源文件版本。")
        val result = tool.invoke(args, call)
        if (result.isError) return reject(result.text)
        errors.remove(errorKey)
        val after = draft.writes[key]
        val evidence = Evidence(session = evidenceSession, message = message.orEmpty(),
            at = sourceTimes[message] ?: 0, file = sourceFile?.sourceRef().orEmpty())
        edits.note(factEdits(key, before, after), evidence, args.argString("forget") == "true")
        result
    }

    suspend fun commit(requireRead: Boolean = true, recordReceipt: Boolean = false): Pair<List<String>, List<String>> = mutex.withLock {
        check(!requireRead || readFiles) { "写入前须先读取记忆" }
        check(errors.isEmpty()) { errors.values.joinToString("；") }
        live.fileLock.withLock {
            db.useWriterConnection { transactor ->
                transactor.immediateTransaction {
                val changed = mutableListOf<String>()
                val deleted = mutableListOf<String>()
                val facts = mutableListOf<FactEdit>()
                val currentRows = draft.originals.mapValues { (key, old) ->
                    val current = fileDao.getFile(key.type, key.owner, key.category, key.name)
                    if (current?.content != old?.content) throw MemoryVersionConflict(key.name)
                    current
                }
                for ((key, next) in draft.writes) {
                    val old = draft.originals[key]
                    val current = currentRows[key]
                    if (next?.content == old?.content) continue
                    val label = "${key.type}/${key.category}/${key.name}"
                    facts += factEdits(key, old, next)
                    if (next == null) {
                        fileDao.delete(key.type, key.owner, key.category, key.name)
                        deleted += label
                    } else {
                        fileDao.upsert(next.copy(pinned = current?.pinned ?: false,
                            sortOrder = current?.sortOrder ?: ((fileDao.maxSortOrder(key.type, key.owner, key.category) ?: -1) + 1)))
                        changed += label
                    }
                }
                val journal = db.memoryChangeDao()
                val rows = edits.rows(facts, System.currentTimeMillis(), journal)
                if (rows.isNotEmpty() && sources.isNotEmpty()) {
                    val forgotten = journal.forgottenSources(evidenceSession).toSet()
                    check(rows.none { it.sourceMessage in forgotten }) { "原始依据已被遗忘，请重新选取来源" }
                }
                for (row in rows.filter { it.forgotten }) {
                    journal.forget(row.lineage)
                }
                journal.insert(rows)
                if (recordReceipt) db.memoryRunDao().insertReceipt(
                    com.mine.mio.core.memory.entity.MemoryProgressEntity("AUTOMATION_RUN", id, id, System.currentTimeMillis())
                )
                changed to deleted
                }
            }
        }
    }
}

private fun com.mine.mio.core.memory.entity.MemoryFileEntity.sourceRef() =
    "$scopeType/$scopeId/$category/$name@${MemoryFile.versionOf(content)}"
