package com.mine.mio.feature.settings

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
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
    fun localEngineCardAppearsAboveLocalSectionAndSwitchesJvmAndRust() {
        var useRust by mutableStateOf(false)
        val callbacks = mutableListOf<Boolean>()

        rule.setContent {
            MioTheme {
                ServerNodesScreenContent(
                    uiState = ServerNodesUiState(
                        activeState = ActiveServerState(),
                        localServer = LocalNodeServerState(
                            mode = NodeRuntimeMode.EMBEDDED,
                            useRustEngine = useRust,
                            rustEngineAvailable = true,
                        ),
                    ),
                    onBack = {},
                    onAddClick = {},
                    onEditClick = {},
                    onSwitchLocal = {},
                    onSwitchNode = {},
                    onDeleteNode = {},
                    onToggleRustEngine = { target ->
                        callbacks.add(target)
                        useRust = target
                    },
                    onEditorNameChange = {},
                    onEditorUrlChange = {},
                    onEditorTokenChange = {},
                    onEditorTest = {},
                    onEditorSave = {},
                    onEditorDismiss = {},
                )
            }
        }

        val engineTop = rule.onNodeWithText("本机内核").getUnclippedBoundsInRoot().top
        val localTop = rule.onAllNodesWithText("本机").onFirst().getUnclippedBoundsInRoot().top
        assertTrue("本机内核区块应排在本机区块上方", engineTop < localTop)

        rule.onNodeWithText("JVM").assertIsSelected()
        rule.onNodeWithText("Rust").assertIsNotSelected()

        // 点击已选中项不重复触发切换
        rule.onNodeWithText("JVM").performClick()
        assertTrue(callbacks.isEmpty())

        // 点击 Rust 切到 Rust，再点 JVM 切回 JVM
        rule.onNodeWithText("Rust").performClick()
        assertEquals(listOf(true), callbacks)
        rule.onNodeWithText("Rust").assertIsSelected()
        rule.onNodeWithText("JVM").assertIsNotSelected()

        rule.onNodeWithText("JVM").performClick()
        assertEquals(listOf(true, false), callbacks)
        rule.onNodeWithText("JVM").assertIsSelected()
    }

    @Test
    fun localEngineCardDisablesRustWhenNativeLibUnavailable() {
        var rustToggledTo: Boolean? = null

        rule.setContent {
            MioTheme {
                ServerNodesScreenContent(
                    uiState = ServerNodesUiState(
                        activeState = ActiveServerState(),
                        localServer = LocalNodeServerState(
                            mode = NodeRuntimeMode.EMBEDDED,
                            useRustEngine = false,
                            rustEngineAvailable = false,
                        ),
                    ),
                    onBack = {},
                    onAddClick = {},
                    onEditClick = {},
                    onSwitchLocal = {},
                    onSwitchNode = {},
                    onDeleteNode = {},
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

        rule.onNodeWithText("未包含 Rust 原生库").assertExists()
        rule.onNodeWithText("Rust").assertIsNotEnabled()
        rule.onNodeWithText("Rust").performClick()
        assertNull(rustToggledTo)
    }

    @Test
    fun localServerCardTogglesModeAndDisplaysRunningDetails() {
        var toggledTo: Boolean? = null
        rule.setContent {
            MioTheme {
                ServerNodesScreenContent(
                    uiState = ServerNodesUiState(
                        activeState = ActiveServerState(),
                        localServer = LocalNodeServerState(
                            mode = NodeRuntimeMode.SERVER,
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
        rule.onNodeWithText("Rust 内核").assertDoesNotExist()
    }
}
