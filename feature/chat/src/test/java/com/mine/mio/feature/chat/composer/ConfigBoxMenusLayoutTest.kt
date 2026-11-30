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
    fun `六行菜单齐全且绑定工作区时不重复列出工作区行`() {
        compose.setContent {
            MioTheme {
                Box(Modifier) {
                    ConfigBoxMenus(
                        open = true,
                        onDismiss = {},
                        thinking = ThinkingConfig(),
                        config = SessionConfig(workenvId = "env-1"),
                        onThinkingLevelSelect = {},
                        onRunModeSelect = {},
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
        listOf("思考", "工具", "记忆", "绑定", "执行模式", "上下文压缩").forEach { title ->
            compose.onNodeWithText(title).assertExists()
        }
        compose.onNodeWithText("工作区").assertDoesNotExist()
        // 点「思考」行 → 旧版档位弹窗（标题 = 思考档位）
        compose.onNodeWithText("思考").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("思考档位").assertExists()
    }

    @Test
    fun `执行模式二级菜单仅保留自由模式与流程模式不重复列出流程图`() {
        compose.setContent {
            MioTheme {
                Box(Modifier) {
                    ConfigBoxMenus(
                        open = true,
                        onDismiss = {},
                        thinking = ThinkingConfig(),
                        config = SessionConfig(),
                        onThinkingLevelSelect = {},
                        onRunModeSelect = {},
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
        compose.onNodeWithText("执行模式").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("自由模式").assertExists()
        compose.onNodeWithText("流程模式").assertExists()
        compose.onNodeWithText("流程图").assertDoesNotExist()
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
                        onRunModeSelect = {},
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
}
