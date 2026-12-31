package com.mine.mio.feature.chat

import com.mine.mio.core.domain.ChatSelection
import com.mine.mio.core.domain.api.MioAgentPorts
import com.mine.mio.core.domain.api.MioApi
import com.mine.mio.core.domain.api.MioAssetPorts
import com.mine.mio.core.domain.api.MioAutomationPorts
import com.mine.mio.core.domain.api.MioChatPorts
import com.mine.mio.core.domain.api.MioDomainToolPorts
import com.mine.mio.core.domain.api.MioMediaPorts
import com.mine.mio.core.domain.api.MioSystemPorts
import com.mine.mio.core.domain.repository.AssistantRepository
import com.mine.mio.core.domain.repository.AttachmentRepository
import com.mine.mio.core.domain.repository.ConfigRepository
import com.mine.mio.core.domain.repository.DaylightRepository
import com.mine.mio.core.domain.repository.MediaRepository
import com.mine.mio.core.domain.repository.MemoryRepository
import com.mine.mio.core.domain.repository.PresetRepository
import com.mine.mio.core.domain.repository.SelectionStore
import com.mine.mio.core.domain.repository.SessionRepository
import com.mine.mio.core.domain.repository.HostFsRepository
import com.mine.mio.core.domain.repository.WorkspaceRepository
import com.mine.mio.core.domain.session.AgentPresentation
import com.mine.mio.core.domain.tool.BackgroundJobCenter
import com.mine.mio.core.domain.tool.BackgroundJobSnapshot
import com.mine.mio.core.model.Assistant
import com.mine.mio.core.model.ChatSession
import com.mine.mio.core.model.DaylightSchedule
import com.mine.mio.core.model.StartupSnapshot
import com.mine.mio.core.model.TavernPreset
import com.mine.mio.core.model.Workspace
import com.mine.mio.feature.chat.background.BackgroundCenterViewModel
import com.mine.mio.feature.chat.viewstate.ChatViewStateStore
import com.mine.mio.feature.chat.viewstate.SavedScroll
import com.mine.mio.feature.chat.viewstate.SavedScrollStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flowOf
import org.koin.android.ext.koin.androidContext
import org.koin.core.context.startKoin
import org.koin.core.context.stopKoin
import org.koin.core.module.dsl.viewModel
import org.koin.dsl.module
import org.robolectric.RuntimeEnvironment
import java.lang.reflect.Proxy

internal object ChatStageTestHarness {
    fun start() {
        stopKoin()
        val app = RuntimeEnvironment.getApplication()
        val sessionRepo = FakeSessionRepo()
        val workspaceRepo = FakeWorkspaceRepo()
        val presetRepo = FakePresetRepo()
        val assistantRepo = FakeAssistantRepo()
        val daylightRepo = FakeDaylightRepo()
        val jobCenter = FakeJobCenter()
        val presentation = FakePresentation()
        val selection = ChatSelection(FakeSelectionStore(), sessionRepo)
        val viewState = ChatViewStateStore(app)
        val deletion = SessionDeletionPort { _ -> }
        val api = buildFakeApi(sessionRepo, workspaceRepo, presetRepo, assistantRepo, jobCenter, presentation)
        startKoin {
            androidContext(app)
            modules(
                module {
                    single<ChatSelection> { selection }
                    single<MioApi> { api }
                    viewModel { BackgroundCenterViewModel(selection, sessionRepo, jobCenter, presentation, deletion) }
                    viewModel {
                        ChatDrawerViewModel(
                            selection = selection, sessionRepo = sessionRepo, workspaceRepo = workspaceRepo,
                            hostFsRepo = unused<HostFsRepository>(), assistantRepo = assistantRepo,
                            memoryRepo = unused<MemoryRepository>(), viewState = viewState,
                            sessionDeletion = deletion, daylightRepo = daylightRepo, configRepo = unused<ConfigRepository>(),
                        )
                    }
                },
            )
        }
    }

    fun stop() {
        stopKoin()
    }

    fun singleAnchorStore(sessionId: String, anchorId: String): SavedScrollStore = object : SavedScrollStore {
        private val data = mutableMapOf(sessionId to SavedScroll(anchorId, 0))
        override fun get(sessionId: String): SavedScroll? = data[sessionId]
        override fun set(sessionId: String, value: SavedScroll) { data[sessionId] = value }
        override fun remove(sessionId: String) { data.remove(sessionId) }
    }

    private class FakeSelectionStore : SelectionStore {
        private val model = MutableStateFlow("m1")
        private val assistant = MutableStateFlow("asst-1")
        private val session = MutableStateFlow("s-stage")
        override val modelId: Flow<String> = model
        override val assistantId: Flow<String> = assistant
        override val sessionId: Flow<String> = session
        override suspend fun setModelId(id: String) { model.value = id }
        override suspend fun setAssistantId(id: String) { assistant.value = id }
        override suspend fun setSessionId(id: String) { session.value = id }
        override suspend fun setAssistantAndSession(assistantId: String, sessionId: String) {
            assistant.value = assistantId; session.value = sessionId
        }
        override fun startupSnapshot(): StartupSnapshot =
            StartupSnapshot(model.value, assistant.value, session.value, restoreLastSession = true)
        override fun syncStartupMirror(snapshot: StartupSnapshot) = Unit
    }

    private class FakeSessionRepo : SessionRepository by unused() {
        private val sessions = MutableStateFlow<List<ChatSession>>(emptyList())
        override fun observeMainSessions(): Flow<List<ChatSession>> = sessions
        override fun observeChildren(parentSessionId: String): Flow<List<ChatSession>> = flowOf(emptyList())
        override suspend fun getById(id: String): ChatSession? = null
    }

    private class FakeWorkspaceRepo : WorkspaceRepository by unused() {
        override val workspaces: Flow<List<Workspace>> = MutableStateFlow(emptyList())
    }

    private class FakePresetRepo : PresetRepository by unused() {
        override val presets: Flow<List<TavernPreset>> = MutableStateFlow(emptyList())
    }

    private class FakeAssistantRepo : AssistantRepository by unused() {
        override val assistants: Flow<List<Assistant>> = MutableStateFlow(emptyList())
    }

    private class FakeDaylightRepo : DaylightRepository by unused() {
        override val schedule: StateFlow<DaylightSchedule> = MutableStateFlow(DaylightSchedule())
    }

    private class FakeJobCenter : BackgroundJobCenter by unused() {
        override val jobs: StateFlow<List<BackgroundJobSnapshot>> = MutableStateFlow(emptyList())
    }

    private class FakePresentation : AgentPresentation by unused() {
        override fun running(sessionId: String): StateFlow<Boolean> = MutableStateFlow(false)
    }

    private fun buildFakeApi(
        sessionRepo: SessionRepository,
        workspaceRepo: WorkspaceRepository,
        presetRepo: PresetRepository,
        assistantRepo: AssistantRepository,
        jobCenter: BackgroundJobCenter,
        presentation: AgentPresentation,
    ): MioApi = object : MioApi {
        override val nodeId: String = "local"
        override val isRemote: Boolean = false
        override val chat = MioChatPorts(
            unused(), unused(), assistantRepo, sessionRepo, unused(),
            unused(), unused(), unused(), unused(), unused(),
        )
        override val agent = MioAgentPorts(
            unused(), unused(), unused(), presentation, unused(),
            unused(), unused(), unused(), jobCenter,
        )
        override val assets = MioAssetPorts(
            containers = unused(),
            workspaces = workspaceRepo,
            containerFiles = unused(),
            hostFs = unused(),
            containerRuntime = unused(),
            knowledgeBases = unused(),
            knowledgeIndex = unused(),
            memory = unused(),
            presets = presetRepo,
            regexes = unused(),
            regexGroups = unused(),
            skills = unused(),
            attachments = unused<AttachmentRepository>(),
            nodeFiles = unused(),
        )
        override val automation: MioAutomationPorts get() = error("unused")
        override val tools: MioDomainToolPorts get() = error("unused")
        override val media = MioMediaPorts(
            unused<MediaRepository>(), unused(), unused(), unused(), unused(), unused(),
            unused(), unused(), unused(), unused(), unused(), unused(), unused(),
        )
        override val system: MioSystemPorts get() = error("unused")
    }

    private inline fun <reified T> unused(): T =
        Proxy.newProxyInstance(T::class.java.classLoader, arrayOf(T::class.java)) { _, method, _ ->
            error("Unexpected " + T::class.simpleName + "." + method.name)
        } as T
}
