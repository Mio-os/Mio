package com.mine.mio.core.browser.cdp

import com.mine.mio.core.browser.string
import com.mine.mio.core.model.HostPlatform
import java.io.BufferedReader
import java.io.Closeable
import java.io.File
import java.io.InputStreamReader
import java.nio.charset.StandardCharsets
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient

/**
 * 托管无头 Chromium 进程管理器：
 * - 单实例按需懒启动，持久化 `--user-data-dir`（保留登录态与 Cookie）；
 * - Windows / Linux 默认全程 `--headless=new`（或 `chrome-headless-shell` 原生无头），零桌面弹窗；
 * - 优雅停机（`Browser.close` + 进程树强杀兜底）与 JVM ShutdownHook 双保险，杜绝僵尸进程。
 */
class CdpBrowserProcessManager(
    val runtime: ManagedChromiumRuntime,
    private val profileDir: File,
    private val httpClient: OkHttpClient,
    private val platform: HostPlatform = HostPlatform.detectJvm(),
) : Closeable {

    private val mutex = Mutex()

    @Volatile
    private var process: Process? = null

    @Volatile
    private var connection: CdpConnection? = null

    @Volatile
    var browserUserAgent: String = ""
        private set

    private val shutdownHook = Thread { closeQuietly() }

    init {
        runCatching { Runtime.getRuntime().addShutdownHook(shutdownHook) }
    }

    val isRunning: Boolean
        get() = process?.isAlive == true && connection?.isClosed == false

    suspend fun ensureConnected(): CdpConnection {
        connection?.takeIf { !it.isClosed && process?.isAlive == true }?.let { return it }
        return mutex.withLock {
            connection?.takeIf { !it.isClosed && process?.isAlive == true }?.let { return@withLock it }
            terminateCurrentLocked()
            launchAndConnectLocked()
        }
    }

    suspend fun shutdownBrowser() {
        mutex.withLock {
            val conn = connection
            if (conn != null && !conn.isClosed) {
                withTimeoutOrNull(1_200L) {
                    runCatching { conn.send("Browser.close", timeoutMs = 1_000L) }
                }
            }
            terminateCurrentLocked()
        }
    }

    override fun close() {
        runCatching { Runtime.getRuntime().removeShutdownHook(shutdownHook) }
        closeQuietly()
    }

    private fun closeQuietly() {
        runCatching { connection?.close() }
        connection = null
        val proc = process
        process = null
        if (proc != null) killProcessTree(proc)
    }

    private suspend fun launchAndConnectLocked(): CdpConnection = withContext(Dispatchers.IO) {
        val binaryPath = runtime.ensureReady()
        profileDir.mkdirs()
        val args = buildLaunchArgs(binaryPath, profileDir, platform)
        val pb = ProcessBuilder(args).redirectErrorStream(true)
        val proc = pb.start()
        val wsDeferred = CompletableDeferred<String>()
        val stderrBuffer = StringBuilder()

        val readerThread = Thread(
            {
                try {
                    BufferedReader(InputStreamReader(proc.inputStream, StandardCharsets.UTF_8)).use { reader ->
                        while (true) {
                            val line = reader.readLine() ?: break
                            if (stderrBuffer.length < 4096) {
                                stderrBuffer.append(line).append('\n')
                            }
                            if (!wsDeferred.isCompleted) {
                                WS_URL_REGEX.find(line)?.groupValues?.getOrNull(1)?.let { wsUrl ->
                                    wsDeferred.complete(wsUrl)
                                }
                            }
                        }
                    }
                } catch (err: Throwable) {
                    if (stderrBuffer.length < 4096) {
                        stderrBuffer.append("[stderr reader] ").append(err.message ?: err.javaClass.simpleName).append('\n')
                    }
                } finally {
                    if (!wsDeferred.isCompleted) {
                        wsDeferred.completeExceptionally(
                            IllegalStateException(ManagedChromiumRuntime.diagnoseLaunchFailure(stderrBuffer.toString())),
                        )
                    }
                }
            },
            "mio-cdp-stderr",
        ).apply { isDaemon = true; start() }

        val wsUrl = try {
            withTimeoutOrNull(15_000L) { wsDeferred.await() }
                ?: throw IllegalStateException(
                    ManagedChromiumRuntime.diagnoseLaunchFailure(stderrBuffer.toString()),
                )
        } catch (t: Throwable) {
            killProcessTree(proc)
            readerThread.interrupt()
            throw t
        }

        val conn = try {
            CdpConnection.connect(httpClient, wsUrl, timeoutMs = 10_000L)
        } catch (t: Throwable) {
            killProcessTree(proc)
            throw t
        }

        val version = runCatching { conn.send("Browser.getVersion", timeoutMs = 3_000L) }.getOrNull()
        val ua = version?.string("userAgent").orEmpty().replace("HeadlessChrome/", "Chrome/")
        if (ua.isNotBlank()) browserUserAgent = ua

        process = proc
        connection = conn
        conn
    }

    private fun terminateCurrentLocked() {
        runCatching { connection?.close() }
        connection = null
        val proc = process
        process = null
        if (proc != null) killProcessTree(proc)
    }

    companion object {
        private val WS_URL_REGEX = Regex("""DevTools listening on (ws://\S+)""")

        internal fun buildLaunchArgs(
            binaryPath: String,
            profileDir: File,
            platform: HostPlatform,
        ): List<String> = buildList {
            add(binaryPath)
            if (!ManagedChromiumRuntime.isHeadlessShellBinary(binaryPath)) {
                add("--headless=new")
            }
            add("--remote-debugging-port=0")
            add("--remote-allow-origins=*")
            add("--user-data-dir=${profileDir.absolutePath}")
            add("--no-first-run")
            add("--no-default-browser-check")
            add("--disable-background-networking")
            add("--disable-sync")
            add("--disable-default-apps")
            add("--disable-extensions")
            add("--disable-crash-reporter")
            add("--disable-breakpad")
            add("--disable-dev-shm-usage")
            add("--disable-blink-features=AutomationControlled")
            add("--window-size=1280,800")
            if (platform == HostPlatform.LINUX) {
                add("--disable-gpu")
                add("--no-sandbox")
                add("--disable-setuid-sandbox")
            }
            add("about:blank")
        }

        private fun killProcessTree(proc: Process) {
            val children = runCatching {
                proc.toHandle().descendants().toList()
            }.getOrDefault(emptyList())
            children.forEach { child -> runCatching { child.destroyForcibly() } }
            runCatching { proc.destroy() }
            runCatching {
                if (!proc.waitFor(1_500L, TimeUnit.MILLISECONDS)) {
                    proc.destroyForcibly()
                    proc.waitFor(1_500L, TimeUnit.MILLISECONDS)
                }
            }
            children.forEach { child ->
                runCatching { child.onExit().get(1_500L, TimeUnit.MILLISECONDS) }
            }
        }
    }
}
