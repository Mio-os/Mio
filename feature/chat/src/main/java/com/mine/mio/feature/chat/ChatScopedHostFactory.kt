package com.mine.mio.feature.chat

import android.app.Application
import com.mine.mio.core.domain.ChatSelection
import com.mine.mio.core.domain.repository.AssistantRepository
import com.mine.mio.core.domain.repository.MessageRepository
import com.mine.mio.core.domain.repository.ModelRepository
import com.mine.mio.core.domain.repository.ProviderRepository
import com.mine.mio.core.domain.repository.SessionRepository
import com.mine.mio.core.domain.repository.SettingsRepository
import com.mine.mio.feature.chat.pipeline.DisplaySkinSnapshotStore
import kotlinx.coroutines.cancel
import org.koin.core.Koin

// 按会话创建页面作用域的 ChatGenerationHost（子代理页专用）：
// 有界 LRU（上限 16）+ 切节点自动全清并取消协程，杜绝子代理宿主与采集协程永久泄漏。
internal class ChatScopedHostFactory(private val koin: Koin) {

    internal data class ScopedHost(val selection: ChatSelection, val host: ChatGenerationHost)

    private val hosts = LinkedHashMap<String, ScopedHost>(16, 0.75f, true)

    @Synchronized
    fun create(sessionId: String, selection: ChatSelection): ScopedHost {
        hosts[sessionId]?.let { return it }
        val created = ScopedHost(selection, build(selection, sessionId))
        hosts[sessionId] = created
        trimOverflowLocked()
        return created
    }

    @Synchronized
    fun find(sessionId: String?): ChatGenerationHost? = sessionId?.let { hosts[it]?.host }

    @Synchronized
    fun clearAll() {
        hosts.values.forEach { it.host.scope.cancel() }
        hosts.clear()
    }

    private fun trimOverflowLocked() {
        val it = hosts.entries.iterator()
        while (hosts.size > MAX_SCOPED_HOSTS && it.hasNext()) {
            val entry = it.next()
            if (!entry.value.host.isSessionBusy(entry.key)) {
                entry.value.host.scope.cancel()
                it.remove()
            }
        }
    }

    private fun build(selection: ChatSelection, sessionId: String): ChatGenerationHost {
        return ChatGenerationHost(
            application = koin.get<Application>(),
            foreground = koin.get(),
            viewState = koin.get(),
            selection = selection,
            presentation = koin.get(),
            modelRepo = koin.get<ModelRepository>(),
            assistantRepo = koin.get<AssistantRepository>(),
            sessionRepo = koin.get<SessionRepository>(),
            messageRepo = koin.get<MessageRepository>(),
            settingsRepo = koin.get<SettingsRepository>(),
            skinSnapshots = koin.get<DisplaySkinSnapshotStore>(),
            finalMarkdown = koin.get(),
            providerRepo = lazy { koin.get<ProviderRepository>() },
            commands = koin.get(), sendCommands = koin.get(), timelineUpdates = koin.get(),
            mediaRepo = koin.get(),
            nodeFiles = koin.getOrNull(),
            attachmentRepo = koin.getOrNull(),
            slashRegistry = koin.getOrNull(),
            a2uiPreheater = com.mine.mio.feature.chat.message.parts.A2uiColdPreheater(
                koin.get<Application>(),
                koin.get(),
                koin.get(),
            ),
            scopedSessionId = sessionId,
        )
    }

    private companion object {
        const val MAX_SCOPED_HOSTS = 16
    }
}
