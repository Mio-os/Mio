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
}
