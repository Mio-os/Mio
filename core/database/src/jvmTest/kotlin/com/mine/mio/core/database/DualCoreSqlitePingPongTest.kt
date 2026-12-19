package com.mine.mio.core.database

import androidx.room.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import com.mine.mio.core.database.db.MioDatabase
import com.mine.mio.core.database.db.standardPragmaCallback
import com.mine.mio.core.database.entity.AgentConfigEntity
import com.mine.mio.core.database.entity.AssistantEntity
import com.mine.mio.core.database.entity.SessionEntity
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.io.RandomAccessFile
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

/**
 * 双核 SQLite 真实落盘乒乓互认测试（零 Mock）：
 *   1. Rust `mio-server-rs` 冷启动建库并写入 Provider / Model / Session / Global Config → 优雅关服；
 *   2. Kotlin Room `MioDatabase` 打开**同一份 `mio.db`**，校验 Room v1 身份哈希无报错、完整读出 Rust 写入行，
 *      再由 Room 写入新 Assistant / 新 Session 及 JVM 风格 `{"presetId": null}` 解绑覆盖 → 关闭 Room；
 *   3. Rust `mio-server-rs` 重启打开**同一份 `mio.db`**，通过 HTTP 读出 Kotlin Room 写入的所有记录，
 *      且全局配置把 `presetId: null` 干净归一化为 `""`、零 500 零脏数据泄漏。
 */
class DualCoreSqlitePingPongTest {

    private val http: HttpClient = HttpClient.newBuilder()
        .connectTimeout(Duration.ofSeconds(5))
        .build()

    @Test
    fun `rust and kotlin room exchange live mio_db cleanly in both directions`(@TempDir tempDir: File) = runBlocking {
        val binary = resolveNewestRustServerBinary()
        assumeTrue(binary != null, "未找到本机 mio-server-rs 二进制，跳过双核乒乓测试")

        val dataDir = File(tempDir, "shared-mio-core").apply { mkdirs() }
        val token = "pingpong-${UUID.randomUUID()}"

        // ── Phase 1: Rust 建库并写入 ───────────────────────────────────────────
        val rs1 = startRustServer(binary!!, dataDir, token)
        try {
            assertEquals(
                200,
                sendJson(
                    "PUT",
                    "${rs1.baseUrl}/api/v1/providers/p-ping-1",
                    token,
                    """{"id":"p-ping-1","name":"RustProvider","type":"OpenAI","baseUrl":"https://api.example.com","apiKey":"sk-ping"}""",
                ).statusCode(),
            )
            assertEquals(
                200,
                sendJson(
                    "POST",
                    "${rs1.baseUrl}/api/v1/models",
                    token,
                    """{"id":"m-ping-1","wireId":"gpt-ping","name":"GPT Ping","providerId":"p-ping-1","type":"CHAT"}""",
                ).statusCode(),
            )
            assertEquals(
                200,
                sendJson(
                    "PUT",
                    "${rs1.baseUrl}/api/v1/config",
                    token,
                    """{"presetId":"builtin_zcode","compressPrecompactPercent":60,"sandboxMode":"strict","sandboxNetwork":"deny"}""",
                ).statusCode(),
            )
            assertTrue(
                sendJson(
                    "POST",
                    "${rs1.baseUrl}/api/v1/sessions/new",
                    token,
                    """{"assistantId":"a1","modelId":"m-ping-1"}""",
                ).statusCode() in setOf(200, 201),
            )
        } finally {
            stopRustServer(rs1.process, File(dataDir, "databases/mio.db"))
        }

        // ── Phase 2: Kotlin Room 直开同一份 mio.db 读写 ────────────────────────
        val dbFile = File(dataDir, "databases/mio.db")
        assertTrue(dbFile.isFile, "Rust 未产出 databases/mio.db")

        val roomDb = Room.databaseBuilder<MioDatabase>(name = dbFile.absolutePath)
            .setDriver(BundledSQLiteDriver())
            .setQueryCoroutineContext(Dispatchers.IO)
            .addMigrations(MioDatabase.MIGRATION_1_2)
            .addCallback(standardPragmaCallback())
            .build()
        try {
            val prov = roomDb.providerDao().getById("p-ping-1")
            assertNotNull(prov, "Kotlin Room 未读到 Rust 写入的 Provider")
            assertEquals("RustProvider", prov!!.name)

            val model = roomDb.modelDao().getById("m-ping-1")
            assertNotNull(model, "Kotlin Room 未读到 Rust 写入的 Model")
            assertEquals("gpt-ping", model!!.wireId)

            val sessions = roomDb.sessionDao().mainSessionIds()
            assertTrue(sessions.isNotEmpty(), "Kotlin Room 未读到 Rust 创建的会话")

            val globalRow = roomDb.agentConfigDao().get("GLOBAL", "")
            assertNotNull(globalRow, "Kotlin Room 未读到 Rust 写入的 GLOBAL agent_config")
            assertTrue(globalRow!!.overridesJson.contains("builtin_zcode"))

            // Room 侧写入新助手、新会话以及 JVM 历史风格带 null 解绑的全局覆盖
            roomDb.assistantDao().upsert(
                AssistantEntity(
                    id = "a-jvm-ping",
                    name = "JVM 回写助手",
                    avatar = "",
                    sortOrder = 9,
                ),
            )
            roomDb.sessionDao().upsert(
                SessionEntity(
                    id = "s-jvm-ping",
                    title = "JVM 回写会话",
                    assistantId = "a-jvm-ping",
                    createdAt = 1_700_000_000_000L,
                    updatedAt = 1_700_000_000_000L,
                ),
            )
            roomDb.agentConfigDao().upsert(
                AgentConfigEntity(
                    scope = "GLOBAL",
                    ownerId = "",
                    baselineJson = "{}",
                    overridesJson = """{"presetId":null,"compressPrecompactPercent":55,"sandboxMode":"off"}""",
                    updatedAt = 1_700_000_000_001L,
                ),
            )
        } finally {
            roomDb.close()
        }

        // ── Phase 3: Rust 重启打开同一份 mio.db 验真 Kotlin 写入 ───────────────
        val rs2 = startRustServer(binary, dataDir, token)
        try {
            val assistantsResp = sendJson("GET", "${rs2.baseUrl}/api/v1/assistants", token, null)
            assertEquals(200, assistantsResp.statusCode())
            assertTrue(
                assistantsResp.body().contains("a-jvm-ping") && assistantsResp.body().contains("JVM 回写助手"),
                "Rust 重启后未读到 Kotlin Room 写入的助手: ${assistantsResp.body()}",
            )

            val sessionResp = sendJson("GET", "${rs2.baseUrl}/api/v1/sessions/s-jvm-ping", token, null)
            assertEquals(200, sessionResp.statusCode(), "Rust 重启后未读到 Kotlin Room 写入的会话: ${sessionResp.body()}")
            assertTrue(sessionResp.body().contains("JVM 回写会话"))

            val cfgResp = sendJson("GET", "${rs2.baseUrl}/api/v1/config", token, null)
            assertEquals(200, cfgResp.statusCode())
            val cfgBody = cfgResp.body()
            assertFalse(
                cfgBody.contains("\"presetId\":null"),
                "Rust 读出 JVM 写入的 null 覆盖时必须剥离 null: $cfgBody",
            )
            assertTrue(cfgBody.contains("\"compressPrecompactPercent\":55"), "配置值不匹配: $cfgBody")
        } finally {
            stopRustServer(rs2.process, dbFile)
        }
    }

    private data class RunningServer(val process: Process, val baseUrl: String)

    private fun startRustServer(binary: File, dataDir: File, token: String): RunningServer {
        val pb = ProcessBuilder(
            binary.absolutePath,
            "--host", "127.0.0.1",
            "--port", "0",
            "--token", token,
            "--data-dir", dataDir.absolutePath,
            "--name", "PingPongNode",
            "--ready-json",
        )
        pb.redirectErrorStream(false)
        val proc = pb.start()
        val stderrBuf = StringBuilder()
        Thread({
            BufferedReader(InputStreamReader(proc.errorStream, Charsets.UTF_8)).useLines { lines ->
                lines.forEach { if (stderrBuf.length < 4096) stderrBuf.append(it).append('\n') }
            }
        }, "pingpong-stderr").apply { isDaemon = true; start() }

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
        } ?: error("mio-server-rs 启动失败: $stderrBuf")

        val urlMatch = Regex(""""baseUrl"\s*:\s*"([^"]+)"""").find(readyLine)
            ?: error("无法解析 baseUrl: $readyLine")
        return RunningServer(proc, urlMatch.groupValues[1])
    }

    private fun stopRustServer(proc: Process, dbFile: File) {
        proc.descendants().forEach { it.destroyForcibly() }
        proc.destroy()
        if (!proc.waitFor(3, TimeUnit.SECONDS)) {
            proc.destroyForcibly()
            proc.waitFor(2, TimeUnit.SECONDS)
        }
        // Windows TerminateProcess 后内核句柄释放与杀毒扫描存在短暂异步窗口：
        // 先等待文件句柄解锁，再用单连接完成一次 WAL 恢复检查点（重试瞬态 Windows SQLITE_IOERR_TRUNCATE=1546），
        // 避免 Room 连接池首次 configureJournalMode 撞上残余 -wal/-shm 截断竞态。
        val targets = listOf(dbFile, File("${dbFile.absolutePath}-wal"), File("${dbFile.absolutePath}-shm"))
        val deadline = System.currentTimeMillis() + 5_000L
        while (System.currentTimeMillis() < deadline) {
            val allFree = targets.all { f ->
                if (!f.exists()) true
                else runCatching {
                    RandomAccessFile(f, "rw").use { raf ->
                        val lock = raf.channel.tryLock() ?: return@use false
                        lock.release()
                        true
                    }
                }.getOrDefault(false)
            }
            if (allFree) break
            Thread.sleep(50)
        }
        if (dbFile.isFile) {
            val driver = BundledSQLiteDriver()
            var lastErr: Throwable? = null
            for (attempt in 1..15) {
                val ok = runCatching {
                    val conn = driver.open(dbFile.absolutePath)
                    try {
                        conn.prepare("PRAGMA busy_timeout = 5000").use { it.step() }
                        conn.prepare("PRAGMA wal_checkpoint(TRUNCATE)").use { it.step() }
                    } finally {
                        conn.close()
                    }
                }.onFailure { lastErr = it }.isSuccess
                if (ok) {
                    lastErr = null
                    break
                }
                Thread.sleep(100L * attempt.coerceAtMost(5))
            }
            lastErr?.let { err ->
                throw IllegalStateException("停服后 WAL 检查点恢复失败: ${err.message}", err)
            }
        }
    }

    private fun sendJson(method: String, url: String, token: String, body: String?): HttpResponse<String> {
        val b = HttpRequest.newBuilder(URI.create(url))
            .timeout(Duration.ofSeconds(10))
            .header("Authorization", "Bearer $token")
        if (body != null) {
            b.header("Content-Type", "application/json")
            b.method(method, HttpRequest.BodyPublishers.ofString(body))
        } else {
            b.method(method, HttpRequest.BodyPublishers.noBody())
        }
        return http.send(b.build(), HttpResponse.BodyHandlers.ofString())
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
        var cur: File? = File(System.getProperty("user.dir")).absoluteFile
        var repoRoot: File? = null
        while (cur != null) {
            if (File(cur, "settings.gradle.kts").isFile && File(cur, "core-rs").isDirectory) {
                repoRoot = cur
                break
            }
            cur = cur.parentFile
        }
        repoRoot ?: return null
        val targetDir = System.getenv("CARGO_TARGET_DIR")?.trim().orEmpty()
        val candidates = buildList {
            if (targetDir.isNotEmpty()) {
                add(File(targetDir, "debug/$exe"))
                add(File(targetDir, "release/$exe"))
            }
            add(File(repoRoot, "core-rs/target/debug/$exe"))
            add(File(repoRoot, "core-rs/target/release/$exe"))
            add(File(repoRoot, "out/sidecar/$sidecarName"))
        }
        return candidates.filter { it.isFile }.maxByOrNull { it.lastModified() }
    }
}
