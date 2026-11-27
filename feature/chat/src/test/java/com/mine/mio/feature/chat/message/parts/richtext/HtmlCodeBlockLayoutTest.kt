package com.mine.mio.feature.chat.message.parts.richtext

import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.model.ChatMessage
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.ChatRole
import com.mine.mio.feature.chat.R
import com.mine.mio.feature.chat.message.LocalMessageInteraction
import com.mine.mio.feature.chat.message.MessageBubbleContent
import com.mine.mio.feature.chat.message.MessageDisplayConfig
import com.mine.mio.feature.chat.message.MessageInteraction
import com.mine.mio.feature.chat.message.MessageInteractionState
import com.mine.mio.feature.chat.message.parts.richtext.richcontent.LocalRichContentActivator
import com.mine.mio.feature.chat.message.parts.richtext.richcontent.LocalRichContentCoordinator
import com.mine.mio.feature.chat.message.parts.richtext.richcontent.ProvideRichContentContext
import com.mine.mio.feature.chat.message.parts.richtext.richcontent.RichBlockId
import com.mine.mio.feature.chat.message.parts.richtext.richcontent.RichBlockState
import com.mine.mio.feature.chat.message.parts.richtext.richcontent.RichContentHost
import com.mine.mio.feature.chat.message.parts.richtext.richcontent.wrapMermaidDocument
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w393dp-h1120dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class HtmlCodeBlockLayoutTest {
    @get:Rule val compose = createComposeRule()
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext

    @Test fun htmlCodeBlockFloatsOnlyExpandButtonAndCopiesViaLongPress() {
        val host = RichContentHost(context)
        val html = tallDocument()
        render(host, "html", html)

        // 无独立复制按钮，仅右上角悬浮放大钮（与首行代码纵向重叠、不占顶栏行高）
        compose.onNodeWithContentDescription(context.getString(com.mine.mio.core.contentui.R.string.chat_rich_copy_code))
            .assertDoesNotExist()
        val expand = compose.onNodeWithContentDescription(context.getString(com.mine.mio.core.contentui.R.string.chat_html_open_fullscreen))
        val codeNode = compose.onNodeWithText("<html><body>", substring = true)
        val expandBounds = expand.fetchSemanticsNode().boundsInRoot
        val codeBounds = codeNode.fetchSemanticsNode().boundsInRoot
        assertTrue("expand should sit near right edge", expandBounds.right > 280f)
        assertTrue("expand should float over top area instead of occupying a header row", codeBounds.top < expandBounds.bottom)
        compose.onNodeWithText(LastLine, substring = true).assertDoesNotExist()

        codeNode.performTouchInput { longClick() }
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val copied = compose.runOnIdle { clipboard.primaryClip?.getItemAt(0)?.text?.toString() }
        assertEquals(html, copied)
        assertNull(host.activation.value)

        val preview = compose.onNodeWithText(context.getString(com.mine.mio.core.contentui.R.string.chat_code_view_full, html.trimEnd('\n').lines().size))
        preview.performClick()
        val title = context.getString(com.mine.mio.core.contentui.R.string.chat_code_full_title, "html", html.trimEnd('\n').lines().size)
        compose.waitUntil(5_000) { compose.onAllNodesWithText(title).fetchSemanticsNodes().isNotEmpty() }
        compose.onNode(hasScrollToIndexAction()).performScrollToNode(hasText(LastLine, substring = true))
        compose.onNodeWithText(LastLine, substring = true).assertExists()
        compose.onNodeWithContentDescription(context.getString(com.mine.mio.core.contentui.R.string.chat_subagent_close)).performClick()
        preview.assertExists()
        assertListOnly(host)
    }

    @Test fun htmOnlyRequestsFullscreenOnExplicitOpenWithWholeDocument() {
        val host = RichContentHost(context)
        val html = tallDocument()
        render(host, "htm", html)
        assertListOnly(host)
        compose.onNodeWithContentDescription(context.getString(com.mine.mio.core.contentui.R.string.chat_html_open_fullscreen)).performClick()
        assertEquals(html, host.activation.value?.html)
        assertEquals("html", host.activation.value?.title)
        assertEquals(RichBlockState.Idle, host.coordinator.stateFor(RichBlockId("message", 0, 0)).value)
    }

    @Test fun unlabelledHtmlDocumentAlsoUsesSourceAndFloatingExpand() {
        val host = RichContentHost(context)
        render(host, "", "<!doctype html>\n<html><body>source marker</body></html>\n")
        compose.onNodeWithText("source marker", substring = true).assertExists()
        compose.onNodeWithContentDescription(context.getString(com.mine.mio.core.contentui.R.string.chat_html_open_fullscreen)).assertExists()
        compose.onNodeWithContentDescription(context.getString(com.mine.mio.core.contentui.R.string.chat_rich_copy_code)).assertDoesNotExist()
        assertListOnly(host)
    }

    @Test fun mermaidRendersAsSourceCardAndExpandsToFullscreenWebViewOnClick() {
        val host = RichContentHost(context)
        val diagram = "flowchart LR\n  A[Start] --> B[End]\n"
        render(host, "mermaid", diagram, waitDesc = context.getString(R.string.chat_rich_expand))
        assertListOnly(host)
        compose.onNodeWithText("flowchart LR", substring = true).assertExists()
        compose.onNodeWithContentDescription(context.getString(com.mine.mio.core.contentui.R.string.chat_rich_copy_code)).assertDoesNotExist()
        compose.onNodeWithContentDescription(context.getString(R.string.chat_rich_expand)).performClick()
        assertEquals("mermaid", host.activation.value?.title)
        assertEquals(diagram.trimEnd('\n'), host.activation.value?.mermaidSource)
        assertNull(host.activation.value?.html)
        assertFalse(host.isWebViewCreated())
    }

    @Test fun plainCodeBlockAndDisabledMermaidHideExpandButton() {
        val host = RichContentHost(context)
        val fence = "```"
        compose.setContent {
            MioTheme {
                CompositionLocalProvider(
                    LocalRichContentCoordinator provides host.coordinator,
                    LocalRichContentActivator provides host::requestActivation,
                ) {
                    ProvideRichContentContext("message", 0, mermaidEnabled = false) {
                        Box(Modifier.width(360.dp)) {
                            MarkdownText(
                                content = "${fence}kotlin\nval x = 1\n$fence\n\n${fence}mermaid\ngraph LR\n  A-->B\n$fence",
                                color = Color.Black,
                                latexEnabled = false,
                            )
                        }
                    }
                }
            }
        }
        compose.waitUntil(5_000) { compose.onAllNodesWithText("val x = 1", substring = true).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithContentDescription(context.getString(com.mine.mio.core.contentui.R.string.chat_html_open_fullscreen)).assertDoesNotExist()
        compose.onNodeWithContentDescription(context.getString(R.string.chat_rich_expand)).assertDoesNotExist()
        compose.onNodeWithContentDescription(context.getString(com.mine.mio.core.contentui.R.string.chat_rich_copy_code)).assertDoesNotExist()
    }

    @Test fun longPressCodeCopiesWithoutMenuWhileLongPressTableOpensMessageMenu() {
        val state = MessageInteractionState()
        val fence = "```"
        val md = "| 列1 | 列2 |\n|---|---|\n| 表元A | 表元B |\n\n${fence}kotlin\nfun greet() = \"mio\"\n$fence"
        val message = ChatMessage(
            id = "m-lp",
            role = ChatRole.Assistant,
            parts = listOf(ChatMessagePart.Text(md)),
            createdAt = 1L,
        )
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(android.content.ClipData.newPlainText("init", "before"))

        compose.setContent {
            MioTheme {
                CompositionLocalProvider(LocalMessageInteraction provides state) {
                    Box(Modifier.width(360.dp)) {
                        MessageBubbleContent(
                            message = message,
                            displayedParts = message.parts,
                            enabled = true,
                            readOnly = false,
                            config = MessageDisplayConfig(markdownEnabled = true, latexEnabled = false),
                            ttsPhase = null,
                            onCopy = {},
                            onRetry = {},
                            onListen = null,
                            onExpandEdit = null,
                            onEdit = { _, _ -> },
                            onDelete = {},
                        ) {
                            MarkdownText(content = md, color = Color.Black, latexEnabled = false)
                        }
                    }
                }
            }
        }
        compose.waitUntil(5_000) {
            compose.onAllNodesWithText("fun greet()", substring = true).fetchSemanticsNodes().isNotEmpty()
        }

        // 1. 长按代码块：仅复制代码，不弹消息快捷菜单
        compose.onNodeWithText("fun greet()", substring = true).performTouchInput { longClick() }
        compose.runOnIdle {
            assertEquals("fun greet() = \"mio\"", clipboard.primaryClip?.getItemAt(0)?.text?.toString())
            assertNull("long-pressing code block must not open message context menu", state.active)
        }

        // 2. 长按非代码块区域（表格）：弹出消息快捷菜单
        compose.onNodeWithText("表元A", substring = true).performTouchInput { longClick() }
        compose.runOnIdle {
            assertTrue("long-pressing table should open message context menu", state.active is MessageInteraction.Menu)
        }
    }

    @Test fun wrapMermaidDocumentUsesOfflineAssetAndEscapesScriptClose() {
        val doc = wrapMermaidDocument("graph LR\n  A[\"</script>\"] --> B", "dark", mapOf("primaryColor" to "#123456"))
        assertTrue(doc.contains("/assets/richcontent/mermaid.min.js"))
        assertTrue(doc.contains("securityLevel:'strict'"))
        assertTrue(doc.contains("useMaxWidth:false"))
        assertFalse(doc.contains("\"</script>\""))
        assertTrue(doc.contains("<\\/script>"))
    }

    private fun assertListOnly(host: RichContentHost) {
        assertNull(host.activation.value)
        assertFalse(host.isWebViewCreated())
        assertEquals(RichBlockState.Idle, host.coordinator.stateFor(RichBlockId("message", 0, 0)).value)
    }

    private fun render(
        host: RichContentHost,
        language: String,
        body: String,
        waitDesc: String = context.getString(com.mine.mio.core.contentui.R.string.chat_html_open_fullscreen),
    ) {
        val fence = "```"
        compose.setContent {
            MioTheme {
                CompositionLocalProvider(
                    LocalRichContentCoordinator provides host.coordinator,
                    LocalRichContentActivator provides host::requestActivation,
                ) {
                    ProvideRichContentContext("message", 0, mermaidEnabled = true) {
                        Box(Modifier.width(360.dp)) {
                            MarkdownText(content = "$fence$language\n$body$fence", color = Color.Black, latexEnabled = false)
                        }
                    }
                }
            }
        }
        compose.waitUntil(5_000) {
            compose.onAllNodesWithContentDescription(waitDesc).fetchSemanticsNodes().isNotEmpty()
        }
    }

    private fun tallDocument(): String = buildString {
        appendLine("<html><body>")
        repeat(65) { appendLine("  <p>line $it &amp; code</p>") }
        appendLine("  <footer>$LastLine</footer>")
        appendLine("</body></html>")
        appendLine()
    }

    private companion object { const val LastLine = "final-source-marker" }
}
