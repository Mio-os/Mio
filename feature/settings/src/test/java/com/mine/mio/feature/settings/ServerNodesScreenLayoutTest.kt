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
    fun localSectionOrder_engineThenServerModeThenLocalNode_andSwitchesJvmAndRust() {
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

        // 只有「本机」与「远端节点」两分区，不额外拆出「本机内核」分区
        rule.onNodeWithText("本机内核").assertDoesNotExist()
        rule.onNodeWithText("远端节点").performScrollTo().assertExists()

        // 本机分区内部顺序：1. 运行引擎 → 2. 允许局域网连接 → 3. 选用本机
        val engineTop = rule.onNodeWithText("运行引擎").getUnclippedBoundsInRoot().top
        val lanModeTop = rule.onNodeWithText("允许局域网连接").getUnclippedBoundsInRoot().top
        val localCardTop = rule.onNodeWithContentDescription("切换本机").getUnclippedBoundsInRoot().top
        assertTrue("运行引擎应排在允许局域网连接上方", engineTop < lanModeTop)
        assertTrue("允许局域网连接应排在本机节点卡上方", lanModeTop < localCardTop)
        rule.onNodeWithText("独立 Server 模式").assertDoesNotExist()

        // 运行引擎副标题始终只显示「数据相互共用」
        rule.onNodeWithText("数据相互共用").assertExists()
        rule.onNodeWithText("JVM").assertIsSelected()
        rule.onNodeWithText("Rust").assertIsNotSelected()

        // 点击已选中项不重复触发切换
        rule.onNodeWithText("JVM").performClick()
        assertTrue(callbacks.isEmpty())

        // 点击 Rust 切到 Rust，再点 JVM 切回 JVM，副标题保持「数据相互共用」
        rule.onNodeWithText("Rust").performClick()
        assertEquals(listOf(true), callbacks)
        rule.onNodeWithText("Rust").assertIsSelected()
        rule.onNodeWithText("JVM").assertIsNotSelected()
        rule.onNodeWithText("数据相互共用").assertExists()

        rule.onNodeWithText("JVM").performClick()
        assertEquals(listOf(true, false), callbacks)
        rule.onNodeWithText("JVM").assertIsSelected()
    }

    @Test
    fun localEngineDisablesRustWhenNativeLibUnavailable() {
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
    fun localServerCardDisplaysEmbeddedRustLanDetailsAndCopiesAddress() {
        var copiedUrl: String? = null
        rule.setContent {
            MioTheme {
                ServerNodesScreenContent(
                    uiState = ServerNodesUiState(
                        activeState = ActiveServerState(),
                        localServer = LocalNodeServerState(
                            mode = NodeRuntimeMode.EMBEDDED,
                            useRustEngine = true,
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
