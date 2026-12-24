package com.mine.mio.feature.chat

import com.mine.mio.core.contentui.cache.FinalMarkdownDiskStore
import com.mine.mio.core.domain.ChatSelection
import com.mine.mio.core.domain.greeting.GreetingSeeder
import com.mine.mio.core.domain.repository.AssistantRepository
import com.mine.mio.core.domain.repository.MessageRepository
import com.mine.mio.core.domain.repository.ModelRepository
import com.mine.mio.core.domain.repository.SelectionStore
import com.mine.mio.core.domain.repository.SessionRepository
import com.mine.mio.core.domain.repository.SettingsRepository
import com.mine.mio.core.domain.session.SessionSendCommands
import com.mine.mio.core.model.ChatMessage
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.ChatRole
import com.mine.mio.core.model.SessionTimeline
import com.mine.mio.core.model.StartupSnapshot
import com.mine.mio.core.model.TimelineWindow
import com.mine.mio.core.model.TimelineWindowRequest
import com.mine.mio.feature.chat.pipeline.CHAT_TRIM_MEMORY_BACKGROUND
import com.mine.mio.feature.chat.pipeline.CHAT_TRIM_MEMORY_UI_HIDDEN
import com.mine.mio.feature.chat.pipeline.CachedContent
import com.mine.mio.feature.chat.pipeline.ChatPresentationPipeline
import com.mine.mio.feature.chat.pipeline.ChatScaffoldCaches
import com.mine.mio.feature.chat.pipeline.DisplaySkinSnapshotStore
import com.mine.mio.feature.chat.pipeline.FinalMarkdownCache
import com.mine.mio.feature.chat.pipeline.MarkdownDisplayInputs
import com.mine.mio.feature.chat.pipeline.PresentationRequest
import com.mine.mio.feature.chat.pipeline.PreparedChatContent
import com.mine.mio.feature.chat.pipeline.PreparedMessage
import com.mine.mio.feature.chat.pipeline.estimateCachedContentBytes
import com.mine.mio.feature.chat.pipeline.estimatePreparedChatContentDeltaBytes
import com.mine.mio.feature.chat.viewstate.SavedScrollRegistry
import java.io.File
import java.lang.reflect.Proxy
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ChatCacheBudgetAndSwrTest {

    private fun heavyMessage(id: String, chars: Int): ChatMessage = ChatMessage(
        id = id,
        role = ChatRole.Assistant,
        parts = listOf(ChatMessagePart.Text("x".repeat(chars))),
        createdAt = 1L,
    )

    @Test
    fun `LruMap 按字节预算驱逐旧项、同步回调 onEvict 并支持内存裁剪`() {
        val evicted = mutableListOf<String>()
        val map = LruMap<String, String>(
            maxEntries = 10,
            maxWeightBytes = 25L,
            weigh = { _, v -> v.length.toLong() },
            onEvict = { k, _ -> evicted += k },
        )
        map["a"] = "1234567890" // 10
        map["b"] = "1234567890" // 10 -> total 20
        map["c"] = "1234567890" // 10 -> total 30 > 25, evicts "a"
        assertEquals(listOf("a"), evicted)
        assertEquals(setOf("b", "c"), map.keys)
        assertEquals(20L, map.totalWeightBytes)

        // retainOnly 保留活跃键并同步回调 onEvict
        map.retainOnly("c")
        assertEquals(listOf("a", "b"), evicted)
        assertEquals(setOf("c"), map.keys)
        assertEquals(10L, map.totalWeightBytes)
    }

    @Test
    fun `ChatPresentationPipeline 与 ChatScaffoldCaches 遵循字节预算与 onTrimMemory`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            // 每条 4000 chars 约占 ~10KB（定稿含 3x 预处理估算约 25KB），预算 60KB 最多留 2 个重槽
            val pipeline = ChatPresentationPipeline(
                scope = scope,
                cache = null,
                maxSessions = 12,
                maxWeightBytes = 60_000L,
            )
            fun submitHeavy(sid: String) {
                val msg = heavyMessage("m-$sid", 4_000)
                pipeline.submit(
                    PresentationRequest(
                        sessionId = sid,
                        content = CachedContent(listOf(msg), emptyMap()),
                        inputs = MarkdownDisplayInputs(latex = false, skin = null, macro = null, markdown = false),
                        saved = null,
                        generating = false,
                        cold = false,
                        loading = false,
                        hasOlder = false,
                        newerCount = 0,
                    ),
                )
            }

            submitHeavy("s1")
            submitHeavy("s2")
            submitHeavy("s3")
            submitHeavy("s4")
            assertTrue(pipeline.slotCountForTest() < 4, "Byte budget must evict older heavy slots")
            assertNotNull(pipeline.current("s4"), "Active session must never be evicted")

            // 缓存命中早退：同请求重复 submit 零权重重算
            val sameReq = PresentationRequest(
                sessionId = "s4",
                content = CachedContent(listOf(heavyMessage("m-s4", 4_000)), emptyMap()),
                inputs = MarkdownDisplayInputs(latex = false, skin = null, macro = null, markdown = false),
                saved = null,
                generating = false,
                cold = false,
                loading = false,
                hasOlder = false,
                newerCount = 0,
            )
            pipeline.submit(sameReq)
            val recomputesBefore = pipeline.weightRecomputeCountForTest
            repeat(5) { pipeline.submit(sameReq) }
            assertEquals(recomputesBefore, pipeline.weightRecomputeCountForTest, "Cache hit submit must not recompute weights")

            // UI_HIDDEN 短切应用保留热文本缓存，BACKGROUND 才仅保活当前活跃会话
            val slotsBeforeUiHidden = pipeline.slotCountForTest()
            pipeline.onTrimMemory(CHAT_TRIM_MEMORY_UI_HIDDEN, activeSessionKey = "s4")
            assertEquals(slotsBeforeUiHidden, pipeline.slotCountForTest())
            pipeline.onTrimMemory(CHAT_TRIM_MEMORY_BACKGROUND, activeSessionKey = "s4")
            assertEquals(setOf("s4"), pipeline.pages.value.keys)

            val caches = ChatScaffoldCaches(
                maxEntries = 12,
                maxContentBytes = 24_000L,
                maxHistoryBytes = 4_096L,
            )
            repeat(5) { idx ->
                caches.putContent("c$idx", CachedContent(listOf(heavyMessage("cm-$idx", 4_000)), emptyMap()))
            }
            assertTrue(caches.contentCache.size <= 3, "Scaffold contentCache must respect byte budget")
            // 增量 putContent 权重与全量估算严格一致
            val baseMsg = heavyMessage("cm-4", 4_000)
            val tailMsg = heavyMessage("cm-4-tail", 1_000)
            val updatedContent = CachedContent(listOf(baseMsg, tailMsg), emptyMap())
            caches.putContent("c4", updatedContent)
            assertEquals(estimateCachedContentBytes(updatedContent), caches.contentCache.weightOf("c4"))

            // UI_HIDDEN 保留文本缓存不误杀，BACKGROUND 才收敛至活跃会话
            val sizeBeforeUiHidden = caches.contentCache.size
            caches.onTrimMemory(CHAT_TRIM_MEMORY_UI_HIDDEN, activeSessionKey = "c4")
            assertEquals(sizeBeforeUiHidden, caches.contentCache.size)
            caches.onTrimMemory(CHAT_TRIM_MEMORY_BACKGROUND, activeSessionKey = "c4")
            assertEquals(setOf("c4"), caches.contentCache.keys)

            // published 相对 settled 仅统计增量尾条，绝不双倍虚报共享历史消息
            val sharedHistory = List(20) { idx -> heavyMessage("h-$idx", 500) }
            val liveTail = heavyMessage("live-tail", 200)
            val settledPage = PreparedChatContent(
                messages = sharedHistory,
                versions = emptyMap(),
                bodies = sharedHistory.associate { it.id to PreparedMessage.plain(it, markdownEnabled = false, latexEnabled = false) },
                hasOlder = false,
                newerCount = 0,
            )
            val publishedPage = settledPage.copy(
                messages = sharedHistory + liveTail,
                bodies = settledPage.bodies + (liveTail.id to PreparedMessage.plain(liveTail, markdownEnabled = false, latexEnabled = false)),
            )
            val deltaBytes = estimatePreparedChatContentDeltaBytes(settledPage, publishedPage)
            assertTrue(deltaBytes < 4_000L, "Delta bytes must only weigh the single live tail, got $deltaBytes")
        } finally {
            scope.cancel()
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `ChatSessionManager 同步时间戳随缓存驱逐清理、短窗零重复拉取且超 TTL 自动后台 SWR 对账`() = runTest {
        val tempDir = File(System.getProperty("java.io.tmpdir"), "mio-swr-${System.nanoTime()}").apply { mkdirs() }
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        try {
            var clockMs = 1_000L
            val remoteMessages = mutableMapOf<String, List<ChatMessage>>()
            val getWindowCalls = mutableMapOf<String, Int>()
            val messageRepo = object : MessageRepository by unusedProxy<MessageRepository>() {
                override fun cachedTailWindow(sessionId: String): TimelineWindow? = null
                override suspend fun getWindow(sessionId: String, request: TimelineWindowRequest): TimelineWindow {
                    getWindowCalls[sessionId] = (getWindowCalls[sessionId] ?: 0) + 1
                    val msgs = remoteMessages[sessionId].orEmpty()
                    return TimelineWindow(
                        timeline = SessionTimeline(msgs, msgs.associate { it.id to listOf(it.id) }),
                        hasOlder = false,
                        newerCount = 0,
                        restoredAnchorId = msgs.firstOrNull()?.id,
                    )
                }
            }
            val store = object : SelectionStore by unusedProxy<SelectionStore>() {
                override fun startupSnapshot() = StartupSnapshot(assistantId = "a1", sessionId = "")
            }
            val sessionsRepo = unusedProxy<SessionRepository>()
            val selection = ChatSelection(store, sessionsRepo)
            val state = MutableStateFlow(ChatUiState(sessionId = null))
            val timelineStore = ChatTimelineStore(state) { it() }
            val skins = DisplaySkinSnapshotStore(tempDir.resolve("skins"), backgroundScope)
            val finalMd = FinalMarkdownCache(FinalMarkdownDiskStore(tempDir.resolve("md")))
            val greetings = ChatGreetingSeeder(
                timelineStore, selection,
                GreetingSeeder(unusedProxy<SettingsRepository>(), messageRepo),
                unusedProxy<AssistantRepository>(), unusedProxy<ModelRepository>(),
                unusedProxy<SettingsRepository>(), finalMd, skins,
            )
            val manager = ChatSessionManager(
                store = timelineStore,
                selection = selection,
                assistantRepo = unusedProxy<AssistantRepository>(),
                sessionRepo = sessionsRepo,
                messageRepo = messageRepo,
                greetings = greetings,
                savedScrolls = SavedScrollRegistry({ null }, { _, _ -> }, backgroundScope),
                skinSnapshots = skins,
                finalMarkdown = finalMd,
                scope = backgroundScope,
                sendCommands = unusedProxy<SessionSendCommands>(),
                nowMs = { clockMs },
                hotCacheTtlMs = 15_000L,
            )

            // 1. 首次切入 s1 与 s2 各拉一次远端窗口
            remoteMessages["s1"] = listOf(ChatMessage("m1", ChatRole.User, listOf(ChatMessagePart.Text("v1")), createdAt = 1L))
            remoteMessages["s2"] = listOf(ChatMessage("m2", ChatRole.User, listOf(ChatMessagePart.Text("s2")), createdAt = 2L))
            manager.switchSession("s1", mainChat = true)
            manager.switchSession("s2", mainChat = true)
            assertEquals(1, getWindowCalls["s1"])
            assertEquals(1, getWindowCalls["s2"])

            // 2. 在 15s 鲜活窗内切回 s1：0 次冗余 getWindow
            clockMs += 5_000L
            manager.switchSession("s1", mainChat = true)
            assertEquals(1, getWindowCalls["s1"])
            assertEquals("v1", (state.value.messages.single().parts.single() as ChatMessagePart.Text).content)

            // 3. 桌面/Web 端在远端新增消息，且超过 15s TTL 后切回 s1：触发后台 SWR 刷新并拿到最新消息
            remoteMessages["s1"] = remoteMessages["s1"]!! + ChatMessage(
                "m1-remote", ChatRole.Assistant, listOf(ChatMessagePart.Text("from-desktop")), createdAt = 3L,
            )
            manager.switchSession("s2", mainChat = true)
            clockMs += 20_000L
            manager.switchSession("s1", mainChat = true)
            assertEquals(2, getWindowCalls["s1"])
            assertEquals(listOf("m1", "m1-remote"), state.value.messages.map { it.id })

            // 4. 连续切过 20 个不同会话：syncedAtMs 必须随 cacheBySession（容量 12）同步驱逐，绝不无限增长
            repeat(20) { i ->
                val sid = "bulk-$i"
                remoteMessages[sid] = listOf(ChatMessage("bm-$i", ChatRole.User, listOf(ChatMessagePart.Text("hi $i")), createdAt = i + 10L))
                manager.switchSession(sid, mainChat = true)
            }
            assertTrue(manager.cacheBySession.size <= 12)
            assertEquals(manager.cacheBySession.size, manager.syncedCountForTest())

            // 5. onTrimMemory(BACKGROUND) 仅保留当前活跃会话
            manager.onTrimMemory(CHAT_TRIM_MEMORY_BACKGROUND)
            assertEquals(setOf("bulk-19"), manager.cacheBySession.keys)
            assertEquals(1, manager.syncedCountForTest())
        } finally {
            Dispatchers.resetMain()
            tempDir.deleteRecursively()
        }
    }

    private inline fun <reified T : Any> unusedProxy(): T =
        Proxy.newProxyInstance(T::class.java.classLoader, arrayOf(T::class.java)) { _, method, _ ->
            throw AssertionError("Unexpected call: ${T::class.simpleName}.${method.name}")
        } as T
}
