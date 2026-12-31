package com.mine.mio.feature.chat.pipeline

import com.mine.mio.core.contentui.cache.FinalMarkdownDiskStore
import com.mine.mio.core.contentui.render.MarkdownParseCache
import com.mine.mio.core.contentui.render.prepareStreamingMarkdownArtifact
import com.mine.mio.core.model.ChatMessage
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.ChatRole
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ChatPresentationPipelineHardeningTest {

    private fun withTempPipelineDir(block: suspend (File, CoroutineScope) -> Unit) = runBlocking {
        DisplayRegexPartCache.clearForTest()
        MarkdownParseCache.clearForTest()
        val tempDir = File(System.getProperty("java.io.tmpdir"), "mio-pipe-harden-${System.nanoTime()}").apply { mkdirs() }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            block(tempDir, scope)
        } finally {
            scope.cancel()
            DisplayRegexPartCache.clearForTest()
            MarkdownParseCache.clearForTest()
            tempDir.deleteRecursively()
        }
    }

    private fun requestOf(
        sessionId: String,
        messages: List<ChatMessage>,
        liveReplyId: String? = null,
        markdown: Boolean = true,
        loading: Boolean = false,
    ) = PresentationRequest(
        sessionId = sessionId,
        content = CachedContent(messages, emptyMap(), liveReplyId = liveReplyId),
        inputs = MarkdownDisplayInputs(latex = false, skin = null, macro = null, markdown = markdown),
        saved = null,
        generating = liveReplyId != null,
        cold = false,
        loading = loading,
        hasOlder = false,
        newerCount = 0,
    )

    @Test
    fun staleSettledWorkerFinishingLateCannotOverwriteNewerStateAfterMarkdownToggleOff() = withTempPipelineDir { _, scope ->
        val workerStarted = CountDownLatch(1)
        val releaseWorker = CountDownLatch(1)
        val pipeline = ChatPresentationPipeline(
            scope = scope,
            cache = null,
            hasUnpreparedContent = { it.id == "m-old" },
            preheatContent = { msg ->
                if (msg.id == "m-old") {
                    workerStarted.countDown()
                    releaseWorker.await(5, TimeUnit.SECONDS)
                }
            },
        )
        val oldMsg = ChatMessage("m-old", ChatRole.Assistant, listOf(ChatMessagePart.Text("old **md**")))
        val newMsg = ChatMessage("m-new", ChatRole.Assistant, listOf(ChatMessagePart.Text("new plain")))

        // 启动定稿 worker，并在其阻塞期间切至无需定稿管道的新直通页
        pipeline.submit(requestOf("s-stale", listOf(oldMsg), markdown = false))
        assertTrue(workerStarted.await(5, TimeUnit.SECONDS))

        val direct = pipeline.submit(requestOf("s-stale", listOf(newMsg), markdown = false))
        assertEquals(listOf("m-new"), direct?.messages?.map(ChatMessage::id))

        // 放行旧 worker 让其执行完并调用 commitSettled，必须被 settledGeneration / signature 守卫拦截
        releaseWorker.countDown()
        withTimeout(5_000) {
            scope.coroutineContext[Job]!!.children.toList().forEach { it.join() }
        }
        val after = pipeline.current("s-stale")
        assertNotNull(after)
        assertEquals(listOf("m-new"), after!!.messages.map(ChatMessage::id))
    }

    @Test
    fun transientSettledWorkerExceptionPublishesFallbackAndRetriesCleanly() = withTempPipelineDir { dir, scope ->
        var attempts = 0
        val cache = FinalMarkdownCache(FinalMarkdownDiskStore(dir))
        val pipeline = ChatPresentationPipeline(
            scope = scope,
            cache = cache,
            hasUnpreparedContent = { true },
            preheatContent = {
                attempts++
                if (attempts == 1) throw IllegalStateException("transient cache failure")
            },
        )
        val msg = ChatMessage("h1", ChatRole.Assistant, listOf(ChatMessagePart.Text("**hello**")))
        val req = requestOf("s-err", listOf(msg), markdown = true)

        pipeline.submit(req)
        // 首次失败不得永久卡在 slot.settled == null 空白屏，必须发布兜底页并清空 lastSettledSignature
        val fallback = withTimeout(5_000) {
            pipeline.pages.first { it["s-err"]?.messages?.map(ChatMessage::id) == listOf("h1") }.getValue("s-err")
        }
        assertEquals(1, attempts)
        assertNull(fallback.bodies["h1"]?.artifact(0, "**hello**", false))

        // 再次提交相同请求必须重试成功并产出完整 MarkdownArtifact
        pipeline.submit(req)
        val recovered = withTimeout(5_000) {
            pipeline.pages.first { map ->
                map["s-err"]?.bodies?.get("h1")?.artifact(0, "**hello**", false) != null
            }.getValue("s-err")
        }
        assertEquals(2, attempts)
        assertNotNull(recovered.bodies.getValue("h1").artifact(0, "**hello**", false))
    }

    @Test
    fun exceptionInsideTailJobFallsBackToRawShownAndKeepsStreamingLoopAlive() = withTempPipelineDir { dir, scope ->
        var failOnce = true
        val cache = FinalMarkdownCache(FinalMarkdownDiskStore(dir))
        val pipeline = ChatPresentationPipeline(
            scope = scope,
            cache = cache,
            compileStreamingMarkdown = { docKey, text, latex, epoch ->
                if (failOnce) {
                    failOnce = false
                    throw IllegalStateException("malformed streaming markdown")
                }
                prepareStreamingMarkdownArtifact(docKey, text, latex, epoch)
            },
        )
        val u1 = ChatMessage("u1", ChatRole.User, listOf(ChatMessagePart.Text("hi")))
        pipeline.submit(requestOf("s-tail", listOf(u1)))
        withTimeout(5_000) {
            pipeline.pages.first { it["s-tail"]?.messages?.map(ChatMessage::id) == listOf("u1") }
        }

        // 第 1 帧抛错：不得杀死 tailJob，且必须回退直出原文防流式冻结
        val live1 = ChatMessage("live-1", ChatRole.Assistant, listOf(ChatMessagePart.Text("Frame 1 **md**")))
        pipeline.submit(requestOf("s-tail", listOf(u1, live1), liveReplyId = "live-1"))
        val fallbackPage = withTimeout(5_000) {
            pipeline.pages.first { it["s-tail"]?.messages?.lastOrNull()?.id == "live-1" }.getValue("s-tail")
        }
        assertEquals("Frame 1 **md**", (fallbackPage.messages.last().parts.single() as ChatMessagePart.Text).content)

        // 第 2 帧继续到达：存活的 tailJob 正常编译并发布成品 MarkdownArtifact
        val live2 = live1.copy(parts = listOf(ChatMessagePart.Text("Frame 1 **md** + Frame 2")))
        pipeline.submit(requestOf("s-tail", listOf(u1, live2), liveReplyId = "live-1"))
        val compiledPage = withTimeout(5_000) {
            pipeline.pages.first { map ->
                map["s-tail"]?.bodies?.get("live-1")?.artifact(0, "Frame 1 **md** + Frame 2", false) != null
            }.getValue("s-tail")
        }
        assertNotNull(compiledPage.bodies.getValue("live-1").artifact(0, "Frame 1 **md** + Frame 2", false))
    }

    @Test
    fun streamEpochsArePrunedWhenMessagesLeaveVisibleIds() = withTempPipelineDir { dir, scope ->
        val cache = FinalMarkdownCache(FinalMarkdownDiskStore(dir))
        val pipeline = ChatPresentationPipeline(scope = scope, cache = cache)
        val u1 = ChatMessage("u1", ChatRole.User, listOf(ChatMessagePart.Text("q1")))
        val live1 = ChatMessage("live-1", ChatRole.Assistant, listOf(ChatMessagePart.Text("Answer 1")))

        pipeline.submit(requestOf("s-prune", listOf(u1)))
        withTimeout(5_000) {
            pipeline.pages.first { it["s-prune"]?.messages?.map(ChatMessage::id) == listOf("u1") }
        }
        pipeline.submit(requestOf("s-prune", listOf(u1, live1), liveReplyId = "live-1"))
        withTimeout(5_000) {
            pipeline.pages.first { it["s-prune"]?.bodies?.get("live-1")?.artifact(0, "Answer 1", false) != null }
        }
        assertEquals(1, pipeline.streamEpochCountForTest("s-prune"))

        // 换到不含 live-1 的新窗口：live-1 的 streamEpochs 必须被裁剪，仅保留新可见的 live-2
        val u2 = ChatMessage("u2", ChatRole.User, listOf(ChatMessagePart.Text("q2")))
        val live2 = ChatMessage("live-2", ChatRole.Assistant, listOf(ChatMessagePart.Text("Answer 2")))
        pipeline.submit(requestOf("s-prune", listOf(u2, live2), liveReplyId = "live-2"))
        withTimeout(5_000) {
            pipeline.pages.first { it["s-prune"]?.bodies?.get("live-2")?.artifact(0, "Answer 2", false) != null }
        }
        assertEquals(1, pipeline.streamEpochCountForTest("s-prune"))

        // live-2 离开可见集后 streamEpochs 彻底归零
        val u3 = ChatMessage("u3", ChatRole.User, listOf(ChatMessagePart.Text("q3")))
        pipeline.submit(requestOf("s-prune", listOf(u3)))
        withTimeout(5_000) {
            pipeline.pages.first { it["s-prune"]?.messages?.map(ChatMessage::id) == listOf("u3") }
        }
        assertEquals(0, pipeline.streamEpochCountForTest("s-prune"))
    }

    @Test
    fun trimSlotsEvictionUpdatesPagesImmediatelyEvenOnEarlyNullReturn() = withTempPipelineDir { dir, scope ->
        val cache = FinalMarkdownCache(FinalMarkdownDiskStore(dir))
        val pipeline = ChatPresentationPipeline(scope = scope, cache = cache, maxSessions = 2)
        val m1 = ChatMessage("m1", ChatRole.User, listOf(ChatMessagePart.Text("1")))
        val m2 = ChatMessage("m2", ChatRole.User, listOf(ChatMessagePart.Text("2")))
        val m3 = ChatMessage("m3", ChatRole.User, listOf(ChatMessagePart.Text("3")))

        // 先占满 2 槽
        assertNotNull(pipeline.submit(requestOf("s1", listOf(m1), markdown = false)))
        assertNotNull(pipeline.submit(requestOf("s2", listOf(m2), markdown = false)))
        assertEquals(setOf("s1", "s2"), pipeline.pages.value.keys)

        // 提交第 3 槽且处于 loading=true（slot.settled == null 提前返回 null）：被逐出的 s1 必须立刻从 _pages 移除
        val early = pipeline.submit(requestOf("s3", listOf(m3), markdown = true, loading = true))
        assertNull(early)
        assertFalse("s1" in pipeline.pages.value, "被 LRU 逐出的槽位不得残留在 _pages 中")
        assertTrue("s2" in pipeline.pages.value)
    }
}
