package com.mine.minechat.feature.tools

import androidx.compose.ui.test.junit4.createComposeRule
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

// Hanime1 工具设置页 Compose 布局冒烟（Robolectric / JVM）：说明文字 + Cookie 多行可编辑卡。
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

    // 空态：Cookie 未配置 ⇒ 输入框回显 hint 占位。
    @Test
    fun `Hanime设置页空态能完成布局`() {
        screen(cookie = "")
    }

    // 有数据：Cookie 是超长单行串 ⇒ 多行框的测量路径。
    @Test
    fun `Hanime设置页有数据能完成布局`() {
        screen(cookie = "cf_clearance=abc; session=def; " + "x".repeat(200))
    }
}