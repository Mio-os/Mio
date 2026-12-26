package com.mine.mio.feature.chat.composer

import androidx.compose.foundation.layout.Box
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.model.SessionConfig
import com.mine.mio.core.model.ThinkingConfig
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

// 配置菜单冒烟（Robolectric / JVM）：六行齐全、不重复列出「工作区」、点「思考」弹旧版档位弹窗。
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ConfigBoxMenusLayoutTest {

    @get:Rule
    val compose = createComposeRule()

    @Test
    fun `五项主菜单齐全且绑定工作区时不重复列出工作区行`() {
        compose.setContent {
            MioTheme {
                Box(Modifier) {
                    ConfigBoxMenus(
                        open = true,
                        onDismiss = {},
                        thinking = ThinkingConfig(),
                        config = SessionConfig(workenvId = "env-1"),
                        memoryValueLabel = "默认工作区",
                        onThinkingLevelSelect = {},
                        onToolsClick = {},
                        onMemoryClick = {},
                        onBindingClick = {},
                        onCompressClick = {},
                        onCompressNow = {},
                    )
                }
            }
        }
        compose.waitForIdle()
        listOf("思考", "工具", "记忆", "绑定", "上下文压缩").forEach { title ->
            compose.onNodeWithText(title).assertExists()
        }
        compose.onNodeWithText("默认工作区").assertExists()
        compose.onNodeWithText("角色卡").assertDoesNotExist()
        compose.onNodeWithText("工作区").assertDoesNotExist()
        compose.onNodeWithText("执行模式").assertDoesNotExist()
        // 点「思考」行 → 旧版档位弹窗（标题 = 思考档位）
        compose.onNodeWithText("思考").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("思考档位").assertExists()
    }

    @Test
    fun `ConfigBoxMenuController openPermission 可直接打开右上角权限三选一页`() {
        lateinit var controller: ConfigBoxMenuController
        compose.setContent {
            MioTheme {
                controller = rememberConfigBoxMenuController()
                Box(Modifier) {
                    ConfigBoxMenus(
                        open = controller.popover.expanded,
                        onDismiss = controller::dismiss,
                        thinking = ThinkingConfig(),
                        config = SessionConfig(),
                        onThinkingLevelSelect = {},
                        permissions = PermissionControls(
                            state = com.mine.mio.core.model.SessionPermissionState(),
                            enabled = true,
                            select = {},
                        ),
                        onToolsClick = {},
                        onMemoryClick = {},
                        onBindingClick = {},
                        onCompressClick = {},
                        onCompressNow = {},
                        controlledPage = controller.page,
                        onControlledPageChange = { controller.page = it },
                    )
                }
            }
        }
        compose.runOnIdle { controller.openPermission() }
        compose.waitForIdle()
        compose.onNodeWithText("文件只读").assertExists()
        compose.onNodeWithText("自主模式").assertExists()
        compose.onNodeWithText("完全访问").assertExists()
    }

    @Test
    fun `未绑定任何预设或助手时绑定行显示未绑定且不伪造默认预设`() {
        compose.setContent {
            MioTheme {
                Box(Modifier) {
                    ConfigBoxMenus(
                        open = true,
                        onDismiss = {},
                        thinking = ThinkingConfig(),
                        config = SessionConfig(),
                        onThinkingLevelSelect = {},
                        onToolsClick = {},
                        onMemoryClick = {},
                        onBindingClick = {},
                        onCompressClick = {},
                        onCompressNow = {},
                    )
                }
            }
        }
        compose.waitForIdle()
        compose.onNodeWithText("未绑定").assertExists()
        compose.onNodeWithText("默认预设").assertDoesNotExist()
        compose.onNodeWithText("预设 · 默认预设").assertDoesNotExist()
    }
}
