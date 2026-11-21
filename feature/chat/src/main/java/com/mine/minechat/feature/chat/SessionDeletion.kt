package com.mine.minechat.feature.chat

import com.mine.minechat.core.domain.ChatSelection
import com.mine.minechat.core.domain.repository.SessionRepository
import com.mine.minechat.core.domain.session.SessionLifecycleCommands
import com.mine.minechat.feature.chat.message.DisplaySkinSnapshotStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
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
                val assistant = selection.currentAssistantId.value
                val fallback = sessions.latestWithMessages(assistant)?.id
                if (fallback == null) selection.clearSession() else selection.selectSession(fallback)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            host.postErrorInternal(e.message ?: "删除会话失败")
        }
    }
}