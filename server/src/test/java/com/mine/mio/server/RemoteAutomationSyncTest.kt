package com.mine.mio.server

import com.mine.mio.core.automation.di.automationModule
import com.mine.mio.core.automation.engine.AutomationDeliverBus
import com.mine.mio.core.automation.trigger.TimeTriggerEngine
import com.mine.mio.core.domain.repository.AutomationCreateResult
import com.mine.mio.core.domain.repository.AutomationRepository
import com.mine.mio.core.domain.repository.AutomationScopeResult
import com.mine.mio.core.domain.repository.PresetRepository
import com.mine.mio.core.domain.repository.SessionRepository
import com.mine.mio.core.model.AgentConfigOverrides
import com.mine.mio.core.model.AutomationRecipe
import com.mine.mio.core.model.AutomationRun
import com.mine.mio.core.model.AutomationRunStatus
import com.mine.mio.core.model.AutomationTarget
import com.mine.mio.core.model.AutomationTask
import com.mine.mio.core.model.AutomationTrigger
import com.mine.mio.core.model.ChatSession
import com.mine.mio.core.model.DEFAULT_ASSISTANT_ID
import com.mine.mio.core.model.DispatchMode
import com.mine.mio.core.model.SessionConfig
import com.mine.mio.core.model.TavernPreset
import com.mine.mio.core.remote.BackendRouter
import com.mine.mio.core.remote.InMemoryServerNodeStore
import com.mine.mio.core.remote.RemoteApiException
import com.mine.mio.core.server.api.ServerNodeProfile
import com.mine.mio.core.server.api.ServerProtocol
import java.io.File
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.OkHttpClient
import org.junit.jupiter.api.io.TempDir
import org.koin.core.qualifier.named
import org.koin.dsl.koinApplication
import org.koin.dsl.module

// 远端模式自动化全链路回归：
// 验证 AutomationTask 序列化/反序列化、列表拉取不卡骨架、会话创建带绑定、复制、范围修改、绑定单字段修改与删除。
class RemoteAutomationSyncTest {

    private val http = OkHttpClient.Builder()
        .connectTimeout(5, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .build()

    @Test
    fun `remote automation list, configBase, createWithBindings, copy, scope, binding, and delete round-trip`(@TempDir tempDir: File) = runBlocking {
        val token = "auto-e2e-token"
        val options = ServerLaunchOptions(
            dataDir = tempDir,
            host = "127.0.0.1",
            port = 0,
            explicitToken = token,
            explicitName = "LinuxAutoNode",
        )

        HeadlessMioServer.start(options).use { server ->
            val sessions = server.koin.get<SessionRepository>()
            sessions.upsert(ChatSession(id = "sess-auto", assistantId = DEFAULT_ASSISTANT_ID, title = "自动化会话"))

            val node = ServerNodeProfile(
                id = "node-auto",
                name = "LinuxAutoNode",
                baseUrl = "http://127.0.0.1:${server.actualPort()}",
                token = token,
            )
            val store = InMemoryServerNodeStore(listOf(node))
            val router = BackendRouter(
                localClientLazy = lazy { error("should not touch local backend") },
                nodeStore = store,
                cacheRoot = File(tempDir, "remote-cache"),
                httpClientProvider = { http },
            )
            try {
                val switched = router.switchToRemote(node)
                assertTrue(switched.isSuccess, "switchToRemote failed: ${switched.exceptionOrNull()}")
                val remoteAuto = router.socket.automation.automations

                // 1. 拉取初始任务列表（至少应能正常解码不抛 SerializationException、不永久卡骨架）
                val initialList = remoteAuto.tasks.first()
                assertNotNull(initialList)

                // 2. 读取会话配置基线（非 null）
                val baseline = remoteAuto.observeConfigBase("SESSION", "sess-auto").first()
                assertNotNull(baseline)

                // 3. 在指定会话下创建带绑定的新自动化任务
                val draft = AutomationTask(
                    id = "task-remote-1",
                    title = "云端测试规则",
                    enabled = true,
                    triggers = listOf(AutomationTrigger.Rounds(3)),
                    anchorType = "SESSION",
                    anchorId = "sess-auto",
                    recipe = AutomationRecipe(userInput = "总结本轮", mode = DispatchMode.SILENT),
                )
                val overrides = AgentConfigOverrides(
                    JsonObject(mapOf(SessionConfig::chatModelId.name to JsonPrimitive("model-override"))),
                )
                val created = remoteAuto.createWithBindings(draft, overrides, DEFAULT_ASSISTANT_ID)
                assertEquals(AutomationCreateResult.CREATED, created)

                val fetched = remoteAuto.getById("task-remote-1")
                assertNotNull(fetched)
                assertEquals("云端测试规则", fetched.title)
                assertEquals("SESSION", fetched.anchorType)
                assertEquals("sess-auto", fetched.anchorId)
                assertEquals("model-override", fetched.bindingOverrides.fields[SessionConfig::chatModelId.name]?.let {
                    ServerProtocol.json.decodeFromString<String>(it.toString())
                })

                // 4. 修改单个绑定字段（覆盖后清空）
                remoteAuto.updateBinding("task-remote-1", SessionConfig::chatModelId) { it.copy(chatModelId = "model-2") }
                assertEquals("model-2", remoteAuto.getById("task-remote-1")?.modelId)
                remoteAuto.updateBinding("task-remote-1", SessionConfig::chatModelId, null)

                // 5. 修改作用域为全局
                val scoped = remoteAuto.setScope("task-remote-1", AutomationTarget.All)
                assertEquals(AutomationScopeResult.APPLIED, scoped)
                assertEquals("GLOBAL", remoteAuto.getById("task-remote-1")?.anchorType)

                // 6. 复制与删除
                remoteAuto.copyTask("task-remote-1", "云端副本")
                remoteAuto.delete("task-remote-1")
                assertEquals(null, remoteAuto.getById("task-remote-1"))

                // 7. 远端手动运行一次（ManualAutomation -> POST /automations/{id}/run）：
                //    服务端创建子执行会话，不经手机本地 SessionForker（不抛 forkWindow is server-internal）
                server.koin.get<PresetRepository>().upsert(TavernPreset(id = "preset-auto", name = "自动预设"))
                val runnable = AutomationTask(
                    id = "task-manual-run",
                    title = "云端手动触发规则",
                    enabled = true,
                    triggers = listOf(AutomationTrigger.Rounds(1)),
                    anchorType = "SESSION",
                    anchorId = "sess-auto",
                    recipe = AutomationRecipe(userInput = "执行手动检查", mode = DispatchMode.SILENT),
                )
                val runnableOverrides = AgentConfigOverrides(
                    JsonObject(mapOf(SessionConfig::presetId.name to JsonPrimitive("preset-auto"))),
                )
                assertEquals(
                    AutomationCreateResult.CREATED,
                    remoteAuto.createWithBindings(runnable, runnableOverrides, DEFAULT_ASSISTANT_ID),
                )
                val childSessionId = withTimeout(5_000) {
                    router.socket.automation.manualAutomation.start("task-manual-run", "sess-auto")
                }
                assertTrue(childSessionId.isNotBlank())
                assertNotNull(router.socket.chat.sessions.getById(childSessionId))

                val missingEx = assertFailsWith<RemoteApiException> {
                    router.socket.automation.manualAutomation.start("missing-task-id", "sess-auto")
                }
                assertEquals(400, missingEx.statusCode)

                // 8. 服务端后台投递与后台执行错误经 SSE 实时推送至远端客户端
                val deliveredDeferred = async {
                    withTimeout(5_000) {
                        router.socket.automation.resultNotices.updatedSessions.first { it == "sess-auto" }
                    }
                }
                val errorFlow = remoteAuto.observeExecutionError("sess-auto")
                assertEquals(null, withTimeout(5_000) { errorFlow.first() })
                val errorDeferred = async {
                    withTimeout(5_000) {
                        errorFlow.first { it == "云端后台执行失败" }
                    }
                }
                server.koin.get<AutomationDeliverBus>().resultSaved("sess-auto")
                server.koin.get<AutomationRepository>().recordRun(
                    AutomationRun(
                        taskId = "task-manual-run",
                        sessionId = "sess-auto",
                        startedAt = System.currentTimeMillis(),
                        finishedAt = System.currentTimeMillis(),
                        status = AutomationRunStatus.FAILED,
                        error = "云端后台执行失败",
                    ),
                )
                assertEquals("sess-auto", deliveredDeferred.await())
                assertEquals("云端后台执行失败", errorDeferred.await())
            } finally {
                router.current.close()
            }
        }
    }

    @Test
    fun `local automation module qualifier isolates TimeTriggerEngine from switchable remote repository`() = runBlocking {
        var remoteTouched = false
        var localTouched = false
        val localRepo = object : AutomationRepository {
            override val tasks: Flow<List<AutomationTask>>
                get() {
                    localTouched = true
                    return flowOf(emptyList())
                }
            override suspend fun getById(id: String): AutomationTask? = null
            override suspend fun upsert(task: AutomationTask) = Unit
            override fun observeConfigBase(anchorType: String, anchorId: String) = flowOf(null)
            override suspend fun createWithBindings(task: AutomationTask, overrides: AgentConfigOverrides, sessionAssistantId: String?) =
                AutomationCreateResult.CREATED
            override suspend fun copyTask(id: String, title: String) = Unit
            override suspend fun setScope(id: String, target: AutomationTarget) = AutomationScopeResult.APPLIED
            override suspend fun claimRounds(task: AutomationTask, sessionId: String, turns: List<Long>, threshold: Int) = false
            override suspend fun advanceSchedule(task: AutomationTask, nextFireAt: Long?, firedAt: Long?) = false
            override suspend fun delete(id: String) = Unit
            override fun observeExecutionError(sessionId: String) = flowOf(null)
            override suspend fun recordRun(run: AutomationRun) = Unit
            override suspend fun deleteByAnchor(anchorId: String) = Unit
            override suspend fun sweepRuns(cutoff: Long) = Unit
        }
        val remoteRepo = object : AutomationRepository by localRepo {
            override val tasks: Flow<List<AutomationTask>>
                get() {
                    remoteTouched = true
                    return flowOf(emptyList())
                }
        }
        val app = koinApplication {
            modules(
                module {
                    single<AutomationRepository>(named("local_backend")) { localRepo }
                    single<AutomationRepository> { remoteRepo }
                },
                automationModule(named("local_backend")),
            )
        }
        try {
            val engine = app.koin.get<TimeTriggerEngine>()
            engine.tickNow()
            assertTrue(localTouched, "TimeTriggerEngine must read local_backend repository")
            assertTrue(!remoteTouched, "TimeTriggerEngine must never poll switchable/remote repository")
        } finally {
            app.close()
        }
    }
}
