package com.mine.mio.core.remote

import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.SessionPermission
import com.mine.mio.core.model.SessionPermissionState
import com.mine.mio.core.model.TodoItem
import com.mine.mio.core.model.TodoPriority
import com.mine.mio.core.model.TodoStatus
import com.mine.mio.core.server.api.InvalidateScopes
import com.mine.mio.core.server.api.LiveViewDto
import com.mine.mio.core.server.api.PartPatch
import com.mine.mio.core.server.api.PendingMessageDto
import com.mine.mio.core.server.api.ServerEvent
import com.mine.mio.core.server.api.ServerEventEnvelope
import com.mine.mio.core.server.api.ServerNodeProfile
import com.mine.mio.core.server.api.ServerProtocol
import com.mine.mio.core.server.api.SessionSnapshotDto
import com.mine.mio.core.server.api.ToolApprovalDto
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class RemoteSessionHubSnapshotRaceTest {

    private fun stubHttpClient(
        handler: (String) -> SessionSnapshotDto?,
    ): RemoteHttpClient {
        val okHttp = OkHttpClient.Builder()
            .addInterceptor(Interceptor { chain ->
                val path = chain.request().url.encodedPath
                val bodyJson = if (path.endsWith("/unwatch")) {
                    """{"ok":true}"""
                } else {
                    val snap = handler(path)
                        ?: return@Interceptor Response.Builder()
                            .request(chain.request())
                            .protocol(Protocol.HTTP_1_1)
                            .code(503)
                            .message("Ignored")
                            .body("{}".toResponseBody("application/json".toMediaType()))
                            .build()
                    ServerProtocol.json.encodeToString(SessionSnapshotDto.serializer(), snap)
                }
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body(bodyJson.toResponseBody("application/json".toMediaType()))
                    .build()
            })
            .build()
        return RemoteHttpClient(
            ServerNodeProfile(id = "n1", name = "test", baseUrl = "http://127.0.0.1:1"),
            okHttp,
        )
    }

    private fun sampleApproval(id: String, sid: String): ToolApprovalDto = ToolApprovalDto(
        id = id,
        sessionId = sid,
        toolName = "workenv_shell",
        displayText = "执行工作区命令\n\$ echo hello_mio",
    )

    private fun samplePending(id: String, preview: String): PendingMessageDto = PendingMessageDto(
        id = id,
        preview = preview,
        kind = "STEER",
        source = "USER",
        parts = listOf(ChatMessagePart.Text(preview)),
        texts = listOf(preview),
    )

    @Test
    fun staleRefreshSnapshotNeverOverwritesNewerSseAcrossAllFiveDomains() = runBlocking {
        val requestStarted = CountDownLatch(1)
        val releaseSnapshot = CountDownLatch(1)
        val staleSnap = SessionSnapshotDto(
            sessionId = "s-race",
            running = false,
            live = null,
            approvals = emptyList(),
            questions = emptyList(),
            permission = SessionPermissionState(mode = SessionPermission.GUARDED),
            pending = emptyList(),
            todos = emptyList(),
            liveReplyId = null,
            liveReplyParts = null,
            liveReplyRev = 0L,
        )
        val http = stubHttpClient { path ->
            if (!path.endsWith("/snapshot")) return@stubHttpClient null
            requestStarted.countDown()
            assertTrue(releaseSnapshot.await(5, TimeUnit.SECONDS))
            staleSnap
        }
        val stream = ServerEventStream(http, autoStart = false)
        val hub = RemoteSessionHub(http, stream)
        try {
            // 等待 collector 挂载
            delay(20)
            val refreshJob = async(Dispatchers.IO) { hub.refreshSnapshot("s-race") }
            assertTrue(requestStarted.await(3, TimeUnit.SECONDS))

            // 在 refreshSnapshot 在途期间，SSE 推进全部 5 个域
            val apr = sampleApproval("apr-1", "s-race")
            val pending = samplePending("p-1", "插话内容")
            val todo = TodoItem(text = "运行命令", status = TodoStatus.IN_PROGRESS, priority = TodoPriority.HIGH)

            stream.dispatch(ServerEventEnvelope(1L, 1L, ServerEvent.DisplayStarted("s-race", "rep-1")))
            stream.dispatch(
                ServerEventEnvelope(
                    2L,
                    2L,
                    ServerEvent.DisplayPartsDelta(
                        sessionId = "s-race",
                        replyId = "rep-1",
                        baseRev = 0L,
                        rev = 1L,
                        ops = listOf(PartPatch.Reset(listOf(ChatMessagePart.Tool("workenv_shell", running = true)))),
                    ),
                ),
            )
            stream.dispatch(
                ServerEventEnvelope(
                    3L,
                    3L,
                    ServerEvent.LiveState(
                        sessionId = "s-race",
                        running = true,
                        live = LiveViewDto(replyId = "rep-1", phase = "TOOL_EXECUTING", runId = "run-1"),
                    ),
                ),
            )
            stream.dispatch(ServerEventEnvelope(4L, 4L, ServerEvent.InteractionsSnapshot("s-race", listOf(apr), emptyList())))
            stream.dispatch(ServerEventEnvelope(5L, 5L, ServerEvent.PendingQueueState("s-race", listOf(pending))))
            stream.dispatch(ServerEventEnvelope(6L, 6L, ServerEvent.TodoState("s-race", listOf(todo))))
            stream.dispatch(
                ServerEventEnvelope(
                    7L,
                    7L,
                    ServerEvent.PermissionState("s-race", SessionPermissionState(mode = SessionPermission.FULL)),
                ),
            )

            // 等待全部 7 条 SSE（含最后一条 PermissionState=FULL）落地后再放行过期 HTTP 快照
            for (i in 0 until 80) {
                if (hub.isRunning("s-race") &&
                    hub.currentPending("s-race").size == 1 &&
                    hub.observePermission("s-race").first().mode == SessionPermission.FULL
                ) {
                    break
                }
                delay(10)
            }
            releaseSnapshot.countDown()
            assertTrue(refreshJob.await())

            // 验证全部 5 个域均未被旧快照抹掉或回退
            assertTrue(hub.isRunning("s-race"))
            assertEquals("TOOL_EXECUTING", hub.observeLive("s-race").first()?.phase?.name)
            assertEquals(listOf("apr-1"), hub.observeApprovals("s-race").first().map { it.id })
            assertEquals(listOf("p-1"), hub.currentPending("s-race").map { it.id })
            assertEquals(listOf(todo), hub.observeTodos("s-race").first())
            assertEquals(SessionPermission.FULL, hub.observePermission("s-race").first().mode)
            assertEquals(1, hub.partsReconstructor.snapshot("s-race", "rep-1")?.size)
        } finally {
            stream.close()
        }
    }

    @Test
    fun staleAcquireWatchAndReconcileNeverResurrectTerminatedOrOptimisticallyMutatedState() = runBlocking {
        val watchStarted = AtomicReference(CountDownLatch(1))
        val releaseWatch = AtomicReference(CountDownLatch(1))
        val nextSnap = AtomicReference(
            SessionSnapshotDto(
                sessionId = "s-watch",
                running = true,
                live = LiveViewDto(replyId = "rep-old", phase = "TOOL_EXECUTING", runId = "run-old"),
                approvals = listOf(sampleApproval("apr-stale", "s-watch")),
                questions = emptyList(),
                permission = SessionPermissionState(mode = SessionPermission.GUARDED),
                pending = listOf(samplePending("p-removed", "将被取消")),
                todos = emptyList(),
                liveReplyId = "rep-old",
                liveReplyParts = listOf(ChatMessagePart.Text("stale")),
                liveReplyRev = 1L,
            ),
        )
        val http = stubHttpClient {
            watchStarted.get().countDown()
            assertTrue(releaseWatch.get().await(5, TimeUnit.SECONDS))
            nextSnap.get()
        }
        val stream = ServerEventStream(http, autoStart = false)
        val hub = RemoteSessionHub(http, stream)
        try {
            delay(20)
            // 先种入待删 pending 与权限，验证 acquireWatch 慢快照不复活被 terminal / optimisticRemovePending / applyPermission 覆盖的状态
            stream.dispatch(ServerEventEnvelope(1L, 1L, ServerEvent.PendingQueueState("s-watch", listOf(samplePending("p-removed", "将被取消")))))
            repeat(50) {
                if (hub.currentPending("s-watch").size == 1) return@repeat
                delay(10)
            }

            val lease = hub.acquireWatch("s-watch")
            try {
                assertTrue(watchStarted.get().await(3, TimeUnit.SECONDS))

                // 在途期间：终端完成 + 乐观移除待发 + 权限切到 FULL
                stream.dispatch(ServerEventEnvelope(2L, 2L, ServerEvent.Terminal("s-watch", "run-old", "CANCELLED", "rep-old")))
                hub.optimisticRemovePending("s-watch", "p-removed")
                hub.applyPermission("s-watch", SessionPermissionState(mode = SessionPermission.FULL))
                repeat(50) {
                    if (!hub.isRunning("s-watch")) return@repeat
                    delay(10)
                }

                releaseWatch.get().countDown()
                delay(80)

                assertFalse(hub.isRunning("s-watch"), "终态后迟到 acquireWatch 不得复活 running")
                assertTrue(hub.observeApprovals("s-watch").first().isEmpty(), "终态后迟到 acquireWatch 不得复活旧审批")
                assertTrue(hub.currentPending("s-watch").isEmpty(), "迟到 acquireWatch 不得复活乐观删除的 pending")
                assertEquals(SessionPermission.FULL, hub.observePermission("s-watch").first().mode)

                // 场景 2：Invalidate(ALL) 触发 reconcileWatchedSessions 在途期间收到新审批，旧空快照不得抹掉
                val reconcileStarted = CountDownLatch(1)
                val reconcileRelease = CountDownLatch(1)
                watchStarted.set(reconcileStarted)
                releaseWatch.set(reconcileRelease)
                nextSnap.set(
                    SessionSnapshotDto(
                        sessionId = "s-watch",
                        running = true,
                        approvals = emptyList(),
                        questions = emptyList(),
                        permission = SessionPermissionState(mode = SessionPermission.GUARDED),
                        pending = emptyList(),
                        todos = emptyList(),
                    ),
                )
                stream.dispatch(ServerEventEnvelope(3L, 3L, ServerEvent.Invalidate(scope = InvalidateScopes.ALL)))
                assertTrue(reconcileStarted.await(3, TimeUnit.SECONDS))

                val freshApr = sampleApproval("apr-reconcile-live", "s-watch")
                stream.dispatch(ServerEventEnvelope(4L, 4L, ServerEvent.InteractionsSnapshot("s-watch", listOf(freshApr), emptyList())))
                repeat(50) {
                    if (hub.observeApprovals("s-watch").first().isNotEmpty()) return@repeat
                    delay(10)
                }

                reconcileRelease.countDown()
                delay(80)
                assertEquals(listOf("apr-reconcile-live"), hub.observeApprovals("s-watch").first().map { it.id })
            } finally {
                lease.close()
            }
        } finally {
            stream.close()
        }
    }

    @Test
    fun uncontestedSnapshotHydratesAllDomainsAndNeverRegressesReconstructorRev() = runBlocking {
        val apr = sampleApproval("apr-ok", "s-ok")
        val pending = samplePending("p-ok", "正常水合")
        val todo = TodoItem(text = "步骤 1", status = TodoStatus.PENDING, priority = TodoPriority.MEDIUM)
        val snap = SessionSnapshotDto(
            sessionId = "s-ok",
            running = true,
            live = LiveViewDto(replyId = "rep-ok", phase = "TOOL_EXECUTING", runId = "run-ok"),
            approvals = listOf(apr),
            questions = emptyList(),
            permission = SessionPermissionState(mode = SessionPermission.PLAN),
            pending = listOf(pending),
            todos = listOf(todo),
            liveReplyId = "rep-ok",
            liveReplyParts = listOf(ChatMessagePart.Text("水合内容")),
            liveReplyRev = 3L,
        )
        val http = stubHttpClient { snap }
        val stream = ServerEventStream(http, autoStart = false)
        val hub = RemoteSessionHub(http, stream)
        try {
            assertTrue(hub.refreshSnapshot("s-ok"))
            assertTrue(hub.isRunning("s-ok"))
            assertEquals("TOOL_EXECUTING", hub.observeLive("s-ok").first()?.phase?.name)
            assertEquals(listOf("apr-ok"), hub.observeApprovals("s-ok").first().map { it.id })
            assertEquals(listOf("p-ok"), hub.currentPending("s-ok").map { it.id })
            assertEquals(listOf(todo), hub.observeTodos("s-ok").first())
            assertEquals(SessionPermission.PLAN, hub.observePermission("s-ok").first().mode)
            assertEquals(
                "水合内容",
                (hub.partsReconstructor.snapshot("s-ok", "rep-ok")?.single() as ChatMessagePart.Text).content,
            )

            // 边界反例：更低 rev 的快照不得覆盖 partsReconstructor 已有高版本
            hub.applySnapshot(
                snap.copy(
                    liveReplyParts = listOf(ChatMessagePart.Text("过期旧版")),
                    liveReplyRev = 1L,
                ),
            )
            assertEquals(
                "水合内容",
                (hub.partsReconstructor.snapshot("s-ok", "rep-ok")?.single() as ChatMessagePart.Text).content,
            )
        } finally {
            stream.close()
        }
    }

    @Test
    fun rapidWatchUnwatchRecompositionSerializesTransitionsAndNeverLeavesStaleUnwatchLast() = runBlocking {
        val events = java.util.concurrent.CopyOnWriteArrayList<String>()
        val activeOps = java.util.concurrent.atomic.AtomicInteger(0)
        val maxConcurrentOps = java.util.concurrent.atomic.AtomicInteger(0)
        val unwatchEntered = CountDownLatch(1)
        val releaseUnwatch = CountDownLatch(1)
        val okHttp = OkHttpClient.Builder()
            .addInterceptor(Interceptor { chain ->
                val path = chain.request().url.encodedPath
                val cur = activeOps.incrementAndGet()
                maxConcurrentOps.accumulateAndGet(cur, ::maxOf)
                try {
                    val bodyJson = if (path.endsWith("/unwatch")) {
                        events += "unwatch:start"
                        unwatchEntered.countDown()
                        assertTrue(releaseUnwatch.await(5, TimeUnit.SECONDS))
                        events += "unwatch:end"
                        """{"ok":true}"""
                    } else {
                        events += "watch"
                        ServerProtocol.json.encodeToString(
                            SessionSnapshotDto.serializer(),
                            SessionSnapshotDto(sessionId = "s-rapid", running = false),
                        )
                    }
                    Response.Builder()
                        .request(chain.request())
                        .protocol(Protocol.HTTP_1_1)
                        .code(200)
                        .message("OK")
                        .body(bodyJson.toResponseBody("application/json".toMediaType()))
                        .build()
                } finally {
                    activeOps.decrementAndGet()
                }
            })
            .build()
        val http = RemoteHttpClient(ServerNodeProfile("n1", "test", "http://127.0.0.1:1"), okHttp)
        val stream = ServerEventStream(http, autoStart = false)
        val hub = RemoteSessionHub(http, stream, retryBaseDelayMs = 15L)
        try {
            // 0 -> 1：完成首次 /watch
            val lease1 = hub.acquireWatch("s-rapid")
            repeat(50) {
                if (events.contains("watch")) return@repeat
                delay(10)
            }
            assertEquals(listOf("watch"), events.toList())

            // 1 -> 0：触发慢 /unwatch，并在 /unwatch 在途期间立即再次 0 -> 1
            lease1.close()
            assertTrue(unwatchEntered.await(3, TimeUnit.SECONDS))
            val lease2 = hub.acquireWatch("s-rapid")
            try {
                // 放行慢 /unwatch 后，状态机必须严格在 /unwatch 之后再补发 /watch，绝不可乱序并发
                releaseUnwatch.countDown()
                repeat(80) {
                    if (events.size >= 4) return@repeat
                    delay(10)
                }
                assertEquals(1, maxConcurrentOps.get(), "单会话 watch/unwatch 必须经每会话 Mutex 严格串行")
                assertEquals(
                    listOf("watch", "unwatch:start", "unwatch:end", "watch"),
                    events.toList(),
                    "快速 0->1->0->1 绝不可让旧 /unwatch 落在最新 /watch 之后",
                )
                assertTrue(hub.ensureHydrated("s-rapid"))
            } finally {
                lease2.close()
            }
        } finally {
            stream.close()
        }
    }

    @Test
    fun transientWatchFailureRetriesWithBoundedBackoffAndRecoversHydrated() = runBlocking {
        val watchCalls = java.util.concurrent.atomic.AtomicInteger(0)
        val http = stubHttpClient { path ->
            if (!path.endsWith("/watch")) return@stubHttpClient null
            val attempt = watchCalls.incrementAndGet()
            if (attempt <= 2) return@stubHttpClient null // 前 2 次返回 503 模拟瞬态失败
            SessionSnapshotDto(
                sessionId = "s-retry",
                running = true,
                permission = SessionPermissionState(mode = SessionPermission.FULL),
            )
        }
        val stream = ServerEventStream(http, autoStart = false)
        val hub = RemoteSessionHub(http, stream, retryBaseDelayMs = 15L, maxWatchRetryAttempts = 4)
        try {
            val lease = hub.acquireWatch("s-retry")
            try {
                repeat(100) {
                    if (hub.isRunning("s-retry")) return@repeat
                    delay(15)
                }
                assertEquals(3, watchCalls.get(), "瞬态失败后必须自动退避重试直至水合成功")
                assertTrue(hub.isRunning("s-retry"))
                assertEquals(SessionPermission.FULL, hub.observePermission("s-retry").first().mode)
            } finally {
                lease.close()
            }
        } finally {
            stream.close()
        }
    }

    @Test
    fun persistentWatchFailureStopsAtBoundedRetryCeilingAndRefreshSnapshotPropagatesCancellation() = runBlocking {
        val persistentCalls = java.util.concurrent.atomic.AtomicInteger(0)
        val http = stubHttpClient { path ->
            if (path.endsWith("/watch")) {
                persistentCalls.incrementAndGet()
                null // 永远 503
            } else {
                Thread.sleep(5_000)
                SessionSnapshotDto(sessionId = "s-cancel")
            }
        }
        val stream = ServerEventStream(http, autoStart = false)
        val hub = RemoteSessionHub(http, stream, retryBaseDelayMs = 10L, maxWatchRetryAttempts = 2)
        try {
            val lease = hub.acquireWatch("s-perm-fail")
            delay(250)
            // 首次 + 最多 2 次退避重试 = 3 次（有界停止，不死循环）
            assertEquals(3, persistentCalls.get(), "持续失败必须在 maxWatchRetryAttempts 后停止退避")
            lease.close()

            // refreshSnapshot 被取消必须向上抛出 CancellationException，不可静默吞成 false
            val job = async(Dispatchers.IO) { hub.refreshSnapshot("s-cancel") }
            delay(40)
            job.cancel()
            var cancelled = false
            try {
                job.await()
            } catch (_: kotlinx.coroutines.CancellationException) {
                cancelled = true
            }
            assertTrue(cancelled, "refreshSnapshot 取消必须向上抛出 CancellationException")
        } finally {
            stream.close()
        }
    }

    @Test
    fun invalidateSessionsNeverEvictsSessionBoxMidUnwatch() = runBlocking {
        val events = java.util.concurrent.CopyOnWriteArrayList<String>()
        val activeOps = java.util.concurrent.atomic.AtomicInteger(0)
        val maxConcurrentOps = java.util.concurrent.atomic.AtomicInteger(0)
        val unwatchEntered = CountDownLatch(1)
        val releaseUnwatch = CountDownLatch(1)
        val okHttp = OkHttpClient.Builder()
            .addInterceptor(Interceptor { chain ->
                val path = chain.request().url.encodedPath
                val cur = activeOps.incrementAndGet()
                maxConcurrentOps.accumulateAndGet(cur, ::maxOf)
                try {
                    val bodyJson = if (path.endsWith("/unwatch")) {
                        events += "unwatch:start"
                        unwatchEntered.countDown()
                        assertTrue(releaseUnwatch.await(5, TimeUnit.SECONDS))
                        events += "unwatch:end"
                        """{"ok":true}"""
                    } else {
                        events += "watch"
                        ServerProtocol.json.encodeToString(
                            SessionSnapshotDto.serializer(),
                            SessionSnapshotDto(sessionId = "s-evict", running = false),
                        )
                    }
                    Response.Builder()
                        .request(chain.request())
                        .protocol(Protocol.HTTP_1_1)
                        .code(200)
                        .message("OK")
                        .body(bodyJson.toResponseBody("application/json".toMediaType()))
                        .build()
                } finally {
                    activeOps.decrementAndGet()
                }
            })
            .build()
        val http = RemoteHttpClient(ServerNodeProfile("n1", "test", "http://127.0.0.1:1"), okHttp)
        val stream = ServerEventStream(http, autoStart = false)
        val hub = RemoteSessionHub(http, stream, retryBaseDelayMs = 15L)
        try {
            val lease1 = hub.acquireWatch("s-evict")
            repeat(50) {
                if (events.contains("watch")) return@repeat
                delay(10)
            }
            assertEquals(listOf("watch"), events.toList())

            // 释放 lease -> 触发慢 /unwatch
            lease1.close()
            assertTrue(unwatchEntered.await(3, TimeUnit.SECONDS))

            // /unwatch 在途期间收到 Invalidate(SESSIONS, id="s-evict")，绝不可把正在执行 /unwatch 的 SessionBox 驱逐出表
            stream.dispatch(
                ServerEventEnvelope(
                    seq = 10L,
                    timestampMs = 10L,
                    event = ServerEvent.Invalidate(scope = InvalidateScopes.SESSIONS, id = "s-evict"),
                ),
            )
            delay(40)

            // 紧接着重新 acquireWatch("s-evict") 必须命中同一 SessionBox 与同一 watchMutex，严格排在 /unwatch 之后
            val lease2 = hub.acquireWatch("s-evict")
            try {
                delay(30)
                assertEquals(
                    listOf("watch", "unwatch:start"),
                    events.toList(),
                    "/unwatch 未结束前新 /watch 绝不可绕过互斥锁抢先发出",
                )
                releaseUnwatch.countDown()
                repeat(80) {
                    if (events.size >= 4) return@repeat
                    delay(10)
                }
                assertEquals(1, maxConcurrentOps.get(), "即使中途收到 Invalidate(SESSIONS)，单会话 watch/unwatch 仍必须严格串行")
                assertEquals(listOf("watch", "unwatch:start", "unwatch:end", "watch"), events.toList())
            } finally {
                lease2.close()
            }
        } finally {
            releaseUnwatch.countDown()
            stream.close()
        }
    }

    @Test
    fun displayEventsTerminatesCleanlyWhenServerEventStreamCloses() = runBlocking {
        val http = stubHttpClient { null }
        val stream = ServerEventStream(http, autoStart = false)
        val hub = RemoteSessionHub(http, stream)
        val received = mutableListOf<String>()
        val collector = async(Dispatchers.IO) {
            hub.displayEvents.collect { ev ->
                if (ev is com.mine.mio.core.domain.session.AgentDisplayEvent.Started) {
                    received.add(ev.replyId.orEmpty())
                }
            }
        }
        delay(30)
        stream.dispatch(
            ServerEventEnvelope(
                seq = 1L,
                timestampMs = 1L,
                event = ServerEvent.DisplayStarted(sessionId = "s-close", replyId = "r-1"),
            ),
        )
        repeat(50) {
            if (received.isNotEmpty()) return@repeat
            delay(10)
        }
        assertEquals(listOf("r-1"), received)

        // 关闭底层 SSE 流后，displayEvents 订阅者必须干净结束，绝不永久挂起泄漏协程
        stream.close()
        val finished = kotlinx.coroutines.withTimeoutOrNull(2_000L) {
            collector.await()
            true
        }
        assertEquals(true, finished, "stream.close() 后 displayEvents 必须立即收口完成")

        // 晚到订阅者同样应立即返回，绝不挂起
        val lateFinished = kotlinx.coroutines.withTimeoutOrNull(1_000L) {
            hub.displayEvents.collect {}
            true
        }
        assertEquals(true, lateFinished, "stream 关闭后新订阅 displayEvents 必须立即结束")
    }

    @Test
    fun inFlightAssistantMessagesInvalidateDoesNotClearPartsReconstructorOrPolluteSwrTailSnapshot() = runBlocking {
        val dir = java.nio.file.Files.createTempDirectory("mio-step-persist-swr").toFile()
        val snapshotStore = RemoteNodeSnapshotStore(swrDir = dir, asyncWrites = false)
        val http = stubHttpClient { null }
        val stream = ServerEventStream(http, autoStart = false)
        val hub = RemoteSessionHub(http, stream)
        val timelineUpdates = RemoteRuntimeTimelineUpdates(stream, hub, snapshotStore)
        val collected = java.util.concurrent.CopyOnWriteArrayList<com.mine.mio.core.domain.session.RuntimeTimelineUpdate>()
        val collector = async(Dispatchers.IO) {
            timelineUpdates.updates.collect { collected.add(it) }
        }
        try {
            val userMsg = com.mine.mio.core.model.ChatMessage(
                id = "u-step",
                role = com.mine.mio.core.model.ChatRole.User,
                parts = listOf(ChatMessagePart.Text("开始多步任务")),
                slotId = "u-step",
                createdAt = 10L,
            )
            snapshotStore.writeSessionWindow(
                "s-step",
                com.mine.mio.core.model.TimelineWindow(
                    timeline = com.mine.mio.core.model.SessionTimeline(messages = listOf(userMsg), versions = emptyMap()),
                    hasOlder = false,
                    newerCount = 0,
                    restoredAnchorId = null,
                ),
            )
            delay(30)

            stream.dispatch(ServerEventEnvelope(1L, 1L, ServerEvent.DisplayStarted("s-step", "rep-step")))
            stream.dispatch(
                ServerEventEnvelope(
                    2L,
                    2L,
                    ServerEvent.DisplayPartsDelta(
                        sessionId = "s-step",
                        replyId = "rep-step",
                        baseRev = 0L,
                        rev = 1L,
                        ops = listOf(PartPatch.Reset(listOf(ChatMessagePart.Text("第1步正文")))),
                    ),
                ),
            )
            repeat(50) {
                if (hub.partsReconstructor.snapshot("s-step", "rep-step") != null) return@repeat
                delay(10)
            }

            // 防御性收到 finishedAt == null 的在飞助手消息 Invalidate(MESSAGES)：绝不可清空 partsReconstructor 或污染 SWR 尾页快照
            val inFlightMsg = com.mine.mio.core.model.ChatMessage(
                id = "rep-step",
                role = com.mine.mio.core.model.ChatRole.Assistant,
                parts = listOf(ChatMessagePart.Text("第1步正文")),
                slotId = "rep-step",
                createdAt = 20L,
                finishedAt = null,
            )
            stream.dispatch(
                ServerEventEnvelope(
                    3L,
                    3L,
                    ServerEvent.Invalidate(
                        scope = InvalidateScopes.MESSAGES,
                        id = "s-step",
                        replyId = "rep-step",
                        message = inFlightMsg,
                        versions = listOf("rep-step"),
                    ),
                ),
            )
            repeat(50) {
                if (collected.isNotEmpty()) return@repeat
                delay(10)
            }

            assertEquals(
                "第1步正文",
                (hub.partsReconstructor.snapshot("s-step", "rep-step")?.single() as? ChatMessagePart.Text)?.content,
                "finishedAt == null 的在飞助手 Invalidate 绝不可清空 partsReconstructor",
            )
            assertEquals(
                listOf("u-step"),
                snapshotStore.readSessionWindow("s-step")?.timeline?.messages?.map { it.id },
                "finishedAt == null 的在飞助手消息绝不可提前写入磁盘 SWR 终态尾页快照",
            )

            // 后续增量补丁（baseRev=1 -> rev=2）必须无缝续接，零断流
            stream.dispatch(
                ServerEventEnvelope(
                    4L,
                    4L,
                    ServerEvent.DisplayPartsDelta(
                        sessionId = "s-step",
                        replyId = "rep-step",
                        baseRev = 1L,
                        rev = 2L,
                        ops = listOf(PartPatch.AppendText(index = 0, delta = " + 第2步增量")),
                    ),
                ),
            )
            repeat(50) {
                val cur = (hub.partsReconstructor.snapshot("s-step", "rep-step")?.single() as? ChatMessagePart.Text)?.content
                if (cur == "第1步正文 + 第2步增量") return@repeat
                delay(10)
            }
            assertEquals(
                "第1步正文 + 第2步增量",
                (hub.partsReconstructor.snapshot("s-step", "rep-step")?.single() as? ChatMessagePart.Text)?.content,
            )

            // 终态（finishedAt != null）到达时正常清理 partsReconstructor 并写入 SWR 尾页快照
            val finalMsg = inFlightMsg.copy(
                parts = listOf(ChatMessagePart.Text("第1步正文 + 第2步增量")),
                finishedAt = 99L,
            )
            stream.dispatch(
                ServerEventEnvelope(
                    5L,
                    5L,
                    ServerEvent.Invalidate(
                        scope = InvalidateScopes.MESSAGES,
                        id = "s-step",
                        replyId = "rep-step",
                        message = finalMsg,
                        versions = listOf("rep-step"),
                    ),
                ),
            )
            repeat(50) {
                if (hub.partsReconstructor.snapshot("s-step", "rep-step") == null) return@repeat
                delay(10)
            }
            assertEquals(null, hub.partsReconstructor.snapshot("s-step", "rep-step"))
            assertEquals(
                listOf("u-step", "rep-step"),
                snapshotStore.readSessionWindow("s-step")?.timeline?.messages?.map { it.id },
            )
        } finally {
            collector.cancel()
            stream.close()
            snapshotStore.close()
            com.mine.mio.core.model.deleteTreeNoFollow(dir)
        }
    }
}
