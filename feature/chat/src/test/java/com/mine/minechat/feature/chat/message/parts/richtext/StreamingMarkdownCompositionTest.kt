package com.mine.minechat.feature.chat.message.parts.richtext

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
import com.mine.minechat.core.model.ChatMessage
import com.mine.minechat.core.model.ChatMessagePart
import com.mine.minechat.core.model.ChatRole
import com.mine.minechat.core.model.RegexPlacement
import com.mine.minechat.core.model.RegexScript
import com.mine.minechat.feature.chat.component.CachedContent
import com.mine.minechat.feature.chat.component.rememberPreparedChatContent
import com.mine.minechat.feature.chat.message.DisplayRegexPartCache
import com.mine.minechat.feature.chat.message.DisplaySkinSnapshotStore
import com.mine.minechat.feature.chat.message.MessageDisplayConfig
import com.mine.minechat.feature.chat.message.MessageList
import com.mine.minechat.feature.chat.message.displaySkinHandle
import com.mine.minechat.feature.chat.message.parts.LocalBodyStreaming
import com.mine.minechat.feature.chat.message.parts.LocalFinishingReply
import com.mine.minechat.feature.chat.message.parts.LocalFinishingReplies
import com.mine.minechat.feature.chat.message.transformPartsCached
import java.util.concurrent.TimeUnit
import org.jsoup.Jsoup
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
    private var finishing by mutableStateOf(false)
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
            key(messageId) {
                CompositionLocalProvider(LocalBodyStreaming provides streaming, LocalFinishingReply provides finishing) {
                    MarkdownText(content, latexEnabled = latex)
                }
            }
        }
    }

    private fun awaitText(expected: String) {
        compose.waitUntil(10_000) {
            compose.onAllNodesWithText(expected).fetchSemanticsNodes().isNotEmpty()
        }
    }

    private fun parsesOf(source: String): Int = ShadowLog.getLogsForTag("MineChatMarkdown").count {
        it.msg.startsWith("parseMarkdown: content=${source.length} chars ")
    }

    @Test fun distinctStreamUpdatesPreserveAllHistoryUntilFinalAdmission() {
        val sentinel = MarkdownArtifact(emptyList(), Jsoup.parse("<p>history</p>"))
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
        compose.runOnIdle { finishing = true }
        awaitText(accumulated)
        compose.runOnIdle { finishing = false; streaming = false }
        compose.waitForIdle()
        val final = MarkdownParseCache.get(accumulated, false)
        assertNotNull(final)
        assertEquals(accumulated, final!!.document.body().text())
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
        val script = RegexScript("skin", "skin", findRegex = "raw", replaceString = "styled",
            placement = listOf(RegexPlacement.AI_OUTPUT), markdownOnly = true)
        val dir = ApplicationProvider.getApplicationContext<Context>().cacheDir
        val skin = displaySkinHandle(listOf(script), null, DisplaySkinSnapshotStore(dir))
        val messages = listOf("raw history", "raw draft").mapIndexed { index, text ->
            ChatMessage("msg-$index", ChatRole.Assistant, listOf(ChatMessagePart.Text(text)))
        }
        // Returning to the list with an already transformed tail but a cold Markdown cache.
        messages.forEachIndexed { index, message ->
            transformPartsCached(message.role, message.parts, messages.lastIndex - index, skin.scripts, skin.scriptsStamp, "")
        }
        compose.setContent {
            MessageList(messages = messages, generating = true, versions = emptyMap(), skin = skin,
                onRegenerate = {}, onSwipeVersion = { _, _ -> }, onDelete = {}, onEdit = { _, _ -> },
                config = MessageDisplayConfig(latexEnabled = false, avatarSurge = false), readOnly = true)
        }
        awaitText("styled draft")
        compose.waitUntil(10_000) { MarkdownParseCache.get("styled history", false) != null }
        // The window scans history before the tail on a background dispatcher.
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(1)
        compose.waitUntil(5_000) {
            MarkdownParseCache.get("styled draft", false) != null || System.nanoTime() >= deadline
        }
        assertNull("Display-regex window cached the active draft", MarkdownParseCache.get("styled draft", false))
    }

    @Test fun aDifferentFinalBodyReparsesWithItsLinkDefinition() {
        mount()
        awaitText(content)
        val draft = "A [reference][target]"
        compose.runOnIdle { content = draft }
        awaitText(draft)
        val final = draft + "\n\n[target]: https://example.org/docs"
        compose.runOnIdle { finishing = true; content = final }
        awaitText(draft)
        assertNull(MarkdownParseCache.get(final, false))
        compose.runOnIdle { finishing = false; streaming = false }
        awaitText("A reference")
        val doc = MarkdownParseCache.get(final, false)!!.document
        assertEquals("https://example.org/docs", doc.select("a").single().attr("href"))
        assertNull(MarkdownParseCache.get(draft, false))
    }

    @Test fun sessionPreparationReusesTheAlreadyDisplayedFinalBodyOnAColdDisk() {
        val session = "compose-replay"
        val disk = FinalMarkdownDiskStore(folder.newFolder())
        val cache = FinalMarkdownCache(disk)
        val inputs = MarkdownDisplayInputs(false, null, null)
        var preparedArtifact: MarkdownArtifact? = null
        compose.setContent {
            val message = ChatMessage("reply", ChatRole.Assistant, listOf(ChatMessagePart.Text(content)), createdAt = 1L)
            val source = CachedContent(listOf(message), emptyMap(), message.id.takeIf { streaming })
            val page = rememberPreparedChatContent(cache, null, session, source, inputs, saved = null,
                generating = streaming, cold = false, loading = false, active = true, hasOlder = false, newerCount = 0)
            if (page != null) {
                SideEffect { preparedArtifact = page.bodies[message.id]?.artifacts?.get(0) }
                CompositionLocalProvider(LocalPreparedMarkdownWindow provides page.bodies, LocalFinishingReplies provides page.finishingReplies) {
                    MessageList(messages = page.messages, generating = streaming, versions = emptyMap(),
                        onRegenerate = {}, onSwipeVersion = { _, _ -> }, onDelete = {}, onEdit = { _, _ -> },
                        sessionId = session, config = MessageDisplayConfig(latexEnabled = false, avatarSurge = false),
                        readOnly = true)
                }
            }
        }
        awaitText(content)
        val final = "**complete tail on a cold disk**"
        compose.runOnIdle { content = final }
        awaitText("complete tail on a cold disk")
        val before = parsesOf(final)
        assertEquals(1, before)
        val shown = PresentedStreamArtifact.forFinal("reply", 0, final, false)
        assertNotNull(shown)
        assertNull(MarkdownParseCache.get(final, false))
        assertNull(PresentedStreamArtifact.forFinal("reply", 0, "opening", false))
        assertNull(PresentedStreamArtifact.forFinal("reply", 0, final, true))
        assertNull(PresentedStreamArtifact.forFinal("reply", 1, final, false))
        assertNull(PresentedStreamArtifact.forFinal("other", 0, final, false))
        compose.runOnIdle { streaming = false }
        val key = FinalMarkdownKey.of(session, "reply", 0, false, final)
        compose.waitUntil(10_000) { compose.runOnIdle { preparedArtifact != null } }
        compose.waitUntil(10_000) { disk.contains(key) }
        assertSame(shown, preparedArtifact)
        assertSame(preparedArtifact, MarkdownParseCache.get(final, false))
        assertNull(PresentedStreamArtifact.forFinal("reply", 0, final, false))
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
        assertEquals("replacement", MarkdownParseCache.get(content, false)!!.document.select("strong").single().text())
        repeat(600) { assertNull(MarkdownParseCache.get("old message update $it", false)) }
    }

    @Test fun latexSwitchAtSettlementUsesTheNewCacheKey() {
        content = "inline \$x\$"
        mount()
        awaitText(content)
        compose.runOnIdle { latex = true; streaming = false }
        compose.waitForIdle()
        assertEquals(listOf("x"), MarkdownParseCache.get(content, true)!!.formulas)
        assertNull(MarkdownParseCache.get(content, false))
    }
}
