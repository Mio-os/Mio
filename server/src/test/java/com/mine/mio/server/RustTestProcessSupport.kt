package com.mine.mio.server

import com.mine.mio.core.remote.BackendRouter
import com.mine.mio.core.remote.InMemoryServerNodeStore
import com.mine.mio.core.server.api.LOCAL_NODE_ID
import com.mine.mio.core.server.api.ServerNodeProfile
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.util.concurrent.TimeUnit
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient

@Serializable
internal data class RustReadyPayload(
    val port: Int,
    val baseUrl: String = "",
    val nodeId: String = "",
    val nodeName: String = "",
    val token: String = "",
)

/**
 * 真实 `mio-server-rs` 进程测试驱动：
 * - 自动解析 `MIO_SERVER_RS_BIN` / `CARGO_TARGET_DIR` / `core-rs/target` / `out/sidecar` 下的真实二进制；
 * - 通过 `--ready-json` 握手零轮询拿回真实随机端口与节点信息，收集 stderr 供失败直出；
 * - 关停时等待进程完全退出，确保 Windows SQLite 文件锁释放后再交由 JVM Room 同目录接管。
 */
internal class LiveRustServerProcess private constructor(
    private val process: Process,
    val baseUrl: String,
    val port: Int,
    val token: String,
    val nodeId: String,
    val nodeName: String,
    private val stderrBuffer: StringBuilder,
    private val stderrThread: Thread,
) : AutoCloseable {

    fun stderrSnapshot(): String = synchronized(stderrBuffer) { stderrBuffer.toString() }

    override fun close() {
        runCatching {
            if (process.isAlive) {
                process.destroy()
                if (!process.waitFor(3, TimeUnit.SECONDS)) {
                    process.destroyForcibly()
                    process.waitFor(3, TimeUnit.SECONDS)
                }
            }
        }
        runCatching { stderrThread.join(1_000L) }
    }

    companion object {
        private val json = Json { ignoreUnknownKeys = true }

        fun findBinary(): File {
            val isWin = System.getProperty("os.name").lowercase().contains("win")
            val exe = if (isWin) "mio-server-rs.exe" else "mio-server-rs"
            val explicit = System.getenv("MIO_SERVER_RS_BIN")?.takeIf { it.isNotBlank() }?.let(::File)
            if (explicit != null) {
                require(explicit.isFile) { "MIO_SERVER_RS_BIN 指向的文件不存在: ${explicit.absolutePath}" }
                return explicit
            }
            val cargoTarget = System.getenv("CARGO_TARGET_DIR")?.takeIf { it.isNotBlank() }?.let(::File)
            val repoRoot = findRepoRoot()

            val candidates = buildList {
                if (cargoTarget != null) {
                    add(File(cargoTarget, "debug/$exe"))
                    add(File(cargoTarget, "release/$exe"))
                }
                add(File(repoRoot, "core-rs/target/debug/$exe"))
                add(File(repoRoot, "core-rs/target/release/$exe"))
                val sidecarDir = File(repoRoot, "out/sidecar")
                if (sidecarDir.isDirectory) {
                    sidecarDir.listFiles { f -> f.isFile && f.name.startsWith("mio-server-rs") }
                        ?.forEach(::add)
                }
            }
            val hit = candidates.filter { it.isFile }.maxByOrNull { it.lastModified() }
                ?: error(
                    "未找到 mio-server-rs 可执行文件，请先运行 `cd core-rs; cargo build -p mio-server`。已查找: " +
                        candidates.joinToString { it.absolutePath },
                )
            return hit
        }

        private fun findRepoRoot(): File {
            var cur = File(System.getProperty("user.dir")).canonicalFile
            repeat(6) {
                if (File(cur, "settings.gradle.kts").isFile && File(cur, "core-rs/Cargo.toml").isFile) {
                    return cur
                }
                cur = cur.parentFile ?: return cur
            }
            return File(System.getProperty("user.dir")).canonicalFile
        }

        fun start(
            dataDir: File,
            token: String = "cross-engine-secret-token-123456",
            name: String = "CrossEngineRustNode",
            binary: File = findBinary(),
            dbPath: File? = null,
        ): LiveRustServerProcess {
            dataDir.mkdirs()
            val cmd = mutableListOf(
                binary.absolutePath,
                "--data-dir",
                dataDir.absolutePath,
                "--host",
                "127.0.0.1",
                "--port",
                "0",
                "--token",
                token,
                "--name",
                name,
                "--ready-json",
            )
            if (dbPath != null) {
                dbPath.parentFile?.mkdirs()
                cmd += "--db"
                cmd += dbPath.absolutePath
            }
            val pb = ProcessBuilder(cmd)
            pb.environment()["RUST_LOG"] = "warn"
            val proc = pb.start()
            val stderrBuf = StringBuilder()
            val stderrThread = Thread {
                runCatching {
                    BufferedReader(InputStreamReader(proc.errorStream, Charsets.UTF_8)).use { reader ->
                        while (true) {
                            val line = reader.readLine() ?: break
                            synchronized(stderrBuf) { stderrBuf.appendLine(line) }
                        }
                    }
                }
            }.apply {
                isDaemon = true
                start()
            }

            val reader = BufferedReader(InputStreamReader(proc.inputStream, Charsets.UTF_8))
            var ready: RustReadyPayload? = null
            val deadline = System.currentTimeMillis() + 15_000L
            while (System.currentTimeMillis() < deadline) {
                val line = reader.readLine() ?: break
                if (line.startsWith("MIO_READY ")) {
                    ready = json.decodeFromString<RustReadyPayload>(line.removePrefix("MIO_READY ").trim())
                    break
                }
            }
            if (ready == null) {
                val errOut = synchronized(stderrBuf) { stderrBuf.toString() }
                proc.destroyForcibly()
                error("mio-server-rs 启动握手失败（未收到 MIO_READY）：\n$errOut")
            }
            val url = ready.baseUrl.ifBlank { "http://127.0.0.1:${ready.port}" }
            return LiveRustServerProcess(
                process = proc,
                baseUrl = url,
                port = ready.port,
                token = ready.token.ifBlank { token },
                nodeId = ready.nodeId,
                nodeName = ready.nodeName.ifBlank { name },
                stderrBuffer = stderrBuf,
                stderrThread = stderrThread,
            )
        }
    }
}

internal fun createTestHttpClient(): OkHttpClient = OkHttpClient.Builder()
    .connectTimeout(5, TimeUnit.SECONDS)
    .readTimeout(20, TimeUnit.SECONDS)
    .writeTimeout(20, TimeUnit.SECONDS)
    .build()

internal suspend fun connectRouterToRust(
    rust: LiveRustServerProcess,
    cacheDir: File,
    http: OkHttpClient = createTestHttpClient(),
): BackendRouter {
    val profile = ServerNodeProfile(
        id = LOCAL_NODE_ID,
        name = rust.nodeName,
        baseUrl = rust.baseUrl,
        token = rust.token,
        lastNodeId = rust.nodeId,
    )
    val router = BackendRouter(
        localClientLazy = lazy { error("连真 Rust 测试绝不应触碰 localClientLazy") },
        nodeStore = InMemoryServerNodeStore(),
        cacheRoot = cacheDir,
        httpClientProvider = { http },
        loopbackServerProfileProvider = { profile },
    )
    router.connectLoopbackServer(profile).getOrThrow()
    return router
}
