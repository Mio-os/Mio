package com.mine.mio.feature.globalconfig.component

import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.model.ModelInfo
import com.mine.mio.core.model.SessionConfig
import com.mine.mio.feature.globalconfig.GlobalConfigUiState
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

// 全局配置页 Compose 布局冒烟（Robolectric / JVM）：只 setContent + waitForIdle，真测量一遍 Pager 骨架。
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class GlobalConfigContentLayoutTest {

    @get:Rule
    val compose = createComposeRule()

    private fun content(state: GlobalConfigUiState = GlobalConfigUiState()) {
        compose.setContent {
            MioTheme {
                GlobalConfigContent(
                    state = state,
                    onBack = {},
                    actions = GlobalConfigActions(),
                )
            }
        }
        compose.waitForIdle()
    }

    private class CountedList<T>(private val items: List<T>) : AbstractList<T>() {
        var reads = 0
        override val size get() = items.size
        override fun get(index: Int): T {
            reads++
            return items[index]
        }
    }

    @Test
    fun unrelatedConfigChangesReuseBindingCandidates() {
        val models = CountedList(List(256) { ModelInfo("m$it", "wire$it", "Model $it", "p") })
        val state = GlobalConfigUiState(models = models)
        val setting = mutableIntStateOf(0)
        val actions = GlobalConfigActions()
        compose.setContent {
            MioTheme {
                GlobalBindingTab(state.copy(config = state.config.copy(compressRatio = setting.intValue)), actions)
            }
        }
        compose.waitForIdle()
        models.reads = 0
        repeat(32) {
            compose.runOnIdle { setting.intValue++ }
            compose.waitForIdle()
        }
        assertEquals(0, models.reads)
    }

    // 空态：候选清单全空 ⇒ 各行全落「未选择 · 未绑定」，手动压缩分支。
    @Test
    fun `全局配置页空态能完成布局`() {
        content()
    }

    // 有值：模型胶囊带名 + 自动压缩分支（触发比例 > 0）。
    @Test
    fun `全局配置页有模型与自动压缩能完成布局`() {
        content(
            GlobalConfigUiState(
                config = SessionConfig(
                    chatModelId = "m1",
                    compressTriggerPercent = 75,
                    compressKeepPercent = 40,
                    compressRatio = 30,
                ),
                models = listOf(
                    ModelInfo(
                        id = "m1",
                        wireId = "gpt-4o",
                        name = "GPT-4o",
                        providerId = "p1",
                    ),
                ),
            ),
        )
    }

    @Test
    fun `非容器节点全局绑定页隐藏 Linux 容器绑定行`() {
        compose.setContent {
            MioTheme {
                GlobalBindingTab(
                    state = GlobalConfigUiState(showLinuxContainer = false),
                    actions = GlobalConfigActions(),
                )
            }
        }
        compose.waitForIdle()
        compose.onNodeWithText("知识库").assertIsDisplayed()
        compose.onAllNodesWithText("Linux 容器").assertCountEquals(0)
    }

    @Test
    fun `容器节点全局绑定页展示 Linux 容器绑定行`() {
        compose.setContent {
            MioTheme {
                GlobalBindingTab(
                    state = GlobalConfigUiState(showLinuxContainer = true),
                    actions = GlobalConfigActions(),
                )
            }
        }
        compose.waitForIdle()
        compose.onNodeWithText("Linux 容器").assertIsDisplayed()
    }
}