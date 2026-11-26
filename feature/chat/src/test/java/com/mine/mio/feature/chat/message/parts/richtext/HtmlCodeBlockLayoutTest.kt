package com.mine.mio.feature.chat.message.parts.richtext

import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.feature.chat.R
import com.mine.mio.feature.chat.message.parts.richtext.richcontent.LocalRichContentActivator
import com.mine.mio.feature.chat.message.parts.richtext.richcontent.LocalRichContentCoordinator
import com.mine.mio.feature.chat.message.parts.richtext.richcontent.ProvideRichContentContext
import com.mine.mio.feature.chat.message.parts.richtext.richcontent.RichBlockId
import com.mine.mio.feature.chat.message.parts.richtext.richcontent.RichBlockState
import com.mine.mio.feature.chat.message.parts.richtext.richcontent.RichContentHost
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

    @Test fun collapsedSourceCopiesAllAndOpensExistingSourceViewer() {
        val host = RichContentHost(context)
        val html = tallDocument()
        render(host, "html", html)
        val copy = compose.onNodeWithContentDescription(context.getString(com.mine.mio.core.contentui.R.string.chat_rich_copy_code))
        val full = compose.onNodeWithContentDescription(context.getString(com.mine.mio.core.contentui.R.string.chat_html_open_fullscreen))
        val copyPosition = copy.fetchSemanticsNode().positionInRoot
        val fullPosition = full.fetchSemanticsNode().positionInRoot
        assertTrue(copyPosition.x < fullPosition.x)
        assertEquals(copyPosition.y, fullPosition.y, 0.1f)
        compose.onNodeWithText(LastLine, substring = true).assertDoesNotExist()

        copy.performClick()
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

    @Test fun unlabelledHtmlDocumentAlsoUsesSourceAndActions() {
        val host = RichContentHost(context)
        render(host, "", "<!doctype html>\n<html><body>source marker</body></html>\n")
        compose.onNodeWithText("source marker", substring = true).assertExists()
        compose.onNodeWithContentDescription(context.getString(com.mine.mio.core.contentui.R.string.chat_html_open_fullscreen)).assertExists()
        assertListOnly(host)
    }

    private fun assertListOnly(host: RichContentHost) {
        assertNull(host.activation.value)
        assertFalse(host.isWebViewCreated())
        assertEquals(RichBlockState.Idle, host.coordinator.stateFor(RichBlockId("message", 0, 0)).value)
    }

    private fun render(host: RichContentHost, language: String, html: String) {
        val fence = "```"
        compose.setContent {
            MioTheme {
                CompositionLocalProvider(
                    LocalRichContentCoordinator provides host.coordinator,
                    LocalRichContentActivator provides host::requestActivation,
                ) {
                    ProvideRichContentContext("message", 0, mermaidEnabled = true) {
                        Box(Modifier.width(360.dp)) {
                            MarkdownText(content = "$fence$language\n$html$fence", color = Color.Black, latexEnabled = false)
                        }
                    }
                }
            }
        }
        compose.waitUntil(5_000) {
            compose.onAllNodesWithContentDescription(context.getString(com.mine.mio.core.contentui.R.string.chat_html_open_fullscreen))
                .fetchSemanticsNodes().isNotEmpty()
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
