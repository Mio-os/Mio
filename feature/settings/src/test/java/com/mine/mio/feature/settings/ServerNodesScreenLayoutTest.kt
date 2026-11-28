package com.mine.mio.feature.settings

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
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
        rule.onNodeWithContentDescription("切换云端主机").performClick()
        assertEquals("n1", switchedId)
        assertEquals(null, editedId)

        // 中间卡主体 → 进入编辑
        rule.onNodeWithText("云端主机").performClick()
        assertEquals("n1", editedId)

        // 右侧三点菜单 → 删除
        rule.onNodeWithContentDescription("更多").performClick()
        rule.onNodeWithText("删除").performClick()
        assertEquals("n1", deletedId)
    }
}
