package com.mine.minechat.feature.tools

import androidx.compose.ui.test.junit4.createComposeRule
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Hanime1 工具设置页 **Compose 布局冒烟**（Robolectric / JVM）。
 *
 * 骨架归属：[HanimeSettingsScreen] → `HanimeSettingsContent` → `SettingsPage`（骨架自滚）。
 * 正文是「说明文字 + Cookie 多行可编辑卡」，Cookie 由 VM 的 `hanimeCookie.first()` 回填。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class HanimeSettingsScreenLayoutTest {

    @get:Rule
    val compose = createComposeRule()

    @get:Rule
    val mainDispatcher = MainDispatcherRule()

    private fun screen(cookie: String) {
        val repo = FakeToolSettingsRepository().apply { hanimeCookie.value = cookie }
        val viewModel = HanimeSettingsViewModel(repo)
        compose.setContent {
            MineChatTheme {
                HanimeSettingsScreen(
                    viewModel = viewModel,
                    onBack = {},
                )
            }
        }
        compose.waitForIdle()
    }

    /** 空态：Cookie 未配置（空串）⇒ 输入框回显 hint 占位，多行卡仍要能量。 */
    @Test
    fun `Hanime设置页空态能完成布局`() {
        screen(cookie = "")
    }

    /** 有数据：Cookie 是超长单行串（浏览器整串粘贴，不换行）⇒ 多行框的测量路径。 */
    @Test
    fun `Hanime设置页有数据能完成布局`() {
        screen(cookie = "cf_clearance=abc; session=def; " + "x".repeat(200))
    }
}