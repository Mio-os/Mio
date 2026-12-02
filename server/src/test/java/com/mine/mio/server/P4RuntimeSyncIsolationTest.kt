package com.mine.mio.server

import com.mine.mio.core.assembly.embeddedMioClientFromKoin
import com.mine.mio.core.domain.repository.SettingsRepository
import com.mine.mio.core.domain.repository.UserProfileRepository
import com.mine.mio.core.domain.tool.BackgroundJobSnapshot
import com.mine.mio.core.domain.tool.JobArtifact
import com.mine.mio.core.domain.tool.JobKind
import com.mine.mio.core.domain.tool.JobProvider
import com.mine.mio.core.domain.tool.McpConnectionState
import com.mine.mio.core.domain.tool.MutableBackgroundJobCenter
import com.mine.mio.core.domain.tool.VercelGatewayResult
import com.mine.mio.core.model.ColorMode
import com.mine.mio.core.model.McpServer
import com.mine.mio.core.model.McpTransport
import com.mine.mio.core.model.SessionConfig
import com.mine.mio.core.model.ThemeSettings
import com.mine.mio.core.remote.BackendRouter
import com.mine.mio.core.remote.InMemoryServerNodeStore
import com.mine.mio.core.remote.SwitchableSettingsRepository
import com.mine.mio.core.server.api.LOCAL_NODE_ID
import com.mine.mio.core.server.api.ServerNodeProfile
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.io.TempDir

/**
 * 全量运行时同步端到端隔离回归测试：
 * 启动本机 + 云端双真实 HeadlessMioServer，验证后台任务中心、运行中自动化、用户资料（含头像）、
 * 工具目录、Vercel 网关、会话权限环境与工作区来源检查、MCP 运行时探测与 OAuth 全部按节点彻底隔离。
 */
class P4RuntimeSyncIsolationTest {

    @Test
    fun `runtime sync backends isolate strictly between local and remote nodes`(@TempDir tempDir: File) = runBlocking {
        val localDir = File(tempDir, "local")
        val remoteDir = File(tempDir, "remote")
        val cacheDir = File(tempDir, "cache")

        val localServer = HeadlessMioServer.start(
            ServerLaunchOptions(localDir, host = "127.0.0.1", port = 0, explicitToken = "tok-local", explicitName = "local-node"),
        )
        val remoteServer = HeadlessMioServer.start(
            ServerLaunchOptions(remoteDir, host = "127.0.0.1", port = 0, explicitToken = "tok-remote", explicitName = "remote-node"),
        )
        localServer.use { _ ->
            remoteServer.use { _ ->
                val remotePort = remoteServer.actualPort()
                val localKoin = localServer.koin
                val remoteKoin = remoteServer.koin

                val localClient = embeddedMioClientFromKoin(localKoin, nodeId = LOCAL_NODE_ID)
                val router = BackendRouter(
                    localClient = localClient,
                    nodeStore = InMemoryServerNodeStore(),
                    cacheRoot = cacheDir,
                )
                val socket = router.socket

                val localProfile = localKoin.get<UserProfileRepository>()
                val localClientSettings = fakeClientSettings(localProfile)
                val switchJobs = socket.agent.backgroundJobs
                val switchPresentation = socket.agent.presentation
                val switchSettings = SwitchableSettingsRepository(localClientSettings, router)
                val switchCatalog = socket.tools.toolCatalog
                val switchVercel = socket.tools.vercelGateway
                val switchMcpReg = socket.tools.mcpToolRegistry
                val switchMcpOAuth = socket.tools.mcpOAuth
                val switchPermEnv = socket.tools.permissionEnvironments
                val switchWsSources = socket.tools.workspaceSources
                val switchToolSettings = socket.tools.toolSettings
                val switchWorkEnvs = socket.assets.workEnvs
                val switchWorkEnvFiles = socket.assets.workEnvFiles

                // 本机先挂一个本机后台任务 + 设定本机资料
                val localJobState = MutableStateFlow(
                    listOf(
                        BackgroundJobSnapshot(
                            id = "local-job-1",
                            command = "echo local",
                            state = "running",
                            startedAt = 1000L,
                            kind = JobKind.SHELL,
                            title = "本机任务",
                        ),
                    ),
                )
                val localProviderReg = localKoin.get<MutableBackgroundJobCenter>().registerProvider(
                    fakeJobProvider(JobKind.SHELL, localJobState),
                )
                localProfile.setProfileName("本机用户")
                localProfile.setProfilePersona("本机人设")

                // 远端挂一个远端后台任务（含产物与日志、可取消）
                val remoteCancelled = CopyOnWriteArrayList<String>()
                val remoteJobState = MutableStateFlow(
                    listOf(
                        BackgroundJobSnapshot(
                            id = "remote-job-1",
                            command = "python train.py",
                            state = "running",
                            startedAt = 2000L,
                            kind = JobKind.SHELL,
                            title = "云端训练任务",
                            artifacts = listOf(JobArtifact("file", "/work/out.log", "输出日志")),
                        ),
                    ),
                )
                val remoteProviderReg = remoteKoin.get<MutableBackgroundJobCenter>().registerProvider(
                    fakeJobProvider(
                        kind = JobKind.SHELL,
                        state = remoteJobState,
                        outputs = mapOf("remote-job-1" to "epoch=1 loss=0.12"),
                        onCancel = { id ->
                            remoteCancelled += id
                            remoteJobState.value = remoteJobState.value.map {
                                if (it.id == id) it.copy(state = "cancelled", finishedAt = 2500L) else it
                            }
                        },
                    ),
                )

                try {
                    // 切到远端节点
                    val switched = router.switchToRemote(
                        ServerNodeProfile(
                            id = "node-remote",
                            name = "云端节点",
                            baseUrl = "http://127.0.0.1:$remotePort",
                            token = "tok-remote",
                        ),
                    )
                    assertTrue(switched.isSuccess, "switchToRemote failed: ${switched.exceptionOrNull()}")

                    // 1) 后台任务中心：只看到云端任务，零串台本机任务；可读日志、可取消
                    awaitUntil { switchJobs.jobs.value.any { it.id == "remote-job-1" } }
                    assertFalse(switchJobs.jobs.value.any { it.id == "local-job-1" })
                    assertEquals("epoch=1 loss=0.12", switchJobs.readOutput("remote-job-1"))
                    switchJobs.cancel("remote-job-1")
                    awaitUntil {
                        "remote-job-1" in remoteCancelled &&
                            switchJobs.jobs.value.firstOrNull { it.id == "remote-job-1" }?.state == "cancelled"
                    }

                    // 2) 运行中自动化流在远端节点可用（初始为空）
                    assertEquals(emptyList(), switchPresentation.activeAutomationRuns.value)

                    // 3) 用户资料与头像完全走远端，客户端外观偏好仍留本机
                    switchSettings.setProfileName("云端用户")
                    switchSettings.setProfilePersona("云端人设")
                    val avatarSrc = File(tempDir, "avatar_upload.jpg").apply { writeBytes(byteArrayOf(1, 2, 3, 4, 5)) }
                    switchSettings.setProfileAvatar(avatarSrc.absolutePath)
                    switchSettings.setColorMode(ColorMode.Dark)

                    val remoteProfile = remoteKoin.get<UserProfileRepository>().userProfile.first()
                    assertEquals("云端用户", remoteProfile.name)
                    assertEquals("云端人设", remoteProfile.persona)
                    assertTrue(remoteProfile.avatar.isNotBlank() && File(remoteProfile.avatar).isFile)
                    assertEquals(listOf<Byte>(1, 2, 3, 4, 5), File(remoteProfile.avatar).readBytes().toList())
                    assertEquals("本机用户", localProfile.userProfile.first().name)
                    assertEquals("本机人设", localProfile.userProfile.first().persona)
                    assertEquals(ColorMode.Dark, localClientSettings.themeSettings.first().colorMode)
                    awaitUntil { switchSettings.userProfileSnapshot().name == "云端用户" }
                    val clientCachedAvatar = switchSettings.userProfileSnapshot().avatar
                    assertTrue(clientCachedAvatar.isNotBlank() && File(clientCachedAvatar).isFile)

                    // 4) 工具目录：拉取到远端真实工具集合
                    val remoteTools = switchCatalog.currentTools()
                    assertTrue(remoteTools.isNotEmpty(), "remote ToolCatalog should not be empty")
                    assertNotNull(remoteTools.firstOrNull { it.definition.name == "search_tools" })

                    // 5) Vercel Gateway：远端未配 Key 返回 NOT_CONFIGURED
                    assertEquals(VercelGatewayResult.Failure.NOT_CONFIGURED, switchVercel.search("test"))

                    // 6) 会话权限环境与工作区说明文档检查
                    val env = switchWorkEnvs.create("云端项目")
                    assertTrue(switchWorkEnvFiles.writeText(env.id, "AGENTS.md", "# Remote Rules\n", "UTF-8"))
                    val inspected = switchWsSources.inspect(
                        sessionId = "s-test",
                        config = SessionConfig(workenvId = env.id, workspaceContext = true),
                    )
                    assertNotNull(inspected)
                    assertTrue(inspected.instructions.any { it.first.endsWith("AGENTS.md") })
                    val permEnv = switchPermEnv.get("s-test")
                    assertNotNull(permEnv)

                    // 7) MCP 运行时探测与 OAuth 状态隔离
                    val badServer = McpServer(
                        id = "mcp-unreachable",
                        name = "Unreachable",
                        transport = McpTransport.HTTP,
                        url = "http://127.0.0.1:1/mcp",
                        enabled = true,
                    )
                    switchMcpReg.check(badServer)
                    awaitUntil { switchMcpReg.connectionStates.value["mcp-unreachable"] == McpConnectionState.Failed }
                    switchMcpReg.invalidate("mcp-unreachable")
                    awaitUntil { "mcp-unreachable" !in switchMcpReg.connectionStates.value }

                    switchToolSettings.setMcpOAuthToken("mcp-auth-1", """{"accessToken":"tok-1"}""")
                    awaitUntil { "mcp-auth-1" in switchMcpOAuth.authorizedServerIds.value }
                    switchMcpOAuth.clearToken("mcp-auth-1")
                    awaitUntil { "mcp-auth-1" !in switchMcpOAuth.authorizedServerIds.value }

                    // 切回本机：立刻回到本机任务与本机资料
                    assertTrue(router.switchToLocal().isSuccess)
                    awaitUntil { switchJobs.jobs.value.any { it.id == "local-job-1" } }
                    assertFalse(switchJobs.jobs.value.any { it.id == "remote-job-1" })
                    assertEquals("本机用户", switchSettings.userProfile.first().name)
                } finally {
                    localProviderReg.dispose()
                    remoteProviderReg.dispose()
                }
            }
        }
    }

    private fun fakeJobProvider(
        kind: JobKind,
        state: StateFlow<List<BackgroundJobSnapshot>>,
        outputs: Map<String, String> = emptyMap(),
        onCancel: (String) -> Unit = {},
    ): JobProvider = object : JobProvider {
        override val kind: JobKind = kind
        override val jobs: StateFlow<List<BackgroundJobSnapshot>> = state
        override suspend fun readOutput(id: String): String = outputs[id].orEmpty()
        override fun cancel(id: String) = onCancel(id)
    }

    private suspend fun awaitUntil(timeoutMs: Long = 5_000L, predicate: () -> Boolean) {
        withTimeout(timeoutMs) {
            while (!predicate()) delay(30L)
        }
    }

    private fun fakeClientSettings(profile: UserProfileRepository): SettingsRepository {
        val theme = MutableStateFlow(ThemeSettings())
        return java.lang.reflect.Proxy.newProxyInstance(
            SettingsRepository::class.java.classLoader,
            arrayOf(SettingsRepository::class.java),
        ) { _, method, args ->
            when (method.name) {
                "getThemeSettings" -> theme
                "themeSettingsSnapshot" -> theme.value
                "setColorMode" -> {
                    theme.value = theme.value.copy(colorMode = args[0] as ColorMode)
                    Unit
                }
                "getUserProfile" -> profile.userProfile
                "userProfileSnapshot" -> profile.userProfileSnapshot()
                else -> error("unexpected SettingsRepository call in test: ${method.name}")
            }
        } as SettingsRepository
    }
}
