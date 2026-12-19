package com.mine.mio.core.assembly

import com.mine.mio.core.automation.di.automationModule
import com.mine.mio.core.backup.BackupHostInfo
import com.mine.mio.core.backup.BackupPaths
import com.mine.mio.core.backup.di.dataBackupCoreModule
import com.mine.mio.core.browser.BrowserBackend
import com.mine.mio.core.browser.BrowserBackendRouter
import com.mine.mio.core.browser.browserTools
import com.mine.mio.core.browser.cdp.CdpBrowserBackend
import com.mine.mio.core.browser.cdp.CdpBrowserProcessManager
import com.mine.mio.core.browser.cdp.CdpGooglePlatformDeps
import com.mine.mio.core.browser.cdp.CdpWebPageFetcher
import com.mine.mio.core.browser.cdp.ManagedChromiumRuntime
import com.mine.mio.core.database.di.databaseJvmModule
import com.mine.mio.core.device.DeviceBackendRouter
import com.mine.mio.core.device.tool.deviceTools
import com.mine.mio.core.domain.coroutines.runSuspendCatching
import com.mine.mio.core.domain.media.PlatformMediaCodec
import com.mine.mio.core.network.media.JvmMediaCodec
import com.mine.mio.core.knowledge.di.knowledgeJvmModule
import com.mine.mio.core.memory.di.memoryJvmModule
import com.mine.mio.core.model.HostPlatform
import com.mine.mio.core.model.log.MineLog
import com.mine.mio.core.network.di.networkCoreModule
import com.mine.mio.core.plugin.ManagedNodeRuntime
import com.mine.mio.core.plugin.NodeJsSandboxEngine
import com.mine.mio.core.plugin.PluginJsEngine
import com.mine.mio.core.repository.di.RepositoryPaths
import com.mine.mio.core.repository.di.repositoryCoreModule
import com.mine.mio.core.repository.security.ApiKeyCipher
import com.mine.mio.core.repository.security.LocalFileAesKeyCipher
import com.mine.mio.core.runtime.HeadlessBootstrap
import com.mine.mio.core.server.api.ServerCapabilities
import com.mine.mio.core.tools.di.toolCoreModule
import com.mine.mio.core.tools.local.google.GooglePlatformDeps
import com.mine.mio.core.tools.local.google.googleTools
import com.mine.mio.core.tools.local.webgrab.HttpWebPageFetcher
import com.mine.mio.core.tools.local.webgrab.WebPageFetcher
import com.mine.mio.core.tools.local.webgrab.urlContentTools
import com.mine.mio.core.workenv.WorkEnvEngine
import com.mine.mio.core.workenv.di.hostWorkEnvModule
import com.mine.mio.core.workenv.probe.ManagedRipgrepRuntime
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.util.Base64
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import org.koin.core.module.Module
import org.koin.dsl.module

/**
 * Windows / Linux 纯 JVM 节点配置（一句话声明平台、数据目录与可选托管运行时参数即可装配整套 Mio 内核）。
 */
data class DesktopNodeConfig(
    val platform: HostPlatform,
    val dataDir: File,
    val nodeName: String,
    val directAccess: Boolean = false,
    val workspaceDir: File? = null,
    val nodeBinary: String? = null,
    val browserBinary: String? = null,
    val autoProvisionRuntime: Boolean = true,
    val appVersionName: String = "mio-server",
) {
    val dbDir: File get() = File(dataDir, "databases")
    val dsDir: File get() = File(dataDir, "datastore")
    val filesDir: File get() = File(dataDir, "files")
    val cacheDir: File get() = File(dataDir, "cache")
    val noBackupDir: File get() = File(dataDir, "no-backup")
    val runtimeDir: File get() = File(dataDir, "runtime")
    val runtimeBinDir: File get() = File(runtimeDir, "bin")

    fun ensureDirectories(): BackupPaths {
        listOf(dbDir, dsDir, filesDir, cacheDir, noBackupDir, runtimeDir, runtimeBinDir).forEach { it.mkdirs() }
        return BackupPaths(
            filesDir = filesDir,
            databasesDir = dbDir,
            sharedPrefsDir = File(filesDir, "prefs"),
            datastoreDir = dsDir,
        )
    }
}

/**
 * Windows / Linux 节点一句话内核总装配（含全部持久化库、托管运行时、跨平台分流工具与 `MioServerServices`）。
 */
fun mioDesktopNodeModules(
    config: DesktopNodeConfig,
    backupPaths: BackupPaths,
    @Suppress("UNUSED_PARAMETER") dataStoreScope: CoroutineScope? = null,
): List<Module> = listOf(
    databaseJvmModule(config.dbDir),
    networkCoreModule { config.cacheDir },
    memoryJvmModule(config.dbDir),
    knowledgeJvmModule(config.dbDir, config.cacheDir),
    repositoryCoreModule(
        paths = { RepositoryPaths(config.filesDir, config.cacheDir, config.noBackupDir) },
        cipher = { p -> desktopApiKeyCipher(config.platform, p.noBackupDir) },
    ),
    dataBackupCoreModule(
        paths = { backupPaths },
        hostInfo = { BackupHostInfo(appVersionName = config.appVersionName, device = config.nodeName) },
    ),
    toolCoreModule { config.cacheDir },
    hostWorkEnvModule(
        baseDir = File(config.filesDir, "workenv"),
        skillsDir = File(config.filesDir, "skills"),
        bundledBinDir = config.runtimeBinDir,
        defaultDirectAccess = config.directAccess,
        platform = config.platform,
        defaultWorkingDir = config.workspaceDir,
    ),
    automationModule(managedScope = { get<MioCoreScopes>().runtimeScope }),
    sharedAgentRuntimeModule { config.filesDir },
    sharedPluginAndSkillModule(filesDir = { config.filesDir }, logcatReader = { emptyList() }),
    sharedCoreServicesAndToolsModule(
        filesDir = { config.filesDir },
        cacheDir = { config.cacheDir },
        platformTools = { fDir, uploadDir, cDir ->
            val deviceBackend = DeviceBackendRouter.resolve(
                platform = config.platform,
                shotDir = File(cDir, "device_screenshot"),
            )
            deviceTools(deviceBackend) +
                browserTools(get<BrowserBackend>()) +
                urlContentTools { get<WebPageFetcher>() } +
                googleTools(
                    deps = get<GooglePlatformDeps>(),
                    bases = listOf(fDir, uploadDir),
                    media = get(),
                    messages = get(),
                )
        },
    ),
    desktopPlatformRuntimeModule(config),
    sharedServerServicesModule(
        enableLinuxEnv = ServerCapabilities.WORKENV_PROOT in defaultServerCapabilitiesFor(config.platform),
    ) { File(config.filesDir, "avatars") },
)

private fun desktopPlatformRuntimeModule(config: DesktopNodeConfig): Module = module {
    single<HostPlatform> { config.platform }
    single<PlatformMediaCodec> { JvmMediaCodec }
    single {
        ManagedNodeRuntime(
            runtimeDir = config.runtimeDir,
            platform = config.platform,
            explicitBinary = config.nodeBinary,
            autoProvision = config.autoProvisionRuntime,
        )
    }
    single {
        val koin = getKoin()
        ManagedRipgrepRuntime(
            binDir = config.runtimeBinDir,
            platform = config.platform,
            autoProvision = config.autoProvisionRuntime,
            onInstalled = { koin.get<WorkEnvEngine>().probe.invalidate() },
        )
    }
    single {
        ManagedChromiumRuntime(
            runtimeDir = config.runtimeDir,
            platform = config.platform,
            explicitBinary = config.browserBinary,
            autoProvision = config.autoProvisionRuntime,
        )
    }
    single {
        val runtime: ManagedChromiumRuntime = get()
        CdpBrowserProcessManager(
            runtime = runtime,
            profileDir = File(config.filesDir, "browser-profile"),
            httpClient = get(),
            platform = config.platform,
        )
    }
    single<BrowserBackend> {
        BrowserBackendRouter.resolve(
            platform = config.platform,
            cdpBackend = {
                CdpBrowserBackend(
                    platform = config.platform,
                    processManager = get(),
                    shotDir = File(config.cacheDir, "browser-shots"),
                )
            },
        )
    }
    single {
        val manager: CdpBrowserProcessManager = get()
        CdpWebPageFetcher(
            processManager = manager,
            httpFallback = HttpWebPageFetcher(get()),
        )
    }
    single<WebPageFetcher> { get<CdpWebPageFetcher>() }
    single<GooglePlatformDeps> {
        CdpGooglePlatformDeps(
            processManager = get(),
            fetcherInstance = get(),
            tempDir = File(config.cacheDir, "google-lens"),
        )
    }
    single<PluginJsEngine> { NodeJsSandboxEngine(managedRuntime = get()) }
    single {
        val koin = getKoin()
        HeadlessBootstrap(
            providerRepo = get(), assistantRepo = get(), presetRepo = get(), sessionRepo = get(),
            selection = get(), selectionStore = get(), memoryExtraction = get(),
            automationRepo = get(), runtime = get(), subagentSupervisor = get(),
            onRuntimeReady = {
                activateHeadlessRuntime(koin) { ioScope ->
                    ioScope.launch {
                        runSuspendCatching { koin.get<ManagedNodeRuntime>().ensureReady() }
                            .onFailure { MineLog.w(DPAPI_UNPROTECT_TAG, "预热 ManagedNodeRuntime 失败", it) }
                    }
                    ioScope.launch {
                        runSuspendCatching { koin.get<ManagedRipgrepRuntime>().ensureReady() }
                            .onFailure { MineLog.w(DPAPI_UNPROTECT_TAG, "预热 ManagedRipgrepRuntime 失败", it) }
                    }
                    ioScope.launch {
                        runSuspendCatching { koin.get<ManagedChromiumRuntime>().prewarmIfNeeded() }
                            .onFailure { MineLog.w(DPAPI_UNPROTECT_TAG, "预热 ManagedChromiumRuntime 失败", it) }
                    }
                }
            },
        )
    }
}

private const val DPAPI_UNPROTECT_TAG = "DesktopApiKeyCipher"

/**
 * 桌面/服务端跨引擎兼容主密钥编解码器：
 * - 优先读既有 `keys/provider-api.key` 与 Rust 裸密钥 `api_key.key`；
 * - Windows 下若存在 Rust DPAPI 托管的 `master.key.dpapi`，按当前用户上下文解封并缓存于内存（不回落明文文件），
 *   确保 Rust `mio-server-rs` ↔ JVM `HeadlessMioServer` 双向无损互通。
 */
internal fun desktopApiKeyCipher(platform: HostPlatform, noBackupDir: File): ApiKeyCipher = LocalFileAesKeyCipher(
    keyFile = File(noBackupDir, "keys/provider-api.key"),
    fallbackFiles = listOf(File(noBackupDir, "api_key.key")),
    protectedKeyLoader = if (platform == HostPlatform.WINDOWS) {
        { unprotectWindowsDpapiKey(File(noBackupDir, "master.key.dpapi")) }
    } else {
        null
    },
)

private fun unprotectWindowsDpapiKey(dpapiFile: File): ByteArray? {
    if (!dpapiFile.isFile) return null
    val script =
        "Add-Type -AssemblyName System.Security; " +
            "\$raw = [IO.File]::ReadAllBytes(\$env:MIO_DPAPI_KEY_FILE); " +
            "\$plain = [Security.Cryptography.ProtectedData]::Unprotect(" +
            "\$raw, \$null, [Security.Cryptography.DataProtectionScope]::CurrentUser); " +
            "[Console]::Out.Write([Convert]::ToBase64String(\$plain))"
    return runCatching {
        val pb = ProcessBuilder("powershell.exe", "-NoProfile", "-NonInteractive", "-Command", script)
        pb.environment()["MIO_DPAPI_KEY_FILE"] = dpapiFile.absolutePath
        val result = runBoundedProcess(pb, timeoutMs = 10_000L)
        if (result.timedOut) {
            MineLog.w(DPAPI_UNPROTECT_TAG, "解封 master.key.dpapi 超时")
            return null
        }
        if (result.exitCode != 0) {
            MineLog.w(DPAPI_UNPROTECT_TAG, "解封 master.key.dpapi 失败（exit=${result.exitCode}）：${result.stderr}")
            return null
        }
        Base64.getDecoder().decode(result.stdout).takeIf { it.size == 32 }
    }.onFailure { err ->
        MineLog.w(DPAPI_UNPROTECT_TAG, "调用 Windows DPAPI 解封 master.key.dpapi 异常", err)
    }.getOrNull()
}

internal data class BoundedProcessResult(
    val timedOut: Boolean,
    val exitCode: Int,
    val stdout: String,
    val stderr: String,
)

// 并发排空 stdout / stderr 管道后再等待限时退出，彻底消除 stderr 写满 4KB 导致的双向管道死锁与不可达超时。
internal fun runBoundedProcess(
    pb: ProcessBuilder,
    timeoutMs: Long = 10_000L,
    maxStreamBytes: Int = 64 * 1024,
): BoundedProcessResult {
    val proc = pb.start()
    val stdoutBuf = ByteArrayOutputStream()
    val stderrBuf = ByteArrayOutputStream()
    val outThread = Thread({ drainProcessStreamBounded(proc.inputStream, stdoutBuf, maxStreamBytes) }, "dpapi-stdout").apply {
        isDaemon = true
        start()
    }
    val errThread = Thread({ drainProcessStreamBounded(proc.errorStream, stderrBuf, maxStreamBytes) }, "dpapi-stderr").apply {
        isDaemon = true
        start()
    }
    var wasInterrupted = false
    val finished = try {
        proc.waitFor(timeoutMs, TimeUnit.MILLISECONDS)
    } catch (_: InterruptedException) {
        wasInterrupted = true
        destroyProcessTreeForcibly(proc)
        false
    }
    if (!finished) {
        destroyProcessTreeForcibly(proc)
        runCatching { outThread.join(1_000L) }
        runCatching { errThread.join(1_000L) }
        if (wasInterrupted) Thread.currentThread().interrupt()
        return BoundedProcessResult(
            timedOut = true,
            exitCode = -1,
            stdout = stdoutBuf.toByteArray().toString(Charsets.UTF_8).trim(),
            stderr = stderrBuf.toByteArray().toString(Charsets.UTF_8).trim(),
        )
    }
    runCatching { outThread.join(2_000L) }
    runCatching { errThread.join(2_000L) }
    return BoundedProcessResult(
        timedOut = false,
        exitCode = proc.exitValue(),
        stdout = stdoutBuf.toByteArray().toString(Charsets.UTF_8).trim(),
        stderr = stderrBuf.toByteArray().toString(Charsets.UTF_8).trim(),
    )
}

private fun drainProcessStreamBounded(stream: InputStream, out: ByteArrayOutputStream, maxBytes: Int) {
    val buf = ByteArray(4096)
    runCatching {
        stream.use { input ->
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                val remaining = maxBytes - out.size()
                if (remaining > 0) out.write(buf, 0, minOf(n, remaining))
            }
        }
    }
}

private fun destroyProcessTreeForcibly(proc: Process) {
    runCatching { proc.toHandle().descendants().forEach { runCatching { it.destroyForcibly() } } }
    runCatching { proc.destroyForcibly() }
}
