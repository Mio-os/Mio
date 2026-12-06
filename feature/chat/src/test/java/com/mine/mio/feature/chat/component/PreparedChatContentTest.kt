package com.mine.mio.feature.chat.component

import com.mine.mio.feature.chat.pipeline.*

import com.mine.mio.core.model.ChatMessage
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.ChatRole
import com.mine.mio.core.model.RegexPlacement
import com.mine.mio.core.model.RegexScript
import com.mine.mio.feature.chat.pipeline.DisplaySkinSnapshotStore
import com.mine.mio.feature.chat.pipeline.displaySkinHandle
import com.mine.mio.core.contentui.document.DocumentBlock
import com.mine.mio.core.contentui.document.InlineNode
import com.mine.mio.core.contentui.cache.FinalMarkdownDiskStore
import com.mine.mio.core.contentui.render.MarkdownArtifact
import com.mine.mio.core.contentui.render.MarkdownParseCache
import com.mine.mio.feature.chat.pipeline.DisplayRegexPartCache
import com.mine.mio.feature.chat.pipeline.FinalMarkdownCache
import com.mine.mio.feature.chat.pipeline.MarkdownDisplayInputs
import com.mine.mio.feature.chat.pipeline.PreparedMessage
import com.mine.mio.feature.chat.pipeline.cachedPreparedMessage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class PreparedChatContentTest {
    @get:Rule val temp = TemporaryFolder()
    private val user = ChatMessage("user", ChatRole.User, listOf(ChatMessagePart.Text("Continue")))
    private val page = PreparedChatContent(listOf(user), emptyMap(), emptyMap(), hasOlder = false, newerCount = 0)
    private val live = ChatMessage("reply", ChatRole.Assistant, listOf(ChatMessagePart.Text("**long**\n\n".repeat(225))))
    private val finished = live.copy(parts = listOf(ChatMessagePart.Text(live.parts.text() + "Tail")), createdAt = 1L)

    @Test
    fun visibleStreamingReplyPassesThroughLatestContentWithoutFreezing() {
        val streamingContent = CachedContent(listOf(user, live), emptyMap(), live.id)
        val streaming = page.withPresentedTail(streamingContent, live.id, livePresentedIds = emptySet())
        assertSame(live, streaming.messages.last())

        // 即便 generating 已结束但 liveReplyId 仍在，刷出的最新内容直接直通，绝不冻结旧快照
        val flushed = live.copy(parts = listOf(ChatMessagePart.Text(live.parts.text() + "Flush")))
        val flushedContent = CachedContent(listOf(user, flushed), emptyMap(), live.id)
        val afterFlush = page.withPresentedTail(flushedContent, live.id, livePresentedIds = setOf(live.id))
        assertSame(flushed, afterFlush.messages.last())

        // 原位升格为终态后（liveReplyId=null），已在前台展示过的回复立即直通最新终态内容，不等 FinalMarkdownCache
        val completedContent = CachedContent(listOf(user, finished), emptyMap())
        val promoted = page.withPresentedTail(completedContent, null, livePresentedIds = setOf(live.id))
        assertEquals(streaming.messages.map(ChatMessage::id), promoted.messages.map(ChatMessage::id))
        assertSame(finished, promoted.messages.last())
        assertTrue(promoted.messages.last().parts.text().length > 1_024)

        val artifact = MarkdownArtifact(emptyList(), listOf(DocumentBlock.Paragraph("p0", listOf(InlineNode.Text("Tail")))))
        val body = PreparedMessage(finished, finished.parts, mapOf(0 to artifact), 0, MarkdownDisplayInputs(false, null, null))
        val committed = page.copy(messages = completedContent.messages, bodies = mapOf(live.id to body))
            .withPresentedTail(completedContent, null, livePresentedIds = setOf(live.id))
        assertEquals(promoted.messages.map(ChatMessage::id), committed.messages.map(ChatMessage::id))
        assertSame(finished, committed.messages.last())
        assertSame(artifact, committed.bodies.getValue(live.id).artifacts.getValue(0))
    }

    @Test
    fun unseenHistoryStillWaitsAndRemovedRepliesAreNotReinserted() {
        val unseen = CachedContent(listOf(user, finished), emptyMap())
        assertSame(page, page.withPresentedTail(unseen, null, livePresentedIds = emptySet()))
        val removed = CachedContent(listOf(user), emptyMap())
        assertSame(page, page.withPresentedTail(removed, null, livePresentedIds = setOf(live.id)))
    }

    @Test
    fun displaySkinHandleAndRenderKeyMatchAcrossFreshInstances() {
        val store = DisplaySkinSnapshotStore(temp.newFolder())
        val emptyA = displaySkinHandle(emptyList(), "s1", store)
        val emptyB = displaySkinHandle(emptyList(), "s1", store)
        assertEquals(emptyA, emptyB)
        assertTrue(
            MarkdownDisplayInputs(false, emptyA, null, "m1")
                .sameRenderKey(MarkdownDisplayInputs(false, emptyB, null, "m2")),
        )
        assertFalse(
            MarkdownDisplayInputs(false, emptyA, null, "m1")
                .sameRenderKey(MarkdownDisplayInputs(true, emptyB, null, "m1")),
        )
        val script = RegexScript("r1", "r1", findRegex = "/a/g", replaceString = "b", placement = listOf(RegexPlacement.AI_OUTPUT))
        val skinA = displaySkinHandle(listOf(script), "s1", store)
        val skinB = displaySkinHandle(listOf(script), "s1", store)
        assertEquals(skinA, skinB)
        assertTrue(
            MarkdownDisplayInputs(false, skinA, null, "same")
                .sameRenderKey(MarkdownDisplayInputs(false, skinB, null, "same")),
        )
        assertFalse(
            MarkdownDisplayInputs(false, skinA, null, "m1")
                .sameRenderKey(MarkdownDisplayInputs(false, skinB, null, "m2")),
        )
        assertFalse(
            MarkdownDisplayInputs(false, skinA, null, "same", markdown = true)
                .sameRenderKey(MarkdownDisplayInputs(false, skinB, null, "same", markdown = false)),
        )
    }

    @Test
    fun prepareMessageSkinsThinkingAndBodyAndHonorsPlainTextMode() = runBlocking {
        DisplayRegexPartCache.clearForTest()
        MarkdownParseCache.clearForTest()
        try {
            val store = DisplaySkinSnapshotStore(temp.newFolder())
            val script = RegexScript(
                id = "r-depth",
                name = "r-depth",
                findRegex = "/secret/g",
                replaceString = "revealed",
                placement = listOf(RegexPlacement.AI_OUTPUT, RegexPlacement.REASONING),
                minDepth = 2,
            )
            val skin = displaySkinHandle(listOf(script), "s-deep", store)
            val cache = FinalMarkdownCache(FinalMarkdownDiskStore(temp.newFolder()))
            val msg = ChatMessage(
                id = "m-deep",
                role = ChatRole.Assistant,
                parts = listOf(
                    ChatMessagePart.Thinking("secret thought", createdAt = 1L, finishedAt = 2L),
                    ChatMessagePart.Text("secret **body**"),
                ),
            )

            // 纯文本模式（markdown = false）：思考与正文都在加工车间统一换肤，但跳过 Markdown AST 编译。
            val plainInputs = MarkdownDisplayInputs(latex = false, skin = skin, macro = null, markdown = false)
            val plainPrepared = cache.prepare("s-deep", msg, depth = 5, inputs = plainInputs)
            assertEquals("revealed thought", (plainPrepared.parts[0] as ChatMessagePart.Thinking).content)
            assertEquals("revealed **body**", (plainPrepared.parts[1] as ChatMessagePart.Text).content)
            assertTrue(plainPrepared.artifacts.isEmpty())
            assertEquals(null, MarkdownParseCache.get("revealed **body**", false))

            // 同等价深度区间（minDepth = 2 ⇒ depth 5 与 depth 9 共用规范深度 2）：内存缓存重建必命中。
            val cachedPlain = cachedPreparedMessage(msg, depth = 9, inputs = plainInputs)
            assertTrue(cachedPlain != null)
            assertEquals("revealed thought", (cachedPlain!!.parts[0] as ChatMessagePart.Thinking).content)
            assertEquals("revealed **body**", (cachedPlain.parts[1] as ChatMessagePart.Text).content)

            // Markdown 模式（markdown = true）：正文与思考同源换肤，同时产出正文 AST 成品（思考仍按需懒编）。
            val mdInputs = MarkdownDisplayInputs(latex = false, skin = skin, macro = null, markdown = true)
            val mdPrepared = cache.prepare("s-deep", msg, depth = 5, inputs = mdInputs)
            assertEquals("revealed thought", (mdPrepared.parts[0] as ChatMessagePart.Thinking).content)
            assertEquals("revealed **body**", (mdPrepared.parts[1] as ChatMessagePart.Text).content)
            assertTrue(mdPrepared.artifact(1, "revealed **body**", latex = false) != null)
            assertEquals(null, mdPrepared.artifacts[0])
        } finally {
            DisplayRegexPartCache.clearForTest()
            MarkdownParseCache.clearForTest()
        }
    }

    @Test
    fun pureKotlinPipelinePreparesSettledAndStreamingTailWithoutCompose() = runBlocking {
        DisplayRegexPartCache.clearForTest()
        MarkdownParseCache.clearForTest()
        val pipelineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val store = DisplaySkinSnapshotStore(temp.newFolder())
            val script = RegexScript(
                id = "r-live",
                name = "r-live",
                findRegex = "/raw/g",
                replaceString = "styled",
                placement = listOf(RegexPlacement.AI_OUTPUT, RegexPlacement.REASONING),
            )
            val skin = displaySkinHandle(listOf(script), "s-pipe", store)
            val cache = FinalMarkdownCache(FinalMarkdownDiskStore(temp.newFolder()))
            val pipeline = ChatPresentationPipeline(scope = pipelineScope, cache = cache)
            val inputs = MarkdownDisplayInputs(latex = false, skin = skin, macro = null, markdown = true)
            val hist = ChatMessage("h1", ChatRole.Assistant, listOf(ChatMessagePart.Text("raw **history**")))
            val liveMsg = ChatMessage(
                "live-1",
                ChatRole.Assistant,
                listOf(
                    ChatMessagePart.Thinking("raw thought", createdAt = 1L),
                    ChatMessagePart.Text("raw **live**"),
                ),
            )
            pipeline.submit(
                PresentationRequest(
                    sessionId = "s-pipe",
                    content = CachedContent(listOf(hist, liveMsg), emptyMap(), liveReplyId = liveMsg.id),
                    inputs = inputs,
                    saved = null,
                    generating = true,
                    cold = false,
                    loading = false,
                    hasOlder = false,
                    newerCount = 0,
                ),
            )
            val ready = withTimeout(5_000) {
                pipeline.pages.first { map ->
                    val page = map["s-pipe"] ?: return@first false
                    val h = page.bodies["h1"]
                    val l = page.bodies["live-1"]
                    h?.artifact(0, "styled **history**", false) != null &&
                        (l?.parts?.getOrNull(0) as? ChatMessagePart.Thinking)?.content == "styled thought" &&
                        l.artifact(1, "styled **live**", false) != null
                }.getValue("s-pipe")
            }
            assertEquals("styled **history**", (ready.bodies.getValue("h1").parts[0] as ChatMessagePart.Text).content)
            assertEquals("styled **live**", (ready.bodies.getValue("live-1").parts[1] as ChatMessagePart.Text).content)
            // 定稿历史进 MarkdownParseCache，在飞流式草稿绝不污染 MarkdownParseCache。
            assertTrue(MarkdownParseCache.get("styled **history**", false) != null)
            assertEquals(null, MarkdownParseCache.get("styled **live**", false))
        } finally {
            pipelineScope.cancel()
            DisplayRegexPartCache.clearForTest()
            MarkdownParseCache.clearForTest()
        }
    }

    @Test
    fun streamingSubmitDefersStaleArtifactAndPublishesOnceCompiled() = runBlocking {
        DisplayRegexPartCache.clearForTest()
        MarkdownParseCache.clearForTest()
        val pipelineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val cache = FinalMarkdownCache(FinalMarkdownDiskStore(temp.newFolder()))
            val pipeline = ChatPresentationPipeline(scope = pipelineScope, cache = cache)
            val inputs = MarkdownDisplayInputs(latex = false, skin = null, macro = null, markdown = true)
            val u1 = ChatMessage("u1", ChatRole.User, listOf(ChatMessagePart.Text("hi")))
            pipeline.submit(
                PresentationRequest(
                    sessionId = "s-single",
                    content = CachedContent(listOf(u1), emptyMap(), liveReplyId = null),
                    inputs = inputs,
                    saved = null,
                    generating = false,
                    cold = false,
                    loading = false,
                    hasOlder = false,
                    newerCount = 0,
                ),
            )
            withTimeout(5_000) {
                pipeline.pages.first { it["s-single"]?.messages?.map(ChatMessage::id) == listOf("u1") }
            }

            // 首字到达：等待后台编出 MarkdownArtifact 后一次发布，绝不发出 preparedArtifact == null 引发二次解析闪烁。
            val live1 = ChatMessage("live-1", ChatRole.Assistant, listOf(ChatMessagePart.Text("Hello **world**")))
            val sync1 = pipeline.submit(
                PresentationRequest(
                    sessionId = "s-single",
                    content = CachedContent(listOf(u1, live1), emptyMap(), liveReplyId = live1.id),
                    inputs = inputs,
                    saved = null,
                    generating = true,
                    cold = false,
                    loading = false,
                    hasOlder = false,
                    newerCount = 0,
                ),
            )
            assertEquals(listOf("u1"), sync1?.messages?.map(ChatMessage::id))
            val published1 = withTimeout(5_000) {
                pipeline.pages.first { it["s-single"]?.messages?.lastOrNull()?.id == live1.id }.getValue("s-single")
            }
            assertTrue(published1.bodies.getValue(live1.id).artifact(0, "Hello **world**", false) != null)

            // 续字到达：绝不先发「新字 + 旧成品」双推重组，直到新成品编好后一次性发布。
            val live2 = live1.copy(parts = listOf(ChatMessagePart.Text("Hello **world** and more")))
            val sync2 = pipeline.submit(
                PresentationRequest(
                    sessionId = "s-single",
                    content = CachedContent(listOf(u1, live2), emptyMap(), liveReplyId = live2.id),
                    inputs = inputs,
                    saved = null,
                    generating = true,
                    cold = false,
                    loading = false,
                    hasOlder = false,
                    newerCount = 0,
                ),
            )
            assertEquals("Hello **world**", sync2?.messages?.last()?.parts?.text())
            val published2 = withTimeout(5_000) {
                pipeline.pages.first {
                    it["s-single"]?.messages?.lastOrNull()?.parts?.text() == "Hello **world** and more"
                }.getValue("s-single")
            }
            assertTrue(published2.bodies.getValue(live2.id).artifact(0, "Hello **world** and more", false) != null)
        } finally {
            pipelineScope.cancel()
            DisplayRegexPartCache.clearForTest()
            MarkdownParseCache.clearForTest()
        }
    }

    private fun List<ChatMessagePart>.text(): String = filterIsInstance<ChatMessagePart.Text>().single().content
}
