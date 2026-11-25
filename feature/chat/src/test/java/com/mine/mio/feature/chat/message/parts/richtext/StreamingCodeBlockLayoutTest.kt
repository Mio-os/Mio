package com.mine.mio.feature.chat.message.parts.richtext

import com.mine.mio.feature.chat.message.presentation.ChatPresentationProjector

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.feature.chat.R
import com.mine.mio.feature.chat.message.parts.LocalBodyStreaming
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowLog

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w393dp-h1120dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class StreamingCodeBlockLayoutTest {
    @get:Rule val compose = createComposeRule()
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private var content by mutableStateOf("")
    private var streaming by mutableStateOf(true)
    private var measuredHeight by mutableStateOf(0)

    @Before fun reset() {
        ChatPresentationProjector.Shared.clearForTest()
        ShadowLog.clear()
        measuredHeight = 0
        streaming = true
    }

    @After fun tearDown() {
        ChatPresentationProjector.Shared.clearForTest()
    }

    @Test fun streamingCodeBlockCapsImmediatelyAt50LinesWithZeroJumpOnCompletion() {
        val prefix = "代码输出：\n\n```kotlin\n"
        val initial50 = (1..50).joinToString("\n") { "val line$it = $it" }
        content = prefix + initial50

        compose.setContent {
            MioTheme {
                CompositionLocalProvider(LocalBodyStreaming provides streaming) {
                    Box(Modifier.width(360.dp).onSizeChanged { measuredHeight = it.height }) {
                        MarkdownText(content = content, color = Color.Black, latexEnabled = false)
                    }
                }
            }
        }
        compose.waitUntil(10_000) {
            compose.onAllNodesWithText("val line50 = 50", substring = true).fetchSemanticsNodes().isNotEmpty()
        }
        val footer51 = context.getString(R.string.chat_code_view_full, 51)
        compose.onNodeWithText(footer51).assertDoesNotExist()
        val parsesAfterOpen = parseLogCount()

        var acc = content
        for (line in 51..120) {
            acc += "\nval line$line = $line"
            compose.runOnIdle { content = acc }
        }
        val footer120 = context.getString(R.string.chat_code_view_full, 120)
        compose.waitUntil(10_000) {
            compose.onAllNodesWithText(footer120).fetchSemanticsNodes().isNotEmpty()
        }
        // 流式超过 50 行立即折叠：第 60/120 行不在预览中，且未触发全量重解析
        compose.onNodeWithText("val line60 = 60", substring = true).assertDoesNotExist()
        compose.onNodeWithText("val line120 = 120", substring = true).assertDoesNotExist()
        assertEquals("Open fence appends must not trigger full markdown reparses", parsesAfterOpen, parseLogCount())

        val heightWhileStreaming = compose.runOnIdle { measuredHeight }
        assertTrue(heightWhileStreaming > 0)

        // 闭合围栏 + 结束流式：高度严格不变（零跳动）
        val closed = "$acc\n```"
        compose.runOnIdle { content = closed }
        compose.waitForIdle()
        val heightAfterClose = compose.runOnIdle { measuredHeight }
        assertEquals("Closing fence must keep identical preview height", heightWhileStreaming, heightAfterClose)

        compose.runOnIdle { streaming = false }
        compose.waitForIdle()
        val heightAfterFinish = compose.runOnIdle { measuredHeight }
        assertEquals("Finishing streaming must not collapse/jump the code block", heightWhileStreaming, heightAfterFinish)
        compose.onNodeWithText(footer120).assertExists()
    }

    @Test fun openingViewerDuringStreamingSurvivesIncomingChunks() {
        val prefix = "```kotlin\n"
        val initial55 = (1..55).joinToString("\n") { "val item$it = $it" }
        content = prefix + initial55
        compose.setContent {
            MioTheme {
                CompositionLocalProvider(LocalBodyStreaming provides streaming) {
                    Box(Modifier.width(360.dp)) {
                        MarkdownText(content = content, color = Color.Black, latexEnabled = false)
                    }
                }
            }
        }
        val footer55 = context.getString(R.string.chat_code_view_full, 55)
        compose.waitUntil(10_000) {
            compose.onAllNodesWithText(footer55).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithText(footer55).performClick()
        val title55 = context.getString(R.string.chat_code_full_title, "kotlin", 55)
        compose.waitUntil(5_000) {
            compose.onAllNodesWithText(title55).fetchSemanticsNodes().isNotEmpty()
        }

        // 流式继续到来新行，全屏查看器保持打开并同步更新行数与内容
        compose.runOnIdle { content = "$content\nval item56 = 56" }
        val title56 = context.getString(R.string.chat_code_full_title, "kotlin", 56)
        compose.waitUntil(5_000) {
            compose.onAllNodesWithText(title56).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithText("val item56 = 56", substring = true).assertExists()
    }

    private fun parseLogCount(): Int = ShadowLog.getLogsForTag("MioMarkdown").count {
        it.msg.startsWith("parseMarkdown: ")
    }
}
