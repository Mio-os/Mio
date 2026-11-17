package com.mine.minechat.feature.settings

import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.test.platform.app.InstrumentationRegistry
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.feature.settings.component.ChatRenderGroup
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ChatRenderPreferencesLayoutTest {
    @get:Rule val compose = createComposeRule()

    @Test fun onlyMermaidAndInlineHtmlRenderControlsRemain() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        compose.setContent {
            MineChatTheme {
                ChatRenderGroup(
                    markdown = true, latex = true, mermaid = true, html = true,
                    onMarkdownToggle = {}, onLatexToggle = {}, onMermaidToggle = {}, onHtmlToggle = {},
                )
            }
        }
        compose.onNodeWithText(context.getString(R.string.settings_item_mermaid)).assertExists()
        compose.onNodeWithText(context.getString(R.string.settings_item_html)).assertExists()
        compose.onNodeWithText("代码块 HTML 渲染").assertDoesNotExist()
    }
}
