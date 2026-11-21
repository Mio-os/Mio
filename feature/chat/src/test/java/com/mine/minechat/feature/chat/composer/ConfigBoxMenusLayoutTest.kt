package com.mine.minechat.feature.chat.composer

import androidx.compose.foundation.layout.Box
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.model.ThinkingConfig
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

// 配置菜单冒烟（Robolectric / JVM）：六行齐全 + 点「思考」弹旧版档位弹窗。
// 钉的回归点：① 六行标题/值摘要别掉行；② 思考档位必须是 AlertDialog 旧样式（不是窄下拉盒）。
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ConfigBoxMenusLayoutTest {

    @get:Rule
    val compose = createComposeRule()

    @Test
    fun `六行菜单齐全且点思考弹出档位弹窗`() {
        compose.setContent {
            MineChatTheme {
                Box(Modifier) {
                    ConfigBoxMenus(
                        open = true,
                        onDismiss = {},
                        thinking = ThinkingConfig(),
                        config = null,
                        sessionId = "session",
                        onThinkingLevelSelect = {},
                        onRunModeSelect = {},
                        onToolsClick = {},
                        onMemoryClick = {},
                        onBindingClick = {},
                        onRunModeDetailClick = {},
                        onCompressClick = {},
                        onCompressNow = {},
                    )
                }
            }
        }
        compose.waitForIdle()
        listOf("思考", "工具", "记忆", "绑定", "执行模式", "上下文压缩").forEach { title ->
            compose.onNodeWithText(title).assertExists()
        }
        // 点「思考」行 → 旧版档位弹窗（标题 = 思考档位）
        compose.onNodeWithText("思考").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("思考档位").assertExists()
    }
}
