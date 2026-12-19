package com.mine.mio.feature.settings

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.domain.remote.ActiveServerState
import com.mine.mio.core.domain.remote.LocalNodeServerState
import com.mine.mio.core.domain.remote.RemoteServerNode
import com.mine.mio.core.model.NodeRuntimeMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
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
    fun localSectionOrder_lanSwitchThenLocalNode_withoutLegacyJvmEngineToggle() {
        var lanToggledTo: Boolean? = null

        rule.setContent {
            MioTheme {
                ServerNodesScreenContent(
                    uiState = ServerNodesUiState(
                        activeState = ActiveServerState(),
                        localServer = LocalNodeServerState(
                            mode = NodeRuntimeMode.EMBEDDED,
                            rustEngineAvailable = true,
                            loopbackUrl = "http://127.0.0.1:8765",
                        ),
                    ),
                    onBack = {},
                    onAddClick = {},
                    onEditClick = {},
                    onSwitchLocal = {},
                    onSwitchNode = {},
                    onDeleteNode = {},
                    onToggleLocalServerExposeLan = { lanToggledTo = it },
                    onEditorNameChange = {},
                    onEditorUrlChange = {},
                    onEditorTokenChange = {},
                    onEditorTest = {},
                    onEditorSave = {},
                    onEditorDismiss = {},
                )
            }
        }

        // 纯 Rust 单核：不再展示已退役的「运行引擎」与「JVM」切换开关
        rule.onNodeWithText("本机内核").assertDoesNotExist()
        rule.onNodeWithText("运行引擎").assertDoesNotExist()
        rule.onNodeWithText("JVM").assertDoesNotExist()
        rule.onNodeWithText("独立 Server 模式").assertDoesNotExist()
        rule.onNodeWithText("远端节点").performScrollTo().assertExists()

        // 本机分区内部顺序：允许局域网连接 → 本机节点卡
        val lanModeTop = rule.onNodeWithText("允许局域网连接").getUnclippedBoundsInRoot().top
        val localCardTop = rule.onNodeWithContentDescription("切换本机").getUnclippedBoundsInRoot().top
        assertTrue("允许局域网连接应排在本机节点卡上方", lanModeTop < localCardTop)

        rule.onNodeWithText("允许局域网连接").performClick()
        assertEquals(true, lanToggledTo)
    }

    @Test
    fun localServerShowsUnavailableHintAndDisablesLanWhenRustNativeLibMissing() {
        var lanToggledTo: Boolean? = null

        rule.setContent {
            MioTheme {
                ServerNodesScreenContent(
                    uiState = ServerNodesUiState(
                        activeState = ActiveServerState(),
                        localServer = LocalNodeServerState(
                            mode = NodeRuntimeMode.EMBEDDED,
                            rustEngineAvailable = false,
                        ),
                    ),
                    onBack = {},
                    onAddClick = {},
                    onEditClick = {},
                    onSwitchLocal = {},
                    onSwitchNode = {},
                    onDeleteNode = {},
                    onToggleLocalServerExposeLan = { lanToggledTo = it },
                    onEditorNameChange = {},
                    onEditorUrlChange = {},
                    onEditorTokenChange = {},
                    onEditorTest = {},
                    onEditorSave = {},
                    onEditorDismiss = {},
                )
            }
        }

        rule.onNodeWithText("未包含 Rust 原生库").assertExists()
        rule.onNodeWithText("允许局域网连接").performClick()
        assertNull(lanToggledTo)
    }

    @Test
    fun localServerCardDisplaysEmbeddedRustLanDetailsAndCopiesAddress() {
        var copiedUrl: String? = null
        rule.setContent {
            MioTheme {
                ServerNodesScreenContent(
                    uiState = ServerNodesUiState(
                        activeState = ActiveServerState(),
                        localServer = LocalNodeServerState(
                            mode = NodeRuntimeMode.EMBEDDED,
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
                    onCopyLocalAddress = { copiedUrl = it },
                    onEditorNameChange = {},
                    onEditorUrlChange = {},
                    onEditorTokenChange = {},
                    onEditorTest = {},
                    onEditorSave = {},
                    onEditorDismiss = {},
                )
            }
        }

        rule.onNodeWithText("独立 Server 模式").assertDoesNotExist()
        rule.onNodeWithText("http://192.168.1.9:8765").performScrollTo().performClick()
        assertEquals("http://192.168.1.9:8765", copiedUrl)
        rule.onNodeWithText("8765").performScrollTo().assertExists()
        rule.onNodeWithText("••••••••987654").performScrollTo().assertExists()
    }
}
