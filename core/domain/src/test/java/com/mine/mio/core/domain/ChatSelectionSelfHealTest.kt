package com.mine.mio.core.domain

import com.mine.mio.core.domain.repository.SelectionStore
import com.mine.mio.core.domain.repository.SessionRepository
import com.mine.mio.core.model.StartupSnapshot
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import java.lang.reflect.Proxy
import kotlin.test.Test
import kotlin.test.assertEquals

class ChatSelectionSelfHealTest {

    private fun storeOf(snapshot: StartupSnapshot): SelectionStore = object : SelectionStore {
        override val modelId: Flow<String> = MutableStateFlow(snapshot.modelId)
        override val assistantId: Flow<String> = MutableStateFlow(snapshot.assistantId)
        override val sessionId: Flow<String> = MutableStateFlow(snapshot.sessionId)
        override suspend fun setModelId(id: String) = Unit
        override suspend fun setAssistantId(id: String) = Unit
        override suspend fun setSessionId(id: String) = Unit
        override suspend fun setAssistantAndSession(assistantId: String, sessionId: String) = Unit
        override fun startupSnapshot(): StartupSnapshot = snapshot
        override fun syncStartupMirror(snapshot: StartupSnapshot) = Unit
    }

    private val unusedSessions: SessionRepository =
        Proxy.newProxyInstance(SessionRepository::class.java.classLoader, arrayOf(SessionRepository::class.java)) { _, _, _ -> null } as SessionRepository

    @Test
    fun `清库后悬空预填助手可撤销并允许默认助手兜底自愈`() {
        val cs = ChatSelection(
            storeOf(StartupSnapshot(assistantId = "deleted-assistant", sessionId = "deleted-session", restoreLastSession = true)),
            unusedSessions,
        )
        cs.revokePrimedAssistant()
        cs.revokePrimedSession()
        assertEquals("", cs.currentAssistantId.value)
        assertEquals(null, cs.selectedSessionId.value)
        cs.restoreAssistant("default")
        assertEquals("default", cs.currentAssistantId.value)
    }

    @Test
    fun `用户已显式切助手后撤销预填不误清当前助手`() {
        val cs = ChatSelection(storeOf(StartupSnapshot(assistantId = "deleted-assistant")), unusedSessions)
        cs.selectAssistant("picked")
        cs.revokePrimedAssistant()
        assertEquals("picked", cs.currentAssistantId.value)
    }
}
