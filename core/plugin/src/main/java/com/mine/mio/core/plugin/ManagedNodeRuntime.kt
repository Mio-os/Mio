package com.mine.mio.core.plugin

import com.mine.mio.core.model.HostPlatform
import com.mine.mio.core.model.deleteTreeNoFollow
import com.mine.mio.core.model.log.MineLog
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.URI
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.job
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import com.mine.mio.core.domain.coroutines.runSuspendCatching

/**
 * 托管 Node.js 运行时状态：供服务端启动日志与诊断观测。
 */
data class ManagedNodeState(
    val phase: Phase = Phase.IDLE,
    val binaryPath: String? = null,
    val version: String? = null,
    val detail: String = "",
) {
    enum class Phase { IDLE, PROVISIONING, READY, FAILED }
}

/**
 * 跨平台自托管 Node.js 22.13+ 解析与自动安装器（Windows / Linux 纯 JVM 宿主用）：
 * 1. 优先复用显式指定路径（--node-bin / MIO_NODE_BIN）；
 * 2. 其次复用私有目录已安装的托管版（runtimeDir/node/v22.15.0-...）；
 * 3. 其次探测系统 PATH 中的 node，仅接受 >= 22.13.0（支持正式 --permission 沙箱参数）；
 * 4. 均不可用且 autoProvision=true 时，自动下载官方/镜像便携版并原子落盘，零用户配置开箱即用。
 */
class ManagedNodeRuntime(
    private val runtimeDir: File,
    private val platform: HostPlatform = HostPlatform.detectJvm(),
    private val arch: String = System.getProperty("os.arch").orEmpty(),
    private val explicitBinary: String? = null,
    private val autoProvision: Boolean = true,
    private val mirrors: List<String> = defaultMirrors(),
    private val pathEnvProvider: () -> String = { System.getenv("PATH").orEmpty() },
    private val versionProber: (File) -> String? = ::probeNodeVersion,
    private val downloader: suspend (url: String, dest: File) -> Unit = { url, dest -> downloadFile(url, dest) },
) {
    private val mutex = Mutex()
    private val _state = MutableStateFlow(ManagedNodeState())
    val state: StateFlow<ManagedNodeState> = _state.asStateFlow()

    @Volatile
    private var cachedBinary: String? = null

    suspend fun ensureReady(): String {
        cachedBinary?.let { path ->
            if (File(path).isFile) return path
        }
        return mutex.withLock {
            cachedBinary?.let { path ->
                if (File(path).isFile) return@withLock path
            }
            resolveOrProvision().also { cachedBinary = it }
        }
    }

    private suspend fun resolveOrProvision(): String = withContext(Dispatchers.IO) {
        // 1. 显式路径（CLI / 环境变量）
        val explicit = explicitBinary?.trim()?.takeIf { it.isNotEmpty() }
        if (explicit != null) {
            val file = File(explicit)
            val ver = file.takeIf { it.isFile }?.let(versionProber)
            if (ver != null && isVersionSupported(ver)) {
                return@withContext markReady(file.absolutePath, ver, "显式指定")
            }
            throw PluginSandboxException(
                "指定的 Node.js 不可用或版本低于 $MIN_VERSION_TEXT（$explicit，检测到：${ver ?: "无法执行"}）",
            )
        }

        // 2. 已有私有托管版本
        val installDir = managedInstallDir()
        findNodeExecutable(installDir)?.let { bin ->
            val ver = versionProber(bin)
            if (ver != null && isVersionSupported(ver)) {
                return@withContext markReady(bin.absolutePath, ver, "私有托管目录")
            }
        }

        // 3. 系统 PATH 探测（版本必须 >= 22.13.0，旧版本自动跳过走自托管）
        findSystemNodeInPath()?.let { (bin, ver) ->
            return@withContext markReady(bin.absolutePath, ver, "系统 PATH")
        }

        // 4. 自动下载便携版 Node.js 22.15.0
        if (!autoProvision) {
            val msg = "未找到可用的 Node.js $MIN_VERSION_TEXT+（已关闭自动下载，请安装 Node.js 或通过 --node-bin 指定）"
            _state.value = ManagedNodeState(ManagedNodeState.Phase.FAILED, detail = msg)
            throw PluginSandboxException(msg)
        }
        provisionManagedNode(installDir)
    }

    private suspend fun provisionManagedNode(installDir: File): String {
        val spec = resolveArchiveSpec(platform, arch)
            ?: throw PluginSandboxException("当前平台/架构暂不支持自动下载 Node.js（${platform.wire}/$arch）")

        _state.value = ManagedNodeState(
            ManagedNodeState.Phase.PROVISIONING,
            detail = "正在自动配置 Node.js v$NODE_VERSION（${spec.fileName}）",
        )

        val nodeRoot = File(runtimeDir, "node").apply { mkdirs() }
        val tmpArchive = File(nodeRoot, ".download-${System.currentTimeMillis()}-${spec.fileName}")
        val stagingDir = File(nodeRoot, ".staging-${System.currentTimeMillis()}")
        var lastError: Throwable? = null
        try {
            var downloaded = false
            for (mirror in mirrors) {
                val url = "${mirror.trimEnd('/')}/v$NODE_VERSION/${spec.fileName}"
                try {
                    tmpArchive.delete()
                    downloader(url, tmpArchive)
                    if (tmpArchive.isFile && tmpArchive.length() > 0L) {
                        downloaded = true
                        break
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Throwable) {
                    lastError = e
                    MineLog.w(TAG, "Node.js 镜像下载失败（$url）：${e.message}")
                }
            }
            if (!downloaded) {
                throw PluginSandboxException(
                    "自动下载 Node.js v$NODE_VERSION 失败（请检查网络或配置 MIO_NODE_MIRROR / --node-bin）：" +
                        (lastError?.message ?: "所有镜像均不可达"),
                    lastError,
                )
            }

            deleteTreeNoFollow(stagingDir)
            if (spec.isZip) {
                NodeArchiveExtractor.extractZip(tmpArchive, stagingDir)
            } else {
                NodeArchiveExtractor.extractTarGz(tmpArchive, stagingDir)
            }

            val stagedBin = findNodeExecutable(stagingDir)
                ?: throw PluginSandboxException("Node.js 归档缺少可执行文件（${spec.fileName}）")
            if (!platform.isWindows) stagedBin.setExecutable(true)

            val ver = versionProber(stagedBin)
            if (ver == null || !isVersionSupported(ver)) {
                throw PluginSandboxException("解压后的 Node.js 校验失败（版本：${ver ?: "无法执行"}）")
            }

            deleteTreeNoFollow(installDir)
            if (!stagingDir.renameTo(installDir)) {
                stagingDir.copyRecursively(installDir, overwrite = true)
                deleteTreeNoFollow(stagingDir)
            }
            val finalBin = findNodeExecutable(installDir)
                ?: throw PluginSandboxException("Node.js 安装落地后未找到可执行文件")
            if (!platform.isWindows) finalBin.setExecutable(true)

            return markReady(finalBin.absolutePath, ver, "自动配置")
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            val wrapped = e as? PluginSandboxException
                ?: PluginSandboxException("自动配置 Node.js 失败：${e.message ?: e.javaClass.simpleName}", e)
            _state.value = ManagedNodeState(ManagedNodeState.Phase.FAILED, detail = wrapped.message.orEmpty())
            throw wrapped
        } finally {
            tmpArchive.delete()
            deleteTreeNoFollow(stagingDir)
        }
    }

    private fun markReady(path: String, version: String, source: String): String {
        _state.value = ManagedNodeState(
            phase = ManagedNodeState.Phase.READY,
            binaryPath = path,
            version = version,
            detail = "$version（$source）",
        )
        return path
    }

    private fun managedInstallDir(): File {
        val normArch = normalizeArch(arch) ?: arch.lowercase().ifBlank { "unknown" }
        return File(File(runtimeDir, "node"), "v$NODE_VERSION-${platform.wire}-$normArch")
    }

    private fun findNodeExecutable(root: File): File? {
        if (!root.isDirectory) return null
        val relCandidates = if (platform.isWindows) {
            listOf("node.exe")
        } else {
            listOf("bin/node", "node")
        }
        for (rel in relCandidates) {
            val direct = File(root, rel)
            if (direct.isFile) return direct
        }
        root.listFiles { f -> f.isDirectory }.orEmpty().forEach { sub ->
            for (rel in relCandidates) {
                val nested = File(sub, rel)
                if (nested.isFile) return nested
            }
        }
        return null
    }

    private fun findSystemNodeInPath(): Pair<File, String>? {
        val names = if (platform.isWindows) listOf("node.exe", "node.cmd", "node") else listOf("node")
        val dirs = pathEnvProvider().split(File.pathSeparatorChar)
            .map { it.trim().trim('"') }
            .filter { it.isNotEmpty() }
            .map(::File)
        for (dir in dirs) {
            if (!dir.isDirectory) continue
            for (name in names) {
                val f = File(dir, name)
                if (f.isFile && (platform.isWindows || f.canExecute())) {
                    val ver = versionProber(f)
                    if (ver != null && isVersionSupported(ver)) return f to ver
                }
            }
        }
        return null
    }

    internal data class ArchiveSpec(val fileName: String, val isZip: Boolean)

    companion object {
        private const val TAG = "ManagedNodeRuntime"
        const val NODE_VERSION = "22.15.0"
        private const val MIN_MAJOR = 22
        private const val MIN_MINOR = 13
        private const val MIN_VERSION_TEXT = "22.13.0"
        private const val MAX_REDIRECTS = 6
        internal const val MAX_DOWNLOAD_BYTES = 256L * 1024 * 1024
        private val VERSION_REGEX = Regex("""v?(\d+)\.(\d+)\.(\d+)""")

        fun defaultMirrors(env: Map<String, String> = System.getenv()): List<String> = buildList {
            env["MIO_NODE_MIRROR"]?.trim()?.takeIf { it.isNotEmpty() }?.let(::add)
            add("https://nodejs.org/dist")
            add("https://npmmirror.com/mirrors/node")
        }.distinct()

        fun isVersionSupported(raw: String): Boolean {
            val m = VERSION_REGEX.find(raw.trim()) ?: return false
            val major = m.groupValues[1].toIntOrNull() ?: return false
            val minor = m.groupValues[2].toIntOrNull() ?: return false
            return major > MIN_MAJOR || (major == MIN_MAJOR && minor >= MIN_MINOR)
        }

        internal fun normalizeArch(raw: String): String? = when (raw.trim().lowercase()) {
            "amd64", "x86_64", "x64" -> "x64"
            "aarch64", "arm64" -> "arm64"
            else -> null
        }

        internal fun resolveArchiveSpec(platform: HostPlatform, arch: String): ArchiveSpec? {
            val normArch = normalizeArch(arch) ?: return null
            return when (platform) {
                HostPlatform.WINDOWS -> ArchiveSpec("node-v$NODE_VERSION-win-$normArch.zip", isZip = true)
                HostPlatform.LINUX -> ArchiveSpec("node-v$NODE_VERSION-linux-$normArch.tar.gz", isZip = false)
                HostPlatform.ANDROID -> null
            }
        }

        fun probeNodeVersion(binary: File): String? = try {
            val proc = ProcessBuilder(binary.absolutePath, "-v").redirectErrorStream(true).start()
            try {
                runCatching { proc.outputStream.close() }
                val out = java.io.ByteArrayOutputStream(256)
                val reader = Thread {
                    runCatching {
                        val buf = ByteArray(1024)
                        var captured = 0
                        proc.inputStream.use { input ->
                            while (true) {
                                val n = input.read(buf)
                                if (n < 0) break
                                val keep = minOf(n, 64 * 1024 - captured)
                                if (keep > 0) {
                                    out.write(buf, 0, keep)
                                    captured += keep
                                }
                            }
                        }
                    }
                }.apply { isDaemon = true; start() }
                val finished = proc.waitFor(5, TimeUnit.SECONDS)
                if (!finished) {
                    proc.destroyForcibly()
                    null
                } else {
                    reader.join(1_000L)
                    if (proc.exitValue() != 0) {
                        null
                    } else {
                        String(out.toByteArray(), Charsets.UTF_8).trim().lineSequence().firstOrNull()
                    }
                }
            } finally {
                if (proc.isAlive) proc.destroyForcibly()
            }
        } catch (_: Throwable) {
            null
        }

        internal fun validateDownloadUrl(rawUrl: String): URI {
            val uri = try {
                URI(rawUrl)
            } catch (_: Throwable) {
                throw PluginSandboxException("Node.js 下载地址非法：$rawUrl")
            }
            val scheme = uri.scheme?.lowercase().orEmpty()
            if (scheme != "https") {
                throw PluginSandboxException("Node.js 归档下载仅允许 https 协议（拒绝降级/非法协议：$rawUrl）")
            }
            val host = uri.host?.trim()?.lowercase()?.trim('[', ']')?.trimEnd('.').orEmpty()
            if (host.isEmpty()) throw PluginSandboxException("Node.js 下载地址缺少合法主机名：$rawUrl")
            if (PluginNetworkGuard.isMetadataHostName(host) || PluginNetworkGuard.isLocalHostName(host)) {
                throw PluginSandboxException("SSRF 防护拦截：禁止从本地/保留域名下载 Node.js（$host）")
            }
            val addrs = try {
                InetAddress.getAllByName(host)
            } catch (e: Throwable) {
                throw PluginSandboxException("SSRF 防护拦截：Node.js 下载域名解析失败（$host：${e.message ?: e.javaClass.simpleName}）")
            }
            if (addrs.isEmpty()) {
                throw PluginSandboxException("SSRF 防护拦截：Node.js 下载域名未解析出有效地址（$host）")
            }
            for (addr in addrs) {
                if (PluginNetworkGuard.isAlwaysBlockedIp(addr) || PluginNetworkGuard.isPrivateOrLoopbackIp(addr)) {
                    throw PluginSandboxException("SSRF 防护拦截：禁止向内网/回环/元数据地址下载 Node.js（$host → ${addr.hostAddress}）")
                }
            }
            return uri
        }

        internal suspend fun downloadFile(
            url: String,
            dest: File,
            maxBytes: Long = MAX_DOWNLOAD_BYTES,
            urlValidator: (String) -> URI = ::validateDownloadUrl,
        ) = withContext(Dispatchers.IO) {
            var currentUrl = url
            var redirects = 0
            while (true) {
                currentCoroutineContext().ensureActive()
                val validatedUri = urlValidator(currentUrl)
                val conn = (validatedUri.toURL().openConnection() as HttpURLConnection).apply {
                    instanceFollowRedirects = false
                    connectTimeout = 15_000
                    readTimeout = 60_000
                    setRequestProperty("User-Agent", "Mio-RuntimeBootstrap/1.0")
                }
                val cancelHandle = currentCoroutineContext().job.invokeOnCompletion { cause ->
                    if (cause != null) runSuspendCatching { conn.disconnect() }
                }
                try {
                    val code = conn.responseCode
                    currentCoroutineContext().ensureActive()
                    if (code in setOf(301, 302, 303, 307, 308)) {
                        val next = conn.getHeaderField("Location")
                            ?: throw IllegalStateException("重定向缺少 Location：$currentUrl")
                        if (++redirects > MAX_REDIRECTS) throw IllegalStateException("重定向次数过多：$url")
                        val nextUrl = validatedUri.resolve(next).toString()
                        urlValidator(nextUrl)
                        currentUrl = nextUrl
                        continue
                    }
                    if (code !in 200..299) {
                        throw IllegalStateException("HTTP $code：$currentUrl")
                    }
                    val declaredLength = conn.contentLengthLong
                    if (declaredLength > maxBytes) {
                        throw PluginSandboxException(
                            "Node.js 归档体积超过安全上限（声明 $declaredLength 字节，最大 $maxBytes 字节）",
                        )
                    }
                    dest.parentFile?.mkdirs()
                    var totalBytes = 0L
                    try {
                        conn.inputStream.use { input ->
                            FileOutputStream(dest).use { output ->
                                val buf = ByteArray(32 * 1024)
                                while (true) {
                                    currentCoroutineContext().ensureActive()
                                    val read = input.read(buf)
                                    if (read < 0) break
                                    totalBytes += read
                                    if (totalBytes > maxBytes) {
                                        throw PluginSandboxException(
                                            "Node.js 归档下载超过安全上限（最大 $maxBytes 字节），已中止并清理临时文件",
                                        )
                                    }
                                    output.write(buf, 0, read)
                                }
                            }
                        }
                    } catch (t: Throwable) {
                        dest.delete()
                        throw t
                    }
                    return@withContext
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Throwable) {
                    currentCoroutineContext().ensureActive()
                    throw e
                } finally {
                    cancelHandle.dispose()
                    conn.disconnect()
                }
            }
        }
    }
}
