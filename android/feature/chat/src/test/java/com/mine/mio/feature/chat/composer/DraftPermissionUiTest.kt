package com.mine.mio.feature.chat.composer

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.domain.ChatSelection
import com.mine.mio.core.domain.repository.SelectionStore
import com.mine.mio.core.domain.repository.SessionRepository
import com.mine.mio.core.domain.session.AgentInteractions
import com.mine.mio.core.domain.session.InteractionClient
import com.mine.mio.core.domain.tool.SessionPermissions
import com.mine.mio.core.domain.tool.ToolApprovalRequest
import com.mine.mio.core.model.ChatSession
import com.mine.mio.core.model.SessionPermission
import com.mine.mio.core.model.SessionPermissionState
import com.mine.mio.core.model.StartupSnapshot
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.lang.reflect.Proxy

// 新建会话软配置权限 UI 回归（Robolectric）：未发首条消息时权限菜单可直接交互，升 FULL 须二次确认。
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class DraftPermissionUiTest {

    @get:Rule
    val compose = createComposeRule()

    private class FakeSelectionStore : SelectionStore {
        private val model = MutableStateFlow("")
        private val assistant = MutableStateFlow("")
        private val session = MutableStateFlow("")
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
        override fun startupSnapshot(): StartupSnapshot = StartupSnapshot()
        override fun syncStartupMirror(snapshot: StartupSnapshot) = Unit
    }

    private class FakeSessionRepo : SessionRepository by unusedProxy() {
        override fun observeMainSessions(): Flow<List<ChatSession>> = flowOf(emptyList())
        override suspend fun getById(id: String): ChatSession? = null
    }

    private class FakePermissions : SessionPermissions {
        override fun observe(sessionId: String): Flow<SessionPermissionState> = flowOf(SessionPermissionState())
        override suspend fun requestChange(sessionId: String, mode: SessionPermission) = Unit
        override suspend fun confirmChange(sessionId: String, challengeId: String) = Unit
        override suspend fun cancelChange(sessionId: String, challengeId: String) = Unit
        override fun attachApprovalHost(sessionId: String): AutoCloseable = AutoCloseable {}
        override fun pending(sessionId: String): Flow<List<ToolApprovalRequest>> = flowOf(emptyList())
        override fun resolve(sessionId: String, requestId: String, allow: Boolean, rememberPattern: String?) = Unit
    }

    private class FakeInteractions : AgentInteractions {
        override suspend fun attach(sessionId: String): InteractionClient? = null
    }

    @Test
    fun `新建会话未落户即可切换只读与完全访问且完全访问走二次确认`() {
        val selection = ChatSelection(
            store = FakeSelectionStore(),
            sessionRepo = FakeSessionRepo(),
        )
        val vm = ChatPermissionsViewModel(FakePermissions(), FakeInteractions(), selection)
        var captured: PermissionControls? = null

        compose.setContent {
            MioTheme {
                val controls = ChatPermissions(
                    sessionId = "",
                    workspaceId = "ws-alpha",
                    enabled = true,
                    viewModel = vm,
                )
                captured = controls
                if (controls != null) {
                    ConfigBoxPermissionRows(controls = controls, close = {})
                }
            }
        }
        compose.waitForIdle()

        assertTrue("未建会话时权限菜单必须可交互", captured?.enabled == true)
        assertEquals(SessionPermission.GUARDED, selection.draftPermission("ws-alpha"))

        // 点选「文件只读」立即写入当前工作区软配置草稿
        compose.onNodeWithText("文件只读").performClick()
        compose.waitForIdle()
        assertEquals(SessionPermission.PLAN, selection.draftPermission("ws-alpha"))
        assertEquals(SessionPermission.GUARDED, selection.draftPermission("ws-other"))

        // 点选「完全访问」必须弹二次确认框，未点确认前绝不升级
        compose.onNodeWithText("完全访问").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("要为当前会话启用完全访问吗？").assertIsDisplayed()
        assertEquals(SessionPermission.PLAN, selection.draftPermission("ws-alpha"))

        // 点确认后升为 FULL
        compose.onNodeWithText("启用完全访问").performClick()
        compose.waitForIdle()
        assertEquals(SessionPermission.FULL, selection.draftPermission("ws-alpha"))
    }
}

private inline fun <reified T : Any> unusedProxy(): T =
    Proxy.newProxyInstance(T::class.java.classLoader, arrayOf(T::class.java)) { _, method, _ ->
        throw UnsupportedOperationException("Unexpected call: ${T::class.simpleName}.${method.name}")
    } as T
