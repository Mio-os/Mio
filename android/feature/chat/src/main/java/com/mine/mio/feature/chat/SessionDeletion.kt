package com.mine.mio.feature.chat

import com.mine.mio.core.domain.ChatSelection
import com.mine.mio.core.domain.repository.SessionRepository
import com.mine.mio.core.domain.session.SessionLifecycleCommands
import com.mine.mio.core.model.ChatSession
import com.mine.mio.feature.chat.pipeline.DisplaySkinSnapshotStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal fun interface SessionDeletionPort {
    fun delete(ids: List<String>)
}

internal class SessionDeletion(
    private val host: ChatGenerationHost,
    private val commands: SessionLifecycleCommands,
    private val sessions: SessionRepository,
    private val selection: ChatSelection,
    private val skinSnapshots: DisplaySkinSnapshotStore,
) : SessionDeletionPort {
    override fun delete(ids: List<String>) {
        host.scope.launch {
            try {
                commands.deleteSessions(ids)
                withContext(Dispatchers.IO) { ids.forEach { skinSnapshots.remove(it) } }
                ids.forEach {
                    host.notifier.cancelForSession(it)
                    host.sessions.evictSession(it)
                }
                if (selection.selectedSessionId.value in ids) {
                    val fallback = selectDeletionFallback(
                        sessions = sessions.observeMainSessions().first(),
                        deletedIds = ids,
                        activeWorkspaceId = selection.currentWorkspaceId.value,
                    )
                    if (fallback == null) selection.clearSession() else selection.selectSession(fallback)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                host.postErrorInternal(e.message ?: "删除会话失败")
            }
        }
    }
}

// 严格按当前工作区筛选删除后的接替会话：绝不跨工作区跳到默认工作区或其他工作区；
// 当前工作区删空返回 null，进入懒创建新聊天空态（侧边栏显示「暂无」）。
internal fun selectDeletionFallback(
    sessions: List<ChatSession>,
    deletedIds: Collection<String>,
    activeWorkspaceId: String,
): String? {
    val targetWs = activeWorkspaceId.trim()
    val isDefaultWs = targetWs.isBlank() || targetWs == "default"
    return sessions.firstOrNull { session ->
        if (session.id in deletedIds) return@firstOrNull false
        val ownerWs = session.config?.workspaceId?.trim().orEmpty()
        if (isDefaultWs) ownerWs.isBlank() || ownerWs == "default" else ownerWs == targetWs
    }?.id
}