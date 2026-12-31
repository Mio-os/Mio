package com.mine.mio.feature.chat.component

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.domain.ChatSelection
import com.mine.mio.core.domain.repository.SelectionStore
import com.mine.mio.core.domain.repository.SessionRepository
import com.mine.mio.core.domain.repository.WorkspaceRepository
import com.mine.mio.core.model.ChatSession
import com.mine.mio.core.model.SessionConfig
import com.mine.mio.core.model.StartupSnapshot
import com.mine.mio.core.model.Workspace
import com.mine.mio.core.model.WorkspaceHookRule
import com.mine.mio.core.model.WorkspaceHooksStatus
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class WorkspaceHooksGateNodeIsolationTest {

    @get:Rule
    val compose = createComposeRule()

    private class NoopSelectionStore : SelectionStore {
        override val modelId: Flow<String> = flowOf("")
        override val assistantId: Flow<String> = flowOf("")
        override val sessionId: Flow<String> = flowOf("")
        override suspend fun setModelId(id: String) = Unit
        override suspend fun setAssistantId(id: String) = Unit
        override suspend fun setSessionId(id: String) = Unit
        override suspend fun setAssistantAndSession(assistantId: String, sessionId: String) = Unit
        override fun startupSnapshot(): StartupSnapshot = StartupSnapshot()
        override fun syncStartupMirror(snapshot: StartupSnapshot) = Unit
    }

    private class NoopSessionRepo : SessionRepository {
        override fun observeByAssistant(assistantId: String): Flow<List<ChatSession>> = flowOf(emptyList())
        override fun observeChildren(parentSessionId: String): Flow<List<ChatSession>> = flowOf(emptyList())
        override fun observeMainSessions(): Flow<List<ChatSession>> = flowOf(emptyList())
        override suspend fun sessionIdsOfAssistant(assistantId: String): List<String> = emptyList()
        override suspend fun mainSessionIds(): List<String> = emptyList()
        override suspend fun getById(id: String): ChatSession? = null
        override fun observeById(id: String): Flow<ChatSession?> = flowOf(null)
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
    fun `切换节点时相同 default 工作区 ID 立即重查钩子状态且不跨节点残留未信任横幅`() {
        val selection = ChatSelection(NoopSelectionStore(), NoopSessionRepo())
        val inspectedNodes = mutableListOf<String>()
        val repo = object : WorkspaceRepository {
            override val workspaces: Flow<List<Workspace>> = flowOf(emptyList())
            override suspend fun getById(id: String): Workspace? = null
            override suspend fun create(name: String, path: String): Workspace =
                throw UnsupportedOperationException()
            override suspend fun rename(id: String, name: String) = Unit
            override suspend fun delete(id: String) = Unit
            override suspend fun inspectHooks(workspaceId: String): WorkspaceHooksStatus {
                val nodeId = selection.activeNodeId.value
                inspectedNodes += nodeId
                return if (nodeId == "local") {
                    WorkspaceHooksStatus(
                        workspaceId = workspaceId,
                        exists = true,
                        trusted = false,
                        sha256 = "sha-local",
                        hooks = listOf(WorkspaceHookRule(event = "pre_tool_use", command = "echo 1")),
                    )
                } else {
                    WorkspaceHooksStatus(
                        workspaceId = workspaceId,
                        exists = false,
                        trusted = false,
                    )
                }
            }
        }

        compose.setContent {
            MioTheme {
                WorkspaceHooksGateHost(
                    workspaceId = "default",
                    workspaceRepoOverride = repo,
                    selectionOverride = selection,
                )
            }
        }
        compose.waitForIdle()
        compose.onNodeWithText("检测到未信任的工作区钩子（1 条），默认已拦截").assertIsDisplayed()

        // 切换到远端节点 remote-b（同样处于 "default" 工作区）：必须清空本机残留横幅并重跑远端 inspectHooks
        selection.reloadFrom(StartupSnapshot(), nodeId = "remote-b")
        compose.waitForIdle()

        assertEquals(listOf("local", "remote-b"), inspectedNodes)
        compose.onNodeWithText("检测到未信任的工作区钩子（1 条），默认已拦截").assertDoesNotExist()
    }

    @Test
    fun `信任工作区钩子失败时保持审核弹窗打开并显示错误提示`() {
        val selection = ChatSelection(NoopSelectionStore(), NoopSessionRepo())
        val repo = object : WorkspaceRepository {
            override val workspaces: Flow<List<Workspace>> = flowOf(emptyList())
            override suspend fun getById(id: String): Workspace? = null
            override suspend fun create(name: String, path: String): Workspace =
                throw UnsupportedOperationException()
            override suspend fun rename(id: String, name: String) = Unit
            override suspend fun delete(id: String) = Unit
            override suspend fun inspectHooks(workspaceId: String): WorkspaceHooksStatus =
                WorkspaceHooksStatus(
                    workspaceId = workspaceId,
                    exists = true,
                    trusted = false,
                    sha256 = "sha-local",
                    hooks = listOf(WorkspaceHookRule(event = "pre_tool_use", command = "echo 1")),
                )
            override suspend fun trustHooks(workspaceId: String, sha256: String?): WorkspaceHooksStatus =
                throw IllegalStateException("远端权限不足")
        }

        compose.setContent {
            MioTheme {
                WorkspaceHooksGateHost(
                    workspaceId = "default",
                    workspaceRepoOverride = repo,
                    selectionOverride = selection,
                )
            }
        }
        compose.waitForIdle()
        compose.onNodeWithText("审核").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("信任并启用").performClick()
        compose.waitForIdle()

        compose.onNodeWithText("信任失败：远端权限不足").assertIsDisplayed()
    }
}
