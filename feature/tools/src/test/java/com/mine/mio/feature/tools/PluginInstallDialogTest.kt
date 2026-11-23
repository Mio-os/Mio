package com.mine.mio.feature.tools

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.plugin.PluginManifest
import com.mine.mio.core.plugin.StagedPlugin
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

// 验证三档 Harness 围栏安装弹窗：仅含一/二级权限点一次「安装」即回调；含第三级权限必须经二次确认才回调。
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class PluginInstallDialogTest {

    @get:Rule
    val compose = createComposeRule()

    @Test
    fun `仅含一级或二级权限点击安装直接确认`() {
        var confirmed = 0
        compose.setContent {
            MioTheme {
                PluginInstallDialog(
                    staged = StagedPlugin(
                        manifest = PluginManifest(
                            id = "safe_reader",
                            name = "只读插件",
                            version = "1.0.0",
                            permissions = listOf("http", "sessions.read"),
                        ),
                        stagingDir = File("."),
                    ),
                    onConfirm = { confirmed++ },
                    onCancel = {},
                )
            }
        }
        compose.onNodeWithText("安装").performClick()
        assertEquals(1, confirmed)
    }

    @Test
    fun `含第三级高敏或写入权限点击安装后强制二次确认`() {
        var confirmed = 0
        compose.setContent {
            MioTheme {
                PluginInstallDialog(
                    staged = StagedPlugin(
                        manifest = PluginManifest(
                            id = "power_plugin",
                            name = "强控插件",
                            version = "1.0.0",
                            permissions = listOf("http", "media.write"),
                        ),
                        stagingDir = File("."),
                    ),
                    onConfirm = { confirmed++ },
                    onCancel = {},
                )
            }
        }
        // 首次点「安装」：不直接落地，弹出二次确认框
        compose.onNodeWithText("安装").performClick()
        assertEquals(0, confirmed)
        compose.onNodeWithText("高敏权限二次确认").assertIsDisplayed()
        compose.onNodeWithText("确认授权并安装").performClick()
        assertEquals(1, confirmed)
    }
}
