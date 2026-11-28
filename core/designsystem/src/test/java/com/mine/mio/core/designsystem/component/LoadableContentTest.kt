package com.mine.mio.core.designsystem.component

import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import com.mine.mio.core.designsystem.theme.MioTheme
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class LoadableContentTest {

    @get:Rule
    val compose = createComposeRule()

    @Test
    fun `首包未到前渲染骨架占位绝不误显暂无，首包到达后按真假空分流`() {
        var loaded by mutableStateOf(false)
        var items by mutableStateOf<List<String>>(emptyList())

        compose.setContent {
            MioTheme {
                LoadableListContent(
                    loaded = loaded,
                    isEmpty = items.isEmpty(),
                    emptyText = "暂无",
                ) {
                    Text(items.joinToString())
                }
            }
        }
        compose.waitForIdle()

        // 1. 冷加载中：必显骨架，绝不闪出「暂无」
        compose.onNodeWithTag(LOADABLE_SKELETON_TAG).assertIsDisplayed()
        assertTrue(compose.onAllNodesWithText("暂无").fetchSemanticsNodes().isEmpty())

        // 2. 数据到达：切真实内容，骨架消失
        compose.runOnIdle {
            items = listOf("OpenAI", "Claude")
            loaded = true
        }
        compose.waitForIdle()
        assertTrue(compose.onAllNodesWithTag(LOADABLE_SKELETON_TAG).fetchSemanticsNodes().isEmpty())
        compose.onNodeWithText("OpenAI, Claude").assertIsDisplayed()

        // 3. 确认真为空列表：才显示「暂无」
        compose.runOnIdle {
            items = emptyList()
        }
        compose.waitForIdle()
        compose.onNodeWithText("暂无").assertIsDisplayed()
    }

    @Test
    fun `CardGroupSkeleton 能完成布局并携带骨架定位标签`() {
        compose.setContent {
            MioTheme {
                CardGroupSkeleton(groups = 2, rowsPerGroup = 3)
            }
        }
        compose.waitForIdle()
        compose.onNodeWithTag(LOADABLE_SKELETON_TAG).assertIsDisplayed()
    }
}
