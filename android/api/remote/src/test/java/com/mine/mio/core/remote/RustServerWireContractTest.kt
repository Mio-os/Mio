package com.mine.mio.core.remote

import com.mine.mio.core.domain.session.NewChat
import com.mine.mio.core.model.SessionConfig
import com.mine.mio.core.server.api.ApiErrorCodes
import com.mine.mio.core.server.api.ServerCapabilities
import com.mine.mio.core.server.api.ServerNodeProfile
import com.mine.mio.core.server.api.ServerProtocol
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.MethodOrderer
import org.junit.jupiter.api.Order
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInstance
import org.junit.jupiter.api.TestMethodOrder
import org.junit.jupiter.api.io.TempDir

/**
 * 真实跨语言线协议契约互测：
 * 拉起本机最新编译的真实 `mio-server-rs` 进程（零 Mock），用 Android/JVM 实际使用的
 * [RemoteMioClientFactory] + [ServerProtocol.json] 逐项解码 22+ 生产接口，并专门注入
 * `null` 解绑字段、全局配置落盘、CRUD 与错误信封，防死跨端 Schema 漂移与吞错死等。
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@TestMethodOrder(MethodOrderer.OrderAnnotation::class)
class RustServerWireContractTest {

    private val strictNoCoerceJson = Json {
        ignoreUnknownKeys = true
        coerceInputValues = false
        encodeDefaults = true
        explicitNulls = false
    }

    private var serverProcess: Process? = null
    private var baseUrl: String = ""
    private var token: String = ""
    private lateinit var dataDir: File
    private lateinit var cacheDir: File
    private lateinit var httpClient: OkHttpClient
    private lateinit var profile: ServerNodeProfile
    private lateinit var mioClient: MioClient

    @BeforeAll
    fun startRealRustServer(@TempDir tempRoot: File) {
        val binary = resolveNewestRustServerBinary()
        assumeTrue(binary != null, "未找到本机 mio-server-rs 二进制，跳过跨核真载荷互测")

        dataDir = File(tempRoot, "rust-data").apply { mkdirs() }
        cacheDir = File(tempRoot, "kotlin-cache").apply { mkdirs() }
        token = "kt-wire-contract-${UUID.randomUUID()}"

        val pb = ProcessBuilder(
            binary!!.absolutePath,
            "--host", "127.0.0.1",
            "--port", "0",
            "--token", token,
            "--data-dir", dataDir.absolutePath,
            "--name", "KotlinContractNode",
            "--ready-json",
        )
        pb.redirectErrorStream(false)
        val proc = pb.start()
        serverProcess = proc

        val stderrBuf = StringBuilder()
        Thread({
            BufferedReader(InputStreamReader(proc.errorStream, Charsets.UTF_8)).useLines { lines ->
                lines.forEach { line ->
                    if (stderrBuf.length < 4096) stderrBuf.append(line).append('\n')
                }
            }
        }, "rust-contract-stderr").apply { isDaemon = true; start() }

        val readyLine = BufferedReader(InputStreamReader(proc.inputStream, Charsets.UTF_8)).use { reader ->
            val deadline = System.currentTimeMillis() + 12_000L
            var found: String? = null
            while (System.currentTimeMillis() < deadline) {
                val line = reader.readLine() ?: break
                if (line.startsWith("MIO_READY ")) {
                    found = line.removePrefix("MIO_READY ").trim()
                    break
                }
            }
            found
        }
        checkNotNull(readyLine) {
            "mio-server-rs 启动超时或提前退出 (stderr=$stderrBuf)"
        }
        val readyObj = ServerProtocol.json.parseToJsonElement(readyLine).jsonObject
        baseUrl = readyObj["baseUrl"]!!.jsonPrimitive.content

        httpClient = RemoteHttpClient.defaultClient()
        profile = ServerNodeProfile(
            id = "rust-contract-node",
            name = "KotlinContractNode",
            baseUrl = baseUrl,
            token = token,
        )
        mioClient = RemoteMioClientFactory.build(
            profile = profile,
            cacheRoot = cacheDir,
            httpClient = httpClient,
            prewarmNow = false,
            autoStartStream = true,
        )
    }

    @AfterAll
    fun stopRealRustServer() {
        if (this::mioClient.isInitialized) {
            runCatching { mioClient.close() }
        }
        if (this::httpClient.isInitialized) {
            runCatching { httpClient.connectionPool.evictAll() }
        }
        serverProcess?.let { proc ->
            proc.descendants().forEach { runCatching { it.destroyForcibly() } }
            proc.destroy()
            if (!proc.waitFor(3, TimeUnit.SECONDS)) {
                proc.destroyForcibly()
                proc.waitFor(5, TimeUnit.SECONDS)
            }
        }
        serverProcess = null
        // Windows 下等待 OS 释放已终止子进程持有的 SQLite/WAL 句柄，避免 JUnit @TempDir 清理竞态失败
        if (this::dataDir.isInitialized) {
            val dbFiles = listOf(
                File(dataDir, "databases/mio.db"),
                File(dataDir, "databases/mio.db-wal"),
                File(dataDir, "databases/mio.db-shm"),
            )
            val deadline = System.currentTimeMillis() + 3_000L
            while (System.currentTimeMillis() < deadline) {
                val allFree = dbFiles.all { f ->
                    !f.exists() || runCatching {
                        java.io.RandomAccessFile(f, "rw").use { raf ->
                            val lock = raf.channel.tryLock() ?: return@use false
                            lock.release()
                            true
                        }
                    }.getOrDefault(false)
                }
                if (allFree) break
                Thread.sleep(25)
            }
        }
    }

    @Test
    @Order(1)
    fun `cold start info capabilities and all core remote repositories decode strictly`() = runBlocking {
        val rawHttp = RemoteHttpClient(profile, httpClient)
        val info = rawHttp.probeInfo()
        assertEquals(ServerProtocol.VERSION, info.protocolVersion)
        assertEquals("KotlinContractNode", info.name)
        assertTrue(ServerCapabilities.CORE_CHAT in info.capabilities)

        val knownCaps = setOf(
            ServerCapabilities.CORE_CHAT,
            ServerCapabilities.WORKSPACE,
            ServerCapabilities.KNOWLEDGE,
            ServerCapabilities.MEMORY,
            ServerCapabilities.SKILLS,
            ServerCapabilities.PLUGINS,
            ServerCapabilities.AUTOMATION,
            ServerCapabilities.MEDIA,
            ServerCapabilities.STATS,
            ServerCapabilities.WEB_SEARCH,
            ServerCapabilities.VOICE,
            ServerCapabilities.CREATION,
            ServerCapabilities.OBSERVABILITY_FLOW,
            ServerCapabilities.BROWSER,
            ServerCapabilities.MOBILE,
            ServerCapabilities.DEVICE,
            ServerCapabilities.LINUX_CONTAINER,
            ServerCapabilities.LINUX_CONTAINER_PROOT,
            ServerCapabilities.LOCAL_AUDIO,
            ServerCapabilities.SANDBOX,
        )
        val unknown = info.capabilities.filterNot { it in knownCaps }
        assertTrue(unknown.isEmpty(), "Rust /api/v1/info 返回了 Kotlin ServerCapabilities 未登记的能力: $unknown")
        assertFalse(
            ServerCapabilities.LINUX_CONTAINER in info.capabilities,
            "桌面无头 Rust 节点 /api/v1/info 不应宣告 linux_container 能力",
        )

        withTimeout(10_000) {
            val globalCfg = mioClient.chat.config.global()
            assertEquals(50, globalCfg.compressPrecompactPercent)
            assertEquals(75, globalCfg.compressTriggerPercent)
            assertEquals("off", globalCfg.sandboxMode)
            assertEquals("inherit", globalCfg.sandboxNetwork)

            val presets = mioClient.assets.presets.presets.first()
            val presetIds = presets.map { it.id }.toSet()
            assertTrue("builtin_default" in presetIds, "缺少 builtin_default 预设: $presetIds")
            assertTrue("builtin_zcode" in presetIds, "缺少 builtin_zcode 预设: $presetIds")
            assertTrue("builtin_memory" in presetIds, "缺少 builtin_memory 预设: $presetIds")

            val assistants = mioClient.chat.assistants.assistants.first()
            assertTrue(assistants.isNotEmpty(), "冷启动应至少播种 1 个内置助手")

            val workspaces = mioClient.assets.workspaces.workspaces.first()
            assertTrue(workspaces.isNotEmpty(), "冷启动应至少播种默认工作区")

            // 逐个拉取其余全部高频远端流：任意一处 JSON 字段漂移或吞错都会在 10s 内直接失败
            mioClient.chat.providers.providers.first()
            mioClient.chat.models.models.first()
            mioClient.chat.sessions.observeMainSessions().first()
            mioClient.assets.regexGroups.groupsWithCount.first()
            mioClient.assets.containers.containers.first()
            mioClient.assets.knowledgeBases.knowledgeBases.first()
            mioClient.automation.automations.tasks.first()
            mioClient.tools.mcpServers.servers.first()
            mioClient.tools.toolDescriptions.overrides.first()
            mioClient.tools.webSearchSettings.settings.first()
            mioClient.tools.toolCatalog.currentTools()
            mioClient.assets.skills.list()
            mioClient.assets.containerFiles.capabilities()
            mioClient.media.voiceProfiles.profiles.first()
            mioClient.media.advancedImageProfiles.profiles.first()
            mioClient.media.videoProfiles.profiles.first()
            mioClient.system.usageStats.load()
            mioClient.system.storageStats.computeStats()
            mioClient.agent.backgroundJobs.jobs.value
        }

        // 校验冷启动后核心数据库均已真实落盘
        val dbDir = File(dataDir, "databases")
        listOf("mio.db", "knowledge.db", "memory.db").forEach { name ->
            val f = File(dbDir, name)
            assertTrue(f.isFile && f.length() > 0L, "冷启动未生成有效数据库文件: ${f.absolutePath}")
        }
    }

    @Test
    fun `global config update and explicit JSON null unbind values never 500 or break strict Kotlin decoding`() = runBlocking {
        // 1. 复现并封死历史 P0：空库首次修改全局配置不得触发 agent_config.baseline_json NOT NULL 500
        mioClient.chat.config.updateGlobal { cfg ->
            cfg.copy(
                presetId = "builtin_zcode",
                compressPrecompactPercent = 60,
                sandboxMode = "strict",
                sandboxNetwork = "deny",
                autoCheckpoints = true,
            )
        }
        val updated = mioClient.chat.config.global()
        assertEquals("builtin_zcode", updated.presetId)
        assertEquals(60, updated.compressPrecompactPercent)
        assertEquals("strict", updated.sandboxMode)
        assertEquals("deny", updated.sandboxNetwork)
        assertTrue(updated.autoCheckpoints)

        // 2. 复现并封死历史 P0：显式传入 JSON null 解绑字段，Rust 返回必须归一化，且不依赖 coerceInputValues 也能通过严格解码
        val dirtyPayload = """
            {
              "presetId": null,
              "knowledgeBaseId": null,
              "containerId": null,
              "workspaceId": null,
              "defaultAssistantId": null,
              "chatModelId": null,
              "compressModelId": null,
              "compressPrecompactPercent": 50,
              "sandboxMode": "off",
              "sandboxNetwork": "inherit",
              "autoCheckpoints": false
            }
        """.trimIndent()
        val putReq = Request.Builder()
            .url("$baseUrl${ServerProtocol.API_PREFIX}/config")
            .header("Authorization", "Bearer $token")
            .put(dirtyPayload.toRequestBody("application/json; charset=utf-8".toMediaType()))
            .build()
        httpClient.newCall(putReq).execute().use { resp ->
            assertEquals(200, resp.code, "PUT /config 带 null 解绑字段不应 500: ${resp.body.string()}")
        }

        val getReq = Request.Builder()
            .url("$baseUrl${ServerProtocol.API_PREFIX}/config")
            .header("Authorization", "Bearer $token")
            .get()
            .build()
        val rawBody = httpClient.newCall(getReq).execute().use { resp ->
            assertEquals(200, resp.code)
            resp.body.string()
        }
        val strictlyDecoded = strictNoCoerceJson.decodeFromString(SessionConfig.serializer(), rawBody)
        assertEquals(com.mine.mio.core.model.BUILTIN_PRESET_ID, strictlyDecoded.presetId)
        assertEquals("", strictlyDecoded.knowledgeBaseId)
        assertEquals("", strictlyDecoded.containerId)
        assertEquals(50, strictlyDecoded.compressPrecompactPercent)
    }

    @Test
    @Order(3)
    fun `session container workspace CRUD and standard ApiError envelopes match contract`() = runBlocking {
        // 1. 会话创建 / 独立配置改写 / 重置回全局 / 重命名 / 删除
        val created = mioClient.chat.sessionSend.create(NewChat(assistantId = "", modelId = ""))
        assertNotNull(mioClient.chat.sessions.getById(created.id))
        mioClient.chat.sessions.updateConfig(created.id) { cur ->
            (cur ?: SessionConfig()).copy(compressPrecompactPercent = 65)
        }
        assertEquals(65, mioClient.chat.sessions.getById(created.id)?.config?.compressPrecompactPercent)
        mioClient.chat.sessions.resetConfigToGlobal(created.id)
        mioClient.chat.sessions.rename(created.id, "契约回归会话")
        assertEquals("契约回归会话", mioClient.chat.sessions.getById(created.id)?.title)
        mioClient.chat.sessions.delete(created.id)

        // 2. 桌面无头非容器节点：POST /api/v1/containers 必返 501 NOT_IMPLEMENTED；宿主目录根浏览仍正常可用
        val createEx = assertFailsWith<RemoteApiException> {
            mioClient.assets.containers.create("契约测试环境")
        }
        assertEquals(501, createEx.statusCode)
        assertEquals(ApiErrorCodes.NOT_IMPLEMENTED, createEx.code)
        val roots = mioClient.assets.hostFs.browseRoots("")
        assertTrue(roots.roots.isNotEmpty(), "宿主目录浏览根不应为空")

        // 3. 标准错误信封校验（401 UNAUTHORIZED & 404 NOT_FOUND）
        val badAuthClient = RemoteHttpClient(profile.copy(token = "wrong-token"), httpClient)
        val unauthEx = assertFailsWith<RemoteApiException> {
            badAuthClient.get<SessionConfig>("/config")
        }
        assertEquals(401, unauthEx.statusCode)
        assertEquals(ApiErrorCodes.UNAUTHORIZED, unauthEx.code)

        val rawHttp = RemoteHttpClient(profile, httpClient)
        val notFoundEx = assertFailsWith<RemoteApiException> {
            rawHttp.get<SessionConfig>("/sessions/nonexistent-contract-session-id")
        }
        assertEquals(404, notFoundEx.statusCode)
        assertEquals(ApiErrorCodes.NOT_FOUND, notFoundEx.code)
    }

    private fun resolveNewestRustServerBinary(): File? {
        val envOverride = System.getenv("MIO_SIDECAR_BIN")?.trim().orEmpty()
        if (envOverride.isNotEmpty()) {
            val f = File(envOverride)
            if (f.isFile) return f
        }
        val isWin = System.getProperty("os.name").lowercase().contains("win")
        val exe = if (isWin) "mio-server-rs.exe" else "mio-server-rs"
        val sidecarName = if (isWin) "mio-server-rs-x86_64-pc-windows-msvc.exe" else "mio-server-rs"
        val repoRoot = findRepoRoot() ?: return null
        val targetDir = System.getenv("CARGO_TARGET_DIR")?.trim().orEmpty()

        val candidates = buildList {
            if (targetDir.isNotEmpty()) {
                add(File(targetDir, "debug/$exe"))
                add(File(targetDir, "release/$exe"))
            }
            add(File(repoRoot, "core/target/debug/$exe"))
            add(File(repoRoot, "core/target/release/$exe"))
            add(File(repoRoot, "out/sidecar/$sidecarName"))
        }
        return candidates.filter { it.isFile }.maxByOrNull { it.lastModified() }
    }

    private fun findRepoRoot(): File? {
        var cur: File? = File(System.getProperty("user.dir")).absoluteFile
        while (cur != null) {
            if (File(cur, "android/settings.gradle.kts").isFile && File(cur, "core/Cargo.toml").isFile) {
                return cur
            }
            cur = cur.parentFile
        }
        return null
    }
}
