package com.mine.minechat.feature.datamanage.component

import androidx.compose.ui.test.junit4.createComposeRule
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * 数据管理页 **Compose 布局冒烟**（Robolectric / JVM）。
 *
 * 只 `setContent` + `waitForIdle`：不点、不测外观——判断的是「这棵树能不能被测量」，
 * 专抓 `SettingsPage`（自带滚动）里再套滚动导致的无界高度崩溃（2026-10-30 同款真机崩因）。
 *
 * 页面主体 [DataManageScreenContent] 本身就是 `SettingsPage` 包裹体（`internal`，同模块测试
 * 可直接调）⇒ 不需要造 VM，全部参数用空 lambda。该页无空态分支（导出/导入两行恒在），故一条。
 */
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