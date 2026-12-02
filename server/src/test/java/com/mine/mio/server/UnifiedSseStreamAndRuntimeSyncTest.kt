package com.mine.mio.server

import com.mine.mio.core.assembly.embeddedMioClientFromKoin
import com.mine.mio.core.domain.repository.AssistantRepository
import com.mine.mio.core.domain.repository.SessionRepository
import com.mine.mio.core.domain.tool.SessionPermissions
import com.mine.mio.core.domain.tool.TodoListStore
import com.mine.mio.core.domain.tool.Tool
import com.mine.mio.core.domain.tool.ToolCallContext
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.ChatSession
import com.mine.mio.core.model.RunAuthority
import com.mine.mio.core.model.RunContext
import com.mine.mio.core.model.SessionPermission
import com.mine.mio.core.model.TodoItem
import com.mine.mio.core.model.TodoPriority
import com.mine.mio.core.model.TodoStatus
import com.mine.mio.core.model.ToolAccess
import com.mine.mio.core.model.ToolDefinition
import com.mine.mio.core.model.ToolResultContent
import com.mine.mio.core.model.ToolSource
import com.mine.mio.core.remote.BackendRouter
import com.mine.mio.core.remote.InMemoryServerNodeStore
import com.mine.mio.core.server.api.InvalidateScopes
import com.mine.mio.core.server.api.LOCAL_NODE_ID
import com.mine.mio.core.server.api.ServerEvent
import com.mine.mio.core.server.api.ServerNodeProfile
import java.nio.file.Files
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonObject

/**
 * 统一单一 SSE 事件流（GET /api/v1/events）+ 分类状态盒全链路端到端验证：
 * 1. 远端权限模式切换（GUARDED -> FULL 弹 challenge -> confirm -> FULL，本机零污染）；
 * 2. 高频 DisplayParts 洪流绝不挤丢挂起的 ToolApproval 审批弹窗，晚订阅者照常即刻收到；
 * 3. 远端排队消息（enqueue / pending / promote / remove）实时同步；
 * 4. 远端待办清单（TodoListStore -> SessionTodoSource）实时同步；
 * 5. SSE 断线重连 Invalidate(ALL) 自动唤醒活跃会话时间线重载。
 */
class UnifiedSseStreamAndRuntimeSyncTest {

    @Test
    fun singleEventStreamSyncsPermissionsApprovalsPendingTodosAndReconnect() = runBlocking {
        val localDir = Files.createTempDirectory("mio-unified-local-").toFile()
        val remoteDir = Files.createTempDirectory("mio-unified-remote-").toFile()
        val cacheDir = Files.createTempDirectory("mio-unified-cache-").toFile()
        val localServer = HeadlessMioServer.start(
            ServerLaunchOptions(dataDir = localDir, host = "127.0.0.1", port = 0, explicitName = "Local"),
        )
        val remoteServer = HeadlessMioServer.start(
            ServerLaunchOptions(dataDir = remoteDir, host = "127.0.0.1", port = 0, explicitName = "Remote"),
        )
        try {
            val remotePort = remoteServer.actualPort()
            val remoteProfile = ServerNodeProfile(
                id = "remote-unified",
                name = "RemoteUnified",
                baseUrl = "http://127.0.0.1:$remotePort",
                token = remoteServer.identity.state.token,
            )
            val nodeStore = InMemoryServerNodeStore(listOf(remoteProfile))
            val router = BackendRouter(
                localClient = embeddedMioClientFromKoin(localServer.koin, nodeId = LOCAL_NODE_ID),
                nodeStore = nodeStore,
                cacheRoot = cacheDir,
            )
            val agent = router.socket.agent
            val switchPermissions = agent.permissions
            val switchInteractions = agent.interactions
            val switchCommands = agent.commands
            val switchTodos = agent.todos
            val switchTimeline = agent.timelineUpdates

            assertTrue(router.switchToRemote(remoteProfile).isSuccess)

            // 在远端建一条主会话
            val remoteSessions = remoteServer.koin.get<SessionRepository>()
            val assistantId = remoteServer.koin.get<AssistantRepository>().assistantsNow().first().id
            val sid = "sid-unified-${UUID.randomUUID().toString().take(8)}"
            remoteSessions.upsert(ChatSession(id = sid, title = "UnifiedTest", assistantId = assistantId))

            // 1. 远端权限模式切换：GUARDED -> FULL（自动触发 challenge）-> confirm -> FULL
            val permFlow = switchPermissions.observe(sid)
            assertEquals(SessionPermission.GUARDED, withTimeout(5_000) { permFlow.first().mode })

            switchPermissions.requestChange(sid, SessionPermission.FULL)
            val challenged = withTimeout(5_000) { permFlow.first { it.challengeId != null } }
            assertNotNull("Remote FULL request must produce challengeId", challenged.challengeId)

            switchPermissions.confirmChange(sid, challenged.challengeId!!)
            val fullState = withTimeout(5_000) { permFlow.first { it.mode == SessionPermission.FULL } }
            assertEquals(SessionPermission.FULL, fullState.mode)
            assertEquals(
                SessionPermission.FULL,
                remoteServer.koin.get<SessionPermissions>().observe(sid).first().mode,
            )
            assertEquals(
                SessionPermission.GUARDED,
                localServer.koin.get<SessionPermissions>().observe(sid).first().mode,
            )

            // 切回 GUARDED 再验证审批弹窗路径
            switchPermissions.requestChange(sid, SessionPermission.GUARDED)
            assertEquals(
                SessionPermission.GUARDED,
                withTimeout(5_000) { permFlow.first { it.mode == SessionPermission.GUARDED }.mode },
            )

            // 2. 高频 DisplayParts 洪流不挤丢审批状态 + 晚订阅者（attach）立刻收到挂起审批
            val remotePerms = remoteServer.koin.get<com.mine.mio.core.tools.SessionPermissionController>()
            val earlyClient = switchInteractions.attach(sid)!!
            try {
                withTimeout(5_000) {
                    while (!remotePerms.hasInteractionHost(sid)) kotlinx.coroutines.delay(30)
                }
                val askTool = object : Tool {
                    override val definition = ToolDefinition(
                        name = "workenv_shell",
                        description = "test shell",
                        inputSchema = JsonObject(emptyMap()),
                        source = ToolSource.LOCAL,
                        access = ToolAccess.ALWAYS_ASK,
                    )
                    override suspend fun invoke(arguments: JsonObject, call: ToolCallContext) =
                        ToolResultContent("EXEC_OK")
                }
                val callCtx = ToolCallContext(
                    tool = askTool,
                    name = "workenv_shell",
                    arguments = JsonObject(emptyMap()),
                    sessionId = sid,
                    context = RunContext(
                        authority = RunAuthority(
                            ownerSessionId = sid,
                            chainId = "chain-1",
                            role = RunAuthority.Role.MAIN_INTERACTIVE,
                        ),
                    ),
                )
                val execDeferred = async {
                    remotePerms.execute(callCtx) { askTool.invoke(it.arguments, it) }
                }
                val seen = withTimeout(5_000) { earlyClient.approvals.first { it.isNotEmpty() } }
                assertEquals(1, seen.size)
                assertEquals("workenv_shell", seen.first().toolName)

                repeat(20) { i ->
                    remoteServer.httpServer.eventBus.publish(
                        ServerEvent.DisplayParts(sid, "reply-flood", listOf(ChatMessagePart.Text("chunk-$i"))),
                    )
                }

                val lateClient = switchInteractions.attach(sid)!!
                try {
                    val lateSeen = withTimeout(5_000) { lateClient.approvals.first { it.isNotEmpty() } }
                    assertEquals(seen.first().id, lateSeen.first().id)
                    lateClient.resolveApproval(lateSeen.first().id, true)
                    val toolResult = withTimeout(5_000) { execDeferred.await() }
                    assertEquals("EXEC_OK", toolResult.text)
                } finally {
                    lateClient.close()
                }
            } finally {
                earlyClient.close()
            }

            // 3. 远端待办清单（TodoListStore -> SessionTodoSource）经单一 /events 实时同步
            val remoteTodoStore = remoteServer.koin.get<TodoListStore>()
            val todoFlow = switchTodos.list(sid)
            val expectedTodos = listOf(
                TodoItem("升级 Docker", TodoStatus.COMPLETED, TodoPriority.HIGH),
                TodoItem("验证容器健康", TodoStatus.IN_PROGRESS, TodoPriority.MEDIUM),
            )
            remoteTodoStore.replace(sid, expectedTodos)
            val syncedTodos = withTimeout(5_000) { todoFlow.first { it.size == 2 } }
            assertEquals(expectedTodos, syncedTodos)

            // 4. 远端排队消息（enqueue -> pending -> remove）实时同步
            val pendingFlow = switchCommands.pending(sid)
            assertTrue(switchCommands.enqueue(sid, listOf(ChatMessagePart.Text("排队消息 111"))))
            val queued = withTimeout(5_000) { pendingFlow.first { it.isNotEmpty() } }
            assertEquals(1, queued.size)
            assertTrue(queued.first().preview.contains("111"))
            assertTrue(switchCommands.removePending(sid, queued.first().id))
            val emptied = withTimeout(5_000) { pendingFlow.first { it.isEmpty() } }
            assertTrue(emptied.isEmpty())

            // 5. SSE 断线重连发出 Invalidate(ALL) 时，当前被观察会话自动收到时间线重载通知
            val watcher = switchInteractions.attach(sid)!!
            try {
                withTimeout(5_000) {
                    while (!remotePerms.hasInteractionHost(sid)) kotlinx.coroutines.delay(30)
                }
                val reloadDeferred = async {
                    withTimeout(5_000) { switchTimeline.updates.first { it.sessionId == sid } }
                }
                kotlinx.coroutines.delay(100)
                remoteServer.httpServer.eventBus.publish(ServerEvent.Invalidate(InvalidateScopes.ALL))
                val reload = reloadDeferred.await()
                assertEquals(sid, reload.sessionId)
            } finally {
                watcher.close()
            }

            router.switchToLocal()
        } finally {
            remoteServer.close()
            localServer.close()
            localDir.deleteRecursively()
            remoteDir.deleteRecursively()
            cacheDir.deleteRecursively()
        }
    }
}
