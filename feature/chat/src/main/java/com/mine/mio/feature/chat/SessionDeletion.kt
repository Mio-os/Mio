package com.mine.mio.feature.chat

import com.mine.mio.core.domain.ChatSelection
import com.mine.mio.core.domain.repository.SessionRepository
import com.mine.mio.core.domain.session.SessionLifecycleCommands
import com.mine.mio.feature.chat.pipeline.DisplaySkinSnapshotStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal class SessionDeletion(
    private val host: ChatGenerationHost,
    private val commands: SessionLifecycleCommands,
    private val sessions: SessionRepository,
    private val selection: ChatSelection,
    private val skinSnapshots: DisplaySkinSnapshotStore,
) {
    fun delete(ids: List<String>) = host.scope.launch {
        try {
            commands.deleteSessions(ids)
            withContext(Dispatchers.IO) { ids.forEach { skinSnapshots.remove(it) } }
            ids.forEach {
                host.notifier.cancelForSession(it)
                host.sessions.evictSession(it)
            }
            if (selection.selectedSessionId.value in ids) {
                val fallback = sessions.observeMainSessions().first().firstOrNull { it.id !in ids }?.id
                if (fallback == null) selection.clearSession() else selection.selectSession(fallback)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            host.postErrorInternal(e.message ?: "删除会话失败")
        }
    }
}