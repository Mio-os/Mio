package com.mine.mio.feature.pets

import android.graphics.Bitmap
import com.mine.mio.core.domain.repository.AssistantRepository
import com.mine.mio.core.domain.repository.PetSettingsRepository
import com.mine.mio.core.domain.repository.SessionRepository
import com.mine.mio.core.model.Assistant
import com.mine.mio.core.model.ChatSession
import com.mine.mio.core.model.PetBinding
import com.mine.mio.core.model.PetSettings
import com.mine.mio.core.model.PetSize
import com.mine.mio.core.model.SessionConfig
import com.mine.mio.core.pets.engine.PetPackSession
import com.mine.mio.feature.pets.overlay.PetOverlayController
import com.mine.mio.feature.pets.pack.PetPackStore
import java.nio.file.Files
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test

@OptIn(ExperimentalCoroutinesApi::class)
class PetConfigurationTest {

    @BeforeEach
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
    }

    @AfterEach
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private class FakePetSettingsRepo(initial: PetSettings = PetSettings()) : PetSettingsRepository {
        override val settings = MutableStateFlow(initial)
        override suspend fun bind(binding: PetBinding) { settings.value = settings.value.copy(binding = binding) }
        override suspend fun selectModel(path: String?) { settings.value = settings.value.copy(modelPath = path) }
        override suspend fun setSize(size: PetSize) { settings.value = settings.value.copy(size = size) }
        override suspend fun setAutoRoam(enabled: Boolean) { settings.value = settings.value.copy(autoRoam = enabled) }
        override suspend fun bindTts(profileId: String?) = Unit
        override suspend fun setAutoSpeak(enabled: Boolean) = Unit
        override suspend fun setShowInApp(enabled: Boolean) = Unit
        override suspend fun setShowOutsideApp(enabled: Boolean) = Unit
    }

    private class FailingAssistantRepo : AssistantRepository {
        override val assistants: Flow<List<Assistant>> = flow { throw IllegalStateException("assistants 500") }
        override fun assistantsSnapshot(): List<Assistant> = emptyList()
        override suspend fun assistantsNow(): List<Assistant> = emptyList()
        override suspend fun getById(id: String): Assistant? = null
        override suspend fun upsert(assistant: Assistant) = Unit
        override suspend fun delete(id: String) = Unit
        override suspend fun copy(id: String): Assistant? = null
    }

    private class FailingSessionRepo : SessionRepository {
        override fun observeByAssistant(assistantId: String): Flow<List<ChatSession>> = flow { emit(emptyList()) }
        override fun observeChildren(parentSessionId: String): Flow<List<ChatSession>> = flow { emit(emptyList()) }
        override fun observeMainSessions(): Flow<List<ChatSession>> = flow { throw IllegalStateException("sessions 500") }
        override suspend fun mainSessionIds(): List<String> = emptyList()
        override suspend fun sessionIdsOfAssistant(assistantId: String): List<String> = emptyList()
        override suspend fun getById(id: String): ChatSession? = null
        override fun observeById(id: String): Flow<ChatSession?> = flow { emit(null) }
        override suspend fun latestWithMessages(assistantId: String): ChatSession? = null
        override suspend fun upsert(session: ChatSession) = Unit
        override suspend fun updateConfig(sessionId: String, transform: (SessionConfig?) -> SessionConfig) = Unit
        override suspend fun delete(id: String) = Unit
        override suspend fun delete(ids: List<String>) = Unit
        override suspend fun setPinned(id: String, pinned: Boolean) = Unit
        override suspend fun setPinned(ids: List<String>, pinned: Boolean) = Unit
        override suspend fun rename(id: String, title: String) = Unit
        override suspend fun touch(id: String) = Unit
        override suspend fun sweepOrphanChildren() = Unit
        override suspend fun sweepDerivedSessions(cutoff: Long): Int = 0
        override suspend fun sweepEmptySessions(keep: Collection<String>, graceMs: Long) = Unit
    }

    @Test
    fun `上游远端助手与会话流异常不会杀死Eagerly单例且设置流持续生效`() = runBlocking {
        val tempDir = Files.createTempDirectory("pet-config-test").toFile()
        val prefs = FakePetSettingsRepo()
        val config = PetConfiguration(
            preferences = prefs,
            assistants = FailingAssistantRepo(),
            sessions = FailingSessionRepo(),
            store = PetPackStore(tempDir, openArchive = { null }),
            overlay = PetOverlayController(),
            packSession = PetPackSession<Bitmap>(Dispatchers.Main.immediate) { 0L },
        )
        try {
            val loaded = withTimeout(5_000) { config.catalog.first { it.loaded } }
            assertTrue(loaded.models.isNotEmpty(), "内置桌宠包仍应正常加载")
            assertEquals(emptyList<Assistant>(), loaded.assistants)
            assertEquals(emptyList<ChatSession>(), loaded.sessions)

            prefs.setSize(PetSize.Large)
            val updated = withTimeout(5_000) { config.catalog.first { it.settings.size == PetSize.Large } }
            assertEquals(PetSize.Large, updated.settings.size, "Eagerly 单例仍存活并持续响应上游变更")
        } finally {
            config.scope.cancel()
            tempDir.deleteRecursively()
        }
    }
}
