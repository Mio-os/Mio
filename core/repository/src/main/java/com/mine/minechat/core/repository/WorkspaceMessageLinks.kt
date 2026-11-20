package com.mine.minechat.core.repository

import com.mine.minechat.core.database.dao.MessageDao
import com.mine.minechat.core.database.dao.MessagePartDao
import com.mine.minechat.core.database.entity.MessageEntity
import com.mine.minechat.core.database.entity.MessagePartEntity
import com.mine.minechat.core.domain.workspace.*
import com.mine.minechat.core.model.ChatRole
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

@Serializable internal data class StoredChangeLink(
    val changeSetId: String, val version: Int = 1, val type: String = TYPE,
) {
    companion object { const val TYPE = MessagePartEntity.WORKSPACE_CHANGES }
}

private val linkJson = Json { encodeDefaults = true }

class WorkspaceMessageLinks(
    private val history: WorkspaceChanges, private val messages: MessageDao,
    private val parts: MessagePartDao, private val tx: TransactionRunner,
) {
    internal suspend fun prepare(session: String, reply: String) = history.references(ChangeAnchor(session, reply))

    internal suspend fun insert(reply: String, refs: List<ChangeRef>) {
        if (refs.isEmpty()) return
        parts.insertAll(refs.map {
            MessagePartEntity("workspace-changes:" + it.changeSetId + ":" + reply, reply, StoredChangeLink.TYPE,
                -2, linkJson.encodeToString(StoredChangeLink(it.changeSetId)))
        })
    }

    internal suspend fun linked(refs: List<ChangeRef>) { for (ref in refs) history.markLinked(ref) }

    suspend fun sweep() = history.sweep { anchor -> messages.getById(anchor.replyId)?.sessionId == anchor.sessionId }

    private val recovery = Mutex()
    @Volatile private var recovered = false

    suspend fun recover() {
        if (recovered) return
        recovery.withLock {
            if (!recovered) {
                attachPending()
                recovered = true
            }
        }
    }

    private suspend fun attachPending() = history.recoverUnlinked { ref, parent, regenerate, created ->
        val anchor = ref.anchor
        tx.run {
            val row = messages.getById(anchor.replyId)
            if (row == null) {
                val previous = regenerate?.let { messages.getById(it) }
                if (regenerate != null && (previous == null || previous.sessionId != anchor.sessionId)) return@run false
                if (previous == null && (parent == null || messages.getById(parent)?.sessionId != anchor.sessionId)) return@run false
                val group = previous?.let { it.swipeGroupId ?: it.id } ?: anchor.replyId
                val version = if (previous == null) 0 else (messages.getVersionsOfGroup(group).maxOfOrNull { it.versionIndex } ?: 0) + 1
                messages.clearSelectedOfGroup(group)
                messages.upsert(MessageEntity(anchor.replyId, anchor.sessionId, ChatRole.Assistant.name,
                    previous?.parentId ?: parent, group, versionIndex = version, content = "", modelId = null,
                    createdAt = created, finishedAt = created, interrupted = true))
            } else if (row.sessionId != anchor.sessionId || row.role != ChatRole.Assistant.name) return@run false
            val exists = parts.getByMessage(anchor.replyId).any {
                it.type == StoredChangeLink.TYPE && Json.decodeFromString<StoredChangeLink>(it.content).changeSetId == ref.changeSetId
            }
            if (!exists) insert(anchor.replyId, listOf(ref))
            true
        }
    }
}
