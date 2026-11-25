package com.mine.mio.feature.chat.message.parts.richtext

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import com.mine.mio.feature.chat.message.DisplayRegexPartCache
import com.mine.mio.feature.chat.message.document.ChatDocument
import com.mine.mio.feature.chat.message.document.ChatDocumentCompiler
import com.mine.mio.feature.chat.message.document.CompletionMode
import com.mine.mio.feature.chat.message.document.DisplayOptions
import com.mine.mio.feature.chat.message.document.DocumentBlock
import com.mine.mio.feature.chat.message.document.DocumentId
import com.mine.mio.feature.chat.message.document.InlineNode
import com.mine.mio.feature.chat.message.document.PartKey
import com.mine.mio.feature.chat.message.document.SourceStamp
import com.mine.mio.feature.chat.message.document.documentSelectionText
import com.mine.mio.feature.chat.message.parts.LocalBodyStreaming
import com.mine.mio.feature.chat.message.parts.LocalFinishingReply
import com.mine.mio.feature.chat.message.presentation.ChatPresentationProjector
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.concurrent.ConcurrentLinkedQueue
import kotlin.coroutines.CoroutineContext

// AST-first MarkdownText 流式组合回归：
// 1) 流式中间稿绝不写入共享稳定 LRU 缓存，终态收敛后才入共享缓存；
// 2) 晚到链接定义在终态规范编译中正确解析；
// 3) 突发 600 次更新后切换消息 ID，旧稿不污染缓存、新消息终稿正确呈现；
// 4) 终态切换 latex 开关命中对应 DisplayOptions 缓存键。
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class StreamingMarkdownCompositionTest {
    @get:Rule val compose = createComposeRule()
    private val projector = ChatPresentationProjector()
    private var content by mutableStateOf("opening")
    private var streaming by mutableStateOf(true)
    private var finishing by mutableStateOf(false)
    private var latex by mutableStateOf(false)
    private var messageId by mutableStateOf(0)

    @Before fun reset() {
        clearCaches()
    }

    @After fun clearCaches() {
        projector.clearForTest()
        ChatPresentationProjector.Shared.clearForTest()
        DisplayRegexPartCache.clearForTest()
    }

    private fun mount() {
        compose.setContent {
            key(messageId) {
                CompositionLocalProvider(
                    LocalChatProjector provides projector,
                    LocalBodyStreaming provides streaming,
                    LocalFinishingReply provides finishing,
                ) {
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

    @Test fun distinctStreamUpdatesStayOutOfStableCacheUntilTerminalSettlement() {
        val opts = DisplayOptions(markdownEnabled = true, latexEnabled = false, htmlEnabled = false)
        mount()
        awaitText(content)
        var accumulated = content
        repeat(48) { index ->
            accumulated += " w$index"
            compose.runOnIdle { content = accumulated }
            awaitText(accumulated)
            assertNull("流式中间稿 #$index 不得污染共享稳定缓存", projector.getCached(accumulated, opts))
        }
        compose.runOnIdle { finishing = false; streaming = false }
        compose.waitForIdle()
        compose.waitUntil(10_000) { projector.getCached(accumulated, opts) != null }
        val finalDoc = projector.getCached(accumulated, opts)
        assertNotNull(finalDoc)
        assertEquals(accumulated, finalDoc!!.s1Source)
    }

    @Test fun aDifferentFinalBodyReparsesWithItsLinkDefinition() {
        val opts = DisplayOptions(markdownEnabled = true, latexEnabled = false, htmlEnabled = false)
        mount()
        awaitText(content)
        val draft = "A [reference][target]"
        compose.runOnIdle { content = draft }
        awaitText(draft)
        val final = "$draft\n\n[target]: https://example.org/docs"
        compose.runOnIdle { finishing = true; content = final }
        awaitText("A reference")
        compose.runOnIdle { finishing = false; streaming = false }
        compose.waitUntil(10_000) { projector.getCached(final, opts) != null }
        val doc = projector.getCached(final, opts)!!
        val p0 = doc.blocks.first() as DocumentBlock.Paragraph
        val link = p0.inlines.filterIsInstance<InlineNode.Link>().single()
        assertEquals("https://example.org/docs", link.href)
        assertNull(projector.getCached(draft, opts))
    }

    @Test fun lateBurstAndRemountKeepTheNewMessagesFinalText() {
        val opts = DisplayOptions(markdownEnabled = true, latexEnabled = false, htmlEnabled = false)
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
        compose.waitUntil(10_000) { projector.getCached(content, opts) != null }
        val p0 = projector.getCached(content, opts)!!.blocks.first() as DocumentBlock.Paragraph
        assertEquals(1, p0.inlines.filterIsInstance<InlineNode.Strong>().size)
        repeat(600) { assertNull(projector.getCached("old message update $it", opts)) }
    }

    @Test fun latexSwitchAtSettlementUsesTheNewCacheKey() {
        val optsOff = DisplayOptions(markdownEnabled = true, latexEnabled = false, htmlEnabled = false)
        val optsOn = DisplayOptions(markdownEnabled = true, latexEnabled = true, htmlEnabled = false)
        content = "inline \$x\$"
        mount()
        awaitText(content)
        compose.runOnIdle { latex = true; streaming = false }
        compose.waitForIdle()
        compose.waitUntil(10_000) { projector.getCached(content, optsOn) != null }
        assertEquals(listOf("x"), projector.getCached(content, optsOn)!!.formulas)
        assertNull(projector.getCached(content, optsOff))
    }

    @Test fun s01CachedTerminalThenColdAppendRetainsPreviousDocument() {
        val pending = ConcurrentLinkedQueue<Runnable>()
        var blocked = false
        val gated = object : CoroutineDispatcher() {
            override fun isDispatchNeeded(context: CoroutineContext) = blocked
            override fun dispatch(context: CoroutineContext, block: Runnable) { pending.add(block) }
        }
        val gatedProjector = ChatPresentationProjector(dispatcher = gated)
        val opts = DisplayOptions(latexEnabled = false, htmlEnabled = false)
        val original = "# Existing heading"
        runBlocking { gatedProjector.prepareDocument(DocumentId("", "m", PartKey.Body(0)), original, opts) }
        blocked = true
        var text by mutableStateOf(original)
        var isStreaming by mutableStateOf(false)
        var displayed: ChatDocument? = null
        try {
            compose.setContent {
                CompositionLocalProvider(LocalChatProjector provides gatedProjector) {
                    val doc = rememberProjectedDocument(text, false, false, isStreaming, "m", 0)
                    SideEffect { displayed = doc }
                }
            }
            compose.runOnIdle { assertEquals(original, displayed?.s1Source) }
            compose.runOnIdle { text = "$original\n\nCompiling suffix"; isStreaming = true }
            compose.waitForIdle()
            compose.runOnIdle {
                assertNotNull("热缓存转新追加期间必须保留上一份合法文档", displayed)
                assertEquals(original, displayed?.s1Source)
            }
        } finally {
            blocked = false
            while (true) (pending.poll() ?: break).run()
            compose.waitForIdle()
        }
    }

    @Test fun s02TerminalCacheDoesNotRelabelAsStreamingRepairSemantics() {
        val syncProjector = ChatPresentationProjector(dispatcher = Dispatchers.Unconfined)
        val opts = DisplayOptions(latexEnabled = false, htmlEnabled = false)
        val src = "visible <span"
        val id = DocumentId("", "repair-m", PartKey.Body(0))
        runBlocking { syncProjector.prepareDocument(id, src, opts) }
        val expected = ChatDocumentCompiler.compileCold(id, SourceStamp(1, 1, CompletionMode.STREAMING_REPAIR), opts, src)
        var displayed: ChatDocument? = null
        compose.setContent {
            CompositionLocalProvider(LocalChatProjector provides syncProjector) {
                val doc = rememberProjectedDocument(src, false, false, streaming = true, messageId = id.messageId, partOrdinal = 0)
                SideEffect { displayed = doc }
            }
        }
        compose.waitForIdle()
        compose.runOnIdle {
            assertEquals(CompletionMode.STREAMING_REPAIR, displayed?.stamp?.completionMode)
            assertEquals(documentSelectionText(expected), displayed?.let(::documentSelectionText))
        }
    }

    @Test fun f4DifferentCachedSourceInSameAppendChainAdvancesSourceRevision() {
        val syncProjector = ChatPresentationProjector(dispatcher = Dispatchers.Unconfined)
        val opts = DisplayOptions(latexEnabled = false, htmlEnabled = false)
        val id = DocumentId("", "cached-rev", PartKey.Body(0))
        runBlocking {
            syncProjector.prepareDocument(id, "alpha", opts)
            syncProjector.prepareDocument(id, "alpha beta", opts)
        }
        var text by mutableStateOf("alpha")
        var displayed: ChatDocument? = null
        compose.setContent {
            CompositionLocalProvider(LocalChatProjector provides syncProjector) {
                val doc = rememberProjectedDocument(text, false, false, false, id.messageId, 0)
                SideEffect { displayed = doc }
            }
        }
        compose.waitForIdle()
        val firstStamp = compose.runOnIdle { checkNotNull(displayed).stamp }
        compose.runOnIdle { text = "alpha beta" }
        compose.waitForIdle()
        compose.runOnIdle {
            val secondStamp = checkNotNull(displayed).stamp
            assertEquals(firstStamp.chainEpoch, secondStamp.chainEpoch)
            assertEquals("alpha beta", displayed?.s1Source)
            org.junit.Assert.assertTrue(secondStamp.revision > firstStamp.revision)
        }
    }
}
