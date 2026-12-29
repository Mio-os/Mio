package com.mine.mio.feature.chat.message.parts.richtext

import com.mine.mio.feature.chat.pipeline.FinalMarkdownCache
import com.mine.mio.feature.chat.pipeline.MarkdownDisplayInputs

import com.mine.mio.core.contentui.cache.FinalMarkdownDiskStore
import com.mine.mio.core.contentui.cache.FinalMarkdownKey
import com.mine.mio.core.contentui.render.MarkdownArtifact
import com.mine.mio.core.contentui.render.MarkdownParseCache
import com.mine.mio.core.contentui.render.prepareTerminalMarkdownIfCurrent
import android.content.Context
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.test.core.app.ApplicationProvider
import com.mine.mio.core.model.ChatMessage
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.ChatRole
import com.mine.mio.core.model.RegexPlacement
import com.mine.mio.core.model.RegexScript
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.mio.feature.chat.pipeline.CachedContent
import com.mine.mio.feature.chat.pipeline.ChatPresentationPipeline
import com.mine.mio.feature.chat.pipeline.PresentationRequest
import com.mine.mio.feature.chat.pipeline.DisplayRegexPartCache
import com.mine.mio.feature.chat.pipeline.DisplaySkinSnapshotStore
import com.mine.mio.feature.chat.message.MessageDisplayConfig
import com.mine.mio.feature.chat.message.MessageGenerationState
import com.mine.mio.feature.chat.message.MessageList
import com.mine.mio.feature.chat.pipeline.displaySkinHandle
import com.mine.mio.core.contentui.render.LocalBodyStreaming
import com.mine.mio.core.contentui.document.DocumentBlock
import com.mine.mio.core.contentui.document.InlineNode
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.feature.chat.pipeline.transformPartsCached
import java.util.concurrent.TimeUnit
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLog

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class StreamingMarkdownCompositionTest {
    @get:Rule val compose = createComposeRule()
    @get:Rule val folder = TemporaryFolder()
    private var content by mutableStateOf("opening")
    private var streaming by mutableStateOf(true)
    private var latex by mutableStateOf(false)
    private var messageId by mutableStateOf(0)

    @Before fun reset() {
        clearCaches()
        ShadowLog.clear()
    }
    @After fun clearCaches() {
        MarkdownParseCache.clearForTest()
        DisplayRegexPartCache.clearForTest()
    }

    private fun mount() {
        compose.setContent {
            MioTheme {
                key(messageId) {
                    CompositionLocalProvider(LocalBodyStreaming provides streaming) {
                        MarkdownText(content, latexEnabled = latex)
                    }
                }
            }
        }
    }

    private fun awaitText(expected: String) {
        compose.waitUntil(10_000) {
            compose.onAllNodesWithText(expected).fetchSemanticsNodes().isNotEmpty()
        }
    }

    private fun parsesOf(source: String): Int = ShadowLog.getLogsForTag("MioMarkdown").count {
        it.msg.startsWith("parseMarkdown: content=${source.length} chars ")
    }

    @Test fun distinctStreamUpdatesPreserveAllHistoryUntilFinalAdmission() {
        val sentinel = MarkdownArtifact(emptyList(), listOf(DocumentBlock.Paragraph("h0", listOf(InlineNode.Text("history")))))
        val history = List(MarkdownParseCache.MAX_ENTRIES) { "history-$it" }
        history.forEach { MarkdownParseCache.put(it, false, sentinel) }
        mount()
        awaitText(content)
        var accumulated = content
        repeat(64) { index ->
            accumulated += " w$index"
            compose.runOnIdle { content = accumulated }
            awaitText(accumulated)
            assertNull("Published draft $index", MarkdownParseCache.get(accumulated, false))
        }
        history.forEach { assertSame(sentinel, MarkdownParseCache.get(it, false)) }

        val beforeSettlement = parsesOf(accumulated)
        compose.runOnIdle { streaming = false }
        compose.waitForIdle()
        val final = MarkdownParseCache.get(accumulated, false)
        assertNotNull(final)
        assertEquals(accumulated, blocksSelectionText(final!!.blocks))
        assertEquals("Same-content settlement parsed again", beforeSettlement, parsesOf(accumulated))
        assertEquals(history.size - 1, history.count { MarkdownParseCache.get(it, false) === sentinel })
    }

    @Test fun coldFirstStreamSnapshotIsParsedOnce() {
        val first = content
        mount()
        awaitText(first)
        compose.runOnIdle { content = "$first with another word" }
        awaitText(content)
        assertEquals("Parses of the first cold snapshot", 1, parsesOf(first))
    }

    @Test fun aWarmDisplayRegexOnReentryKeepsTheGeneratingTailOutOfHistoryCache() {
        val session = "skin-reentry"
        val disk = FinalMarkdownDiskStore(folder.newFolder())
        val cache = FinalMarkdownCache(disk)
        val script = RegexScript("skin", "skin", findRegex = "raw", replaceString = "styled",
            placement = listOf(RegexPlacement.AI_OUTPUT))
        val dir = ApplicationProvider.getApplicationContext<Context>().cacheDir
        val skin = displaySkinHandle(listOf(script), null, DisplaySkinSnapshotStore(dir))
        val messages = listOf("raw history", "raw draft").mapIndexed { index, text ->
            ChatMessage("msg-$index", ChatRole.Assistant, listOf(ChatMessagePart.Text(text)))
        }
        // Returning to the list with an already transformed tail but a cold Markdown cache.
        messages.forEachIndexed { index, message ->
            transformPartsCached(message.role, message.parts, messages.lastIndex - index, skin.scripts, skin.scriptsStamp, "")
        }
        val inputs = MarkdownDisplayInputs(latex = false, skin = skin, macro = null, markdown = true)
        compose.setContent {
            MioTheme {
                val scope = rememberCoroutineScope()
                val pipeline = remember(cache, scope) { ChatPresentationPipeline(scope = scope, cache = cache) }
                val pages by pipeline.pages.collectAsStateWithLifecycle()
                val source = CachedContent(messages, emptyMap(), liveReplyId = messages.last().id)
                val page = pipeline.submit(
                    PresentationRequest(
                        sessionId = session,
                        content = source,
                        inputs = inputs,
                        saved = null,
                        generating = true,
                        cold = false,
                        loading = false,
                        hasOlder = false,
                        newerCount = 0,
                    ),
                ) ?: pages[session]
                if (page != null) {
                    MessageList(
                        messages = page.messages,
                        preparedMessages = page.bodies,
                        generation = MessageGenerationState(generating = true),
                        sessionId = session,
                        config = MessageDisplayConfig(latexEnabled = false, avatarSurge = false),
                        readOnly = true,
                    )
                }
            }
        }
        awaitText("styled draft")
        compose.waitUntil(10_000) { MarkdownParseCache.get("styled history", false) != null }
        // The preparation pipeline scans settled history before the live tail on a background dispatcher.
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(1)
        compose.waitUntil(5_000) {
            MarkdownParseCache.get("styled draft", false) != null || System.nanoTime() >= deadline
        }
        assertNull("Display-regex pipeline cached the active draft", MarkdownParseCache.get("styled draft", false))
    }

    @Test fun aDifferentFinalBodyReparsesWithItsLinkDefinition() {
        mount()
        awaitText(content)
        val draft = "A [reference][target]"
        compose.runOnIdle { content = draft }
        awaitText(draft)
        val final = draft + "\n\n[target]: https://example.org/docs"
        compose.runOnIdle { content = final }
        awaitText(draft)
        assertNull(MarkdownParseCache.get(final, false))
        compose.runOnIdle { streaming = false }
        awaitText("A reference")
        val para = MarkdownParseCache.get(final, false)!!.blocks.single() as DocumentBlock.Paragraph
        val link = para.inlines.filterIsInstance<InlineNode.Link>().single()
        assertEquals("https://example.org/docs", link.href)
        assertNull(MarkdownParseCache.get(draft, false))
    }

    @Test fun sessionPreparationReusesTheAlreadyDisplayedFinalBodyOnAColdDisk() {
        val session = "compose-replay"
        val disk = FinalMarkdownDiskStore(folder.newFolder())
        val cache = FinalMarkdownCache(disk)
        val inputs = MarkdownDisplayInputs(false, null, null)
        var preparedArtifact: MarkdownArtifact? = null
        compose.setContent {
            MioTheme {
                val scope = rememberCoroutineScope()
                val pipeline = remember(cache, scope) { ChatPresentationPipeline(scope = scope, cache = cache) }
                val pages by pipeline.pages.collectAsStateWithLifecycle()
                val message = ChatMessage("reply", ChatRole.Assistant, listOf(ChatMessagePart.Text(content)), createdAt = 1L)
                val source = CachedContent(listOf(message), emptyMap(), message.id.takeIf { streaming })
                val submitted = pipeline.submit(
                    PresentationRequest(
                        sessionId = session,
                        content = source,
                        inputs = inputs,
                        saved = null,
                        generating = streaming,
                        cold = false,
                        loading = false,
                        hasOlder = false,
                        newerCount = 0,
                    ),
                )
                val page = pages[session] ?: submitted
                if (page != null) {
                    SideEffect { preparedArtifact = page.bodies[message.id]?.artifacts?.get(0) }
                    MessageList(
                        messages = page.messages,
                        preparedMessages = page.bodies,
                        generation = MessageGenerationState(generating = streaming),
                        sessionId = session,
                        config = MessageDisplayConfig(latexEnabled = false, avatarSurge = false),
                        readOnly = true,
                    )
                }
            }
        }
        awaitText(content)
        val final = "**complete tail on a cold disk**"
        compose.runOnIdle { content = final }
        awaitText("complete tail on a cold disk")
        val before = parsesOf(final)
        assertEquals(1, before)
        assertNull(MarkdownParseCache.get(final, false))
        val shown = prepareTerminalMarkdownIfCurrent(com.mine.mio.feature.chat.pipeline.contentDocumentKey("reply", com.mine.mio.feature.chat.pipeline.PartKey.Body(0)), final, false)
        assertNotNull(shown)
        assertSame(shown, MarkdownParseCache.get(final, false))
        assertNull(prepareTerminalMarkdownIfCurrent(com.mine.mio.feature.chat.pipeline.contentDocumentKey("reply", com.mine.mio.feature.chat.pipeline.PartKey.Body(0)), "opening", false))
        assertNull(prepareTerminalMarkdownIfCurrent(com.mine.mio.feature.chat.pipeline.contentDocumentKey("reply", com.mine.mio.feature.chat.pipeline.PartKey.Body(0)), final, true))
        assertNull(prepareTerminalMarkdownIfCurrent(com.mine.mio.feature.chat.pipeline.contentDocumentKey("reply", com.mine.mio.feature.chat.pipeline.PartKey.Body(1)), final, false))
        assertNull(prepareTerminalMarkdownIfCurrent(com.mine.mio.feature.chat.pipeline.contentDocumentKey("other", com.mine.mio.feature.chat.pipeline.PartKey.Body(0)), final, false))
        compose.runOnIdle { streaming = false }
        val key = FinalMarkdownKey.of(session, "reply", 0, false, final)
        compose.waitUntil(10_000) { compose.runOnIdle { preparedArtifact != null } }
        compose.waitUntil(10_000) { disk.contains(key) }
        assertSame(shown, preparedArtifact)
        assertSame(preparedArtifact, MarkdownParseCache.get(final, false))
        assertNull(prepareTerminalMarkdownIfCurrent(com.mine.mio.feature.chat.pipeline.contentDocumentKey("reply", com.mine.mio.feature.chat.pipeline.PartKey.Body(0)), final, false))
        assertEquals("Additional parse during session handoff", before, parsesOf(final))
    }

    @Test fun lateBurstAndRemountKeepTheNewMessagesFinalText() {
        mount()
        awaitText(content)
        compose.runOnIdle {
            repeat(600) { content = "old message update $it" }
        }
        awaitText("old message update 599")
        compose.runOnIdle { messageId++; content = "**replacement**" }
        awaitText("replacement")
        compose.runOnIdle { streaming = false }
        compose.waitForIdle()
        val strongPara = MarkdownParseCache.get(content, false)!!.blocks.single() as DocumentBlock.Paragraph
        val strong = strongPara.inlines.filterIsInstance<InlineNode.Strong>().single()
        assertEquals("replacement", (strong.children.single() as InlineNode.Text).value)
        repeat(600) { assertNull(MarkdownParseCache.get("old message update $it", false)) }
    }

    @Test fun latexSwitchAtSettlementUsesTheNewCacheKey() {
        content = "inline \$x\$"
        mount()
        awaitText(content)
        compose.runOnIdle { latex = true; streaming = false }
        compose.waitForIdle()
        compose.waitUntil(10000) { MarkdownParseCache.get(content, true) != null }
        assertEquals(listOf("x"), MarkdownParseCache.get(content, true)!!.formulas)
        assertNull(MarkdownParseCache.get(content, false))
    }
}
