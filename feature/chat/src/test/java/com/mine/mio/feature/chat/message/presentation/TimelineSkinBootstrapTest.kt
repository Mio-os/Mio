package com.mine.mio.feature.chat.message.presentation

import com.mine.mio.core.model.ChatMessage
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.ChatRole
import com.mine.mio.core.model.RegexPlacement
import com.mine.mio.core.model.RegexScript
import com.mine.mio.feature.chat.component.HomeChatWindow
import com.mine.mio.feature.chat.component.PreparedChatContent
import com.mine.mio.feature.chat.message.DisplayRegexPartCache
import com.mine.mio.feature.chat.message.DisplaySkinSnapshotStore
import com.mine.mio.feature.chat.message.displaySkinHandle
import com.mine.mio.feature.chat.message.parts.richtext.FinalMarkdownCache
import com.mine.mio.feature.chat.message.parts.richtext.MarkdownDisplayInputs
import com.mine.mio.feature.chat.message.skinnedPartsIfCached
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

class TimelineSkinBootstrapTest {
    @TempDir lateinit var files: File
    @BeforeEach fun reset() { DisplayRegexPartCache.clearForTest(); ChatPresentationProjector.Shared.clearForTest() }

    @Test fun retainedHomePreparedProductSuppliesSkinAfterSharedCachesAreEvicted() = runBlocking {
        val raw = message("raw-body")
        val inputs = inputs()
        val prepared = FinalMarkdownCache().prepare("session", raw, 0, inputs)
        val window = HomeChatWindow.Window("session", PreparedChatContent(listOf(raw), emptyMap(),
            mapOf(raw.id to prepared), false, 0), true, inputs, null)
        DisplayRegexPartCache.clearForTest()
        ChatPresentationProjector.Shared.clearForTest()
        val seed = requireNotNull(bootstrapTimelineSkin(window, "session", listOf(raw), listOf(raw), 0, inputs))
        assertSame(prepared.parts, seed.messages.single().parts)
        assertSame(prepared.parts, seed.baseline.single().parts)
        assertEquals(listOf(raw), seed.rawMessages)
        assertEquals("painted-body", text(seed.messages.single()))
        assertTrue(skinnedPartsIfCached(raw.role, raw.parts, 0, inputs.skin!!.scriptsStamp,
            inputs.macroStamp).missing > 0, "Import must not synchronously rerun regex or populate another skin cache")
    }

    @Test fun actualHomeSnapshotCanSeedOnlyItsOwnRenderKeySessionAndSourceContinuation() = runBlocking {
        val raw = message("raw-before")
        val inputs = inputs()
        val prepared = FinalMarkdownCache().prepare("session", raw, 0, inputs)
        val shown = raw.copy(parts = prepared.parts)
        val window = HomeChatWindow.Window("session", PreparedChatContent(listOf(raw), emptyMap(), emptyMap(), false, 0), true, inputs, null)
        window.presentation = TimelineSnapshot(TimelinePresentation(messages = listOf(shown)), listOf(raw))
        val grown = message("raw-before appended")
        DisplayRegexPartCache.clearForTest()
        val seed = requireNotNull(bootstrapTimelineSkin(window, "session", listOf(grown), listOf(raw), 0, inputs))
        assertEquals(listOf(shown), seed.messages)
        assertEquals(listOf(raw), seed.rawMessages)
        assertEquals(listOf(shown), seed.baseline)
        assertNull(bootstrapTimelineSkin(window, "other-session", listOf(grown), listOf(raw), 0, inputs))
        assertNull(bootstrapTimelineSkin(window, "session", listOf(message("replacement")), listOf(raw), 0, inputs))
        val different = inputs.copy(skin = displaySkinHandle(listOf(script().copy(replaceString = "other")), null,
            DisplaySkinSnapshotStore(File(files, "other"))))
        assertNull(bootstrapTimelineSkin(window, "session", listOf(grown), listOf(raw), 0, different))
    }

    @Test fun exactExistingSkinCacheMaySeedTheRequestedSourceWithoutImportingAnotherSource() = runBlocking {
        val raw = message("raw-exact")
        val inputs = inputs()
        FinalMarkdownCache().prepare("session", raw, 0, inputs)
        val seed = requireNotNull(bootstrapTimelineSkin(null, "session", listOf(raw), emptyList(), 0, inputs))
        assertEquals("painted-exact", text(seed.messages.single()))
        assertNull(bootstrapTimelineSkin(null, "session", listOf(message("raw-uncached")), emptyList(), 0, inputs))
    }

    private fun inputs(): MarkdownDisplayInputs = MarkdownDisplayInputs(true,
        displaySkinHandle(listOf(script()), null, DisplaySkinSnapshotStore(File(files, "skin"))), null)
    private fun script() = RegexScript("skin-bootstrap", "skin-bootstrap", findRegex = "raw", replaceString = "painted",
        placement = listOf(RegexPlacement.AI_OUTPUT), markdownOnly = true)
    private fun message(text: String) = ChatMessage("message", ChatRole.Assistant, listOf(ChatMessagePart.Text(text)))
    private fun text(message: ChatMessage) = (message.parts.single() as ChatMessagePart.Text).content
}
