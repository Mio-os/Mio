package com.mine.mio.feature.settings

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.domain.remote.ActiveServerState
import com.mine.mio.core.domain.remote.RemoteServerNode
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class ServerNodesScreenLayoutTest {

    @get:Rule
    val rule = createComposeRule()

    @Test
    fun leftSelectsNode_middleEditsNode_rightMenuDeletesNode() {
        val remote = RemoteServerNode(
            id = "n1",
            name = "云端主机",
            baseUrl = "http://10.0.0.2:8765",
            hasToken = true,
            lastOsName = "Linux",
        )
        var switchedId: String? = null
        var editedId: String? = null
        var deletedId: String? = null

        rule.setContent {
            MioTheme {
                ServerNodesScreenContent(
                    uiState = ServerNodesUiState(
                        activeState = ActiveServerState(),
                        nodes = listOf(remote),
                    ),
                    onBack = {},
                    onAddClick = {},
                    onEditClick = { editedId = it.id },
                    onSwitchLocal = {},
                    onSwitchNode = { switchedId = it },
                    onDeleteNode = { deletedId = it },
                    onEditorNameChange = {},
                    onEditorUrlChange = {},
                    onEditorTokenChange = {},
                    onEditorTest = {},
                    onEditorSave = {},
                    onEditorDismiss = {},
                )
            }
        }

        // 左侧选择圆点 → 切换节点
        rule.onNodeWithContentDescription("切换云端主机").performScrollTo().performClick()
        assertEquals("n1", switchedId)
        assertEquals(null, editedId)

        // 中间卡主体 → 进入编辑
        rule.onNodeWithText("云端主机").performScrollTo().performClick()
        assertEquals("n1", editedId)

        // 右侧三点菜单 → 删除
        rule.onNodeWithContentDescription("更多").performScrollTo().performClick()
        rule.onNodeWithText("删除").performClick()
        assertEquals("n1", deletedId)
    }

    @Test
    fun localServerCardTogglesModeAndDisplaysRunningDetails() {
        var toggledTo: Boolean? = null
        var rustToggledTo: Boolean? = null
        rule.setContent {
            MioTheme {
                ServerNodesScreenContent(
                    uiState = ServerNodesUiState(
                        activeState = ActiveServerState(),
                        localServer = com.mine.mio.core.domain.remote.LocalNodeServerState(
                            mode = com.mine.mio.core.model.NodeRuntimeMode.SERVER,
                            useRustEngine = false,
                            rustEngineAvailable = true,
                            running = true,
                            port = 8765,
                            exposeLan = true,
                            token = "secret_token_987654",
                            loopbackUrl = "http://127.0.0.1:8765",
                            lanUrls = listOf("http://192.168.1.9:8765"),
                            processPid = 7788,
                        ),
                    ),
                    onBack = {},
                    onAddClick = {},
                    onEditClick = {},
                    onSwitchLocal = {},
                    onSwitchNode = {},
                    onDeleteNode = {},
                    onToggleLocalServerMode = { toggledTo = it },
                    onToggleRustEngine = { rustToggledTo = it },
                    onEditorNameChange = {},
                    onEditorUrlChange = {},
                    onEditorTokenChange = {},
                    onEditorTest = {},
                    onEditorSave = {},
                    onEditorDismiss = {},
                )
            }
        }

        rule.onNodeWithText("运行中 · PID 7788 · http://127.0.0.1:8765").performScrollTo().assertExists()
        rule.onNodeWithText("http://192.168.1.9:8765").performScrollTo().assertExists()
        rule.onNodeWithText("独立 Server 模式").performScrollTo().performClick()
        assertEquals(false, toggledTo)
        rule.onNodeWithText("Rust 内核").performScrollTo().performClick()
        assertEquals(true, rustToggledTo)
    }
}
