package com.mine.minechat.feature.datamanage.component

import androidx.compose.ui.test.junit4.createComposeRule
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

// 数据管理页布局冒烟测试：只验证 Compose 树能完成测量，不点、不测外观。
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class DataManageContentLayoutTest {

    @get:Rule
    val compose = createComposeRule()

    @Test
    fun `数据管理页能完成布局`() {
        compose.setContent {
            MineChatTheme {
                DataManageScreenContent(
                    onBack = {},
                    onExportClick = {},
                    onImportClick = {},
                )
            }
        }
        compose.waitForIdle()
    }
}