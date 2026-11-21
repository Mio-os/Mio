package com.mine.minechat.feature.globalconfig.component

import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.test.junit4.createComposeRule
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.model.FlowGraph
import com.mine.minechat.core.model.ModelInfo
import com.mine.minechat.core.model.SessionConfig
import com.mine.minechat.feature.globalconfig.GlobalConfigUiState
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
            MineChatTheme {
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
        val flows = CountedList(List(256) { FlowGraph("f$it", "Flow $it") })
        val models = CountedList(List(256) { ModelInfo("m$it", "wire$it", "Model $it", "p") })
        val state = GlobalConfigUiState(models = models, flows = flows)
        val setting = mutableIntStateOf(0)
        val actions = GlobalConfigActions()
        compose.setContent {
            MineChatTheme {
                GlobalBindingTab(state.copy(config = state.config.copy(compressRatio = setting.intValue)), actions)
            }
        }
        compose.waitForIdle()
        flows.reads = 0
        models.reads = 0
        repeat(32) {
            compose.runOnIdle { setting.intValue++ }
            compose.waitForIdle()
        }
        assertEquals(listOf(0, 0), listOf(flows.reads, models.reads))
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
}