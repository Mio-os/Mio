package com.mine.mio.feature.container

import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.domain.remote.ActiveServerState
import com.mine.mio.core.domain.remote.ActiveServerStatus
import com.mine.mio.core.domain.remote.RemoteProbeSummary
import com.mine.mio.core.domain.remote.RemoteServerNode
import com.mine.mio.core.domain.remote.RemoteServerNodeDraft
import com.mine.mio.core.domain.remote.ServerNodesController
import com.mine.mio.core.model.Container
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

// Linux 容器列表页 Compose 布局与能力门控回归（Robolectric / JVM）。
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ContainerScreenLayoutTest {

    @get:Rule
    val compose = createComposeRule()

    @Before
    fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @After
    fun tearDown() = Dispatchers.resetMain()

    private fun content(viewModel: ContainerViewModel) {
        // VM 必须在 setContent 之前建好，否则随重组重建
        compose.setContent {
            MioTheme {
                ContainerScreen(
                    viewModel = viewModel,
                    onBack = {},
                    onContainerClick = {},
                )
            }
        }
        compose.waitForIdle()
    }

    private fun nodesWith(capabilities: Set<String>): ServerNodesController {
        val state = MutableStateFlow(
            ActiveServerState(
                activeNodeId = "node-1",
                status = ActiveServerStatus.CONNECTED,
                capabilities = capabilities,
            ),
        )
        return object : ServerNodesController {
            override val nodes = MutableStateFlow<List<RemoteServerNode>>(emptyList())
            override val activeState = state
            override suspend fun probe(draft: RemoteServerNodeDraft): Result<RemoteProbeSummary> = Result.failure(UnsupportedOperationException())
            override suspend fun saveNode(draft: RemoteServerNodeDraft): Result<RemoteServerNode> = Result.failure(UnsupportedOperationException())
            override suspend fun deleteNode(id: String): Result<Unit> = Result.success(Unit)
            override suspend fun switchToLocal(): Result<ActiveServerState> = Result.success(state.value)
            override suspend fun switchToNode(id: String): Result<ActiveServerState> = Result.success(state.value)
        }
    }

    private fun layoutViewModel(
        envs: List<Container> = emptyList(),
        serverNodes: ServerNodesController? = null,
    ): ContainerViewModel =
        ContainerViewModel(
            FakeContainerRepository().apply { containers.value = envs },
            FakeContainerFileRepository(),
            serverNodes = serverNodes,
        )

    // 空态：无骨架滚动 + 提示撑满。
    @Test
    fun `工作环境列表页空态能完成布局`() {
        content(layoutViewModel())
        compose.onAllNodesWithText("Linux 容器").onFirst().assertIsDisplayed()
        compose.onNodeWithContentDescription("创建容器").assertIsDisplayed()
    }

    // 有数据：EntityCard 卡片列。
    @Test
    fun `工作环境列表页有数据能完成布局`() {
        content(layoutViewModel(listOf(Container(id = "env1", name = "Python 容器"))))
        compose.onNodeWithText("Python 容器").assertIsDisplayed()
    }

    @Test
    fun `非容器节点隐藏创建按钮并展示不支持容器提示`() {
        content(layoutViewModel(serverNodes = nodesWith(setOf("core.chat", "workspace"))))
        compose.onAllNodesWithText("Linux 容器").onFirst().assertIsDisplayed()
        compose.onNodeWithText("当前节点不支持独立 Linux 容器").assertIsDisplayed()
        compose.onAllNodesWithContentDescription("创建容器").assertCountEquals(0)
    }

    @Test
    fun `容器节点展示标题与创建容器按钮`() {
        content(layoutViewModel(serverNodes = nodesWith(setOf("core.chat", "workspace", "linux_container"))))
        compose.onAllNodesWithText("Linux 容器").onFirst().assertIsDisplayed()
        compose.onNodeWithContentDescription("创建容器").assertIsDisplayed()
    }
}