package com.mine.mio.feature.chat

import com.mine.mio.core.domain.ChatSelection
import com.mine.mio.core.domain.repository.AssistantRepository
import com.mine.mio.core.domain.repository.ConfigRepository
import com.mine.mio.core.domain.repository.ContainerRepository
import com.mine.mio.core.domain.repository.DaylightRepository
import com.mine.mio.core.domain.repository.HostFsRepository
import com.mine.mio.core.domain.repository.MemoryRepository
import com.mine.mio.core.domain.repository.SelectionStore
import com.mine.mio.core.domain.repository.SessionRepository
import com.mine.mio.core.domain.repository.WorkspaceRepository
import com.mine.mio.core.model.ChatSession
import com.mine.mio.core.model.DaylightSchedule
import com.mine.mio.core.model.HostDirectoryListing
import com.mine.mio.core.model.HostDirectoryRoots
import com.mine.mio.core.model.MemoryScope
import com.mine.mio.core.model.SessionConfig
import com.mine.mio.core.model.StartupSnapshot
import com.mine.mio.core.model.Workspace
import com.mine.mio.feature.chat.viewstate.ChatViewStateStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File
import java.lang.reflect.Proxy

/**
 * 端侧工作区–会话强绑定与顶栏平坦化回归单测：
 * 1. 创建新工作区原子清空旧工作区选中会话与助手，不发生左右脑分裂；
 * 2. 切回已有会话的工作区自动落位该工作区最新会话，切去空工作区进入空白新会话态；
 * 3. 删除工作区级联清理工作区默认配置与草稿，并持久化最后选中工作区；
 * 4. 负例守门：ChatTopBar / ChatScaffoldContent 不得回流 ChatTopBarScrim 渐隐遮罩。
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ChatDrawerWorkspaceIsolationTest {

    private val testDispatcher = StandardTestDispatcher()

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private class FakeSelectionStore(initial: StartupSnapshot) : SelectionStore {
        private val model = MutableStateFlow(initial.modelId)
        private val assistant = MutableStateFlow(initial.assistantId)
        private val session = MutableStateFlow(initial.sessionId)
        override val modelId: Flow<String> = model
        override val assistantId: Flow<String> = assistant
        override val sessionId: Flow<String> = session
        override suspend fun setModelId(id: String) { model.value = id }
        override suspend fun setAssistantId(id: String) { assistant.value = id }
        override suspend fun setSessionId(id: String) { session.value = id }
        override suspend fun setAssistantAndSession(assistantId: String, sessionId: String) {
            assistant.value = assistantId
            session.value = sessionId
        }
        override fun startupSnapshot(): StartupSnapshot = StartupSnapshot(
            modelId = model.value,
            assistantId = assistant.value,
            sessionId = session.value,
            restoreLastSession = true,
        )
        override fun syncStartupMirror(snapshot: StartupSnapshot) = Unit
    }

    private class FakeSessionRepo(initial: List<ChatSession>) : SessionRepository by unused() {
        val rows = MutableStateFlow(initial)
        override fun observeMainSessions(): Flow<List<ChatSession>> = rows
        override suspend fun getById(id: String): ChatSession? = rows.value.firstOrNull { it.id == id }
    }

    private class FakeWorkspaceRepo(initial: List<Workspace>) : WorkspaceRepository by unused() {
        val list = MutableStateFlow(initial)
        override val workspaces: Flow<List<Workspace>> = list
        override suspend fun create(name: String, path: String): Workspace {
            val created = Workspace(id = "ws-created-${list.value.size + 1}", name = name, path = path, createdAt = 100L)
            list.value = list.value + created
            return created
        }
        override suspend fun delete(id: String) {
            list.value = list.value.filterNot { it.id == id }
        }
    }

    private class FakeConfigRepo : ConfigRepository {
        val deletedWorkspaceConfigs = mutableListOf<String>()
        private val global = MutableStateFlow(SessionConfig())
        override fun observeGlobal(): Flow<SessionConfig> = global
        override suspend fun global(): SessionConfig = global.value
        override suspend fun updateGlobal(transform: (SessionConfig) -> SessionConfig) {
            global.value = transform(global.value)
        }
        override suspend fun deleteWorkspaceConfig(workspaceId: String) {
            deletedWorkspaceConfigs += workspaceId
        }
    }

    private class FakeHostFsRepo : HostFsRepository by unused() {
        override suspend fun browseRoots(workspaceId: String) = HostDirectoryRoots(defaultPath = "/work/root")
        override suspend fun listDirectories(workspaceId: String, path: String, includeFiles: Boolean) =
            HostDirectoryListing(currentPath = path.ifBlank { "/work/root" })
    }

    private class FakeMemoryRepo : MemoryRepository by unused() {
        val deletedScopes = mutableListOf<MemoryScope>()
        override suspend fun deleteScopeFiles(scope: MemoryScope) {
            deletedScopes += scope
        }
    }

    @Test
    fun `创建与切换与删除工作区均原子隔离会话并级联清理工作区配置`() = runTest(testDispatcher) {
        val ws1 = Workspace(id = "default", name = "默认工作区", path = "/ws/default", createdAt = 1L)
        val wsEmpty = Workspace(id = "ws-empty", name = "空工作区", path = "/ws/empty", createdAt = 2L)
        val s3 = ChatSession(
            id = "s3",
            title = "4工具会话",
            assistantId = "a1",
            updatedAt = 300L,
            config = SessionConfig(workspaceId = "default", localTools = listOf("a", "b", "c", "d")),
        )
        val sessionRepo = FakeSessionRepo(listOf(s3))
        val wsRepo = FakeWorkspaceRepo(listOf(ws1, wsEmpty))
        val configRepo = FakeConfigRepo()
        val memoryRepo = FakeMemoryRepo()
        val selection = ChatSelection(
            FakeSelectionStore(StartupSnapshot(modelId = "m-keep", assistantId = "a1", sessionId = "s3")),
            sessionRepo,
        )
        val viewState = ChatViewStateStore(RuntimeEnvironment.getApplication())
        val assistantRepo = object : AssistantRepository by unused<AssistantRepository>() {
            override val assistants: Flow<List<com.mine.mio.core.model.Assistant>> = MutableStateFlow(emptyList())
        }
        val daylightRepo = object : DaylightRepository by unused<DaylightRepository>() {
            override val schedule: StateFlow<DaylightSchedule> = MutableStateFlow(DaylightSchedule())
        }
        val deletion = SessionDeletionPort { _ -> }
        val ctorParamTypes = ChatDrawerViewModel::class.java.declaredConstructors
            .filterNot { it.isSynthetic }
            .single()
            .parameterTypes
            .toList()
        assertTrue(HostFsRepository::class.java in ctorParamTypes)
        assertFalse(ContainerRepository::class.java in ctorParamTypes)

        val vm = ChatDrawerViewModel(
            selection = selection,
            sessionRepo = sessionRepo,
            workspaceRepo = wsRepo,
            hostFsRepo = FakeHostFsRepo(),
            assistantRepo = assistantRepo,
            memoryRepo = memoryRepo,
            viewState = viewState,
            sessionDeletion = deletion,
            daylightRepo = daylightRepo,
            configRepo = configRepo,
        )
        advanceUntilIdle()
        assertEquals("default", selection.currentWorkspaceId.value)
        assertEquals("s3", selection.selectedSessionId.value)

        // 1. 切到空工作区 → 绝不继续挂着默认工作区的 s3 / a1，同时保留当前模型 m-keep
        vm.selectWorkspace("ws-empty")
        advanceUntilIdle()
        assertEquals("ws-empty", selection.currentWorkspaceId.value)
        assertNull(selection.selectedSessionId.value)
        assertEquals("", selection.currentAssistantId.value)
        assertEquals("m-keep", selection.currentModelId.value)
        assertEquals("ws-empty", viewState.readLastWorkspaceId(selection.activeNodeId.value))

        // 2. 切回默认工作区 → 自动落回该工作区最新会话 s3
        vm.selectWorkspace("default")
        advanceUntilIdle()
        assertEquals("default", selection.currentWorkspaceId.value)
        assertEquals("s3", selection.selectedSessionId.value)
        assertEquals("a1", selection.currentAssistantId.value)

        // 3. 新建工作区 → 立即切入新工作区且会话清零，绝不沿用 s3
        vm.openCreateWorkspace()
        advanceUntilIdle()
        vm.onCreateWorkspaceNameChange("新项目")
        vm.confirmCreateWorkspace()
        advanceUntilIdle()
        val createdWsId = selection.currentWorkspaceId.value
        assertTrue(createdWsId.startsWith("ws-created-"))
        assertNull(selection.selectedSessionId.value)
        assertEquals("", selection.currentAssistantId.value)
        assertEquals("m-keep", selection.currentModelId.value)

        // 4. 删除新工作区 → 级联清 workspace config & 回落默认工作区及其最新会话 s3
        vm.deleteWorkspace(createdWsId)
        advanceUntilIdle()
        assertTrue(createdWsId in configRepo.deletedWorkspaceConfigs)
        assertEquals("default", selection.currentWorkspaceId.value)
        assertEquals("s3", selection.selectedSessionId.value)
    }

    @Test
    fun `聊天顶栏保持平坦透明且不再存在渐隐遮罩回流`() {
        val topBarFile = File("src/main/java/com/mine/mio/feature/chat/component/ChatTopBar.kt")
        val scaffoldFile = File("src/main/java/com/mine/mio/feature/chat/component/ChatScaffoldContent.kt")
        assertTrue(topBarFile.exists())
        assertTrue(scaffoldFile.exists())
        val topBarSource = topBarFile.readText()
        val scaffoldSource = scaffoldFile.readText()
        assertFalse("ChatTopBar 不得重新引入 ChatTopBarScrim 渐隐层", topBarSource.contains("ChatTopBarScrim"))
        assertFalse("ChatTopBar 不得重新引入 computeChatTopScrimStops", topBarSource.contains("computeChatTopScrimStops"))
        assertFalse("ChatScaffoldContent 不得叠加 ChatTopBarScrim 遮罩", scaffoldSource.contains("ChatTopBarScrim"))
    }

    private companion object {
        inline fun <reified T> unused(): T =
            Proxy.newProxyInstance(T::class.java.classLoader, arrayOf(T::class.java)) { _, method, _ ->
                error("Unexpected " + T::class.simpleName + "." + method.name)
            } as T
    }
}
