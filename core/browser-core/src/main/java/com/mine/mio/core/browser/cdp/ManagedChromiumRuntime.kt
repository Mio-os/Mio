package com.mine.mio.core.browser.cdp

import com.mine.mio.core.model.HostPlatform
import com.mine.mio.core.model.deleteTreeNoFollow
import com.mine.mio.core.model.log.MineLog
import java.io.BufferedInputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URI
import java.util.zip.ZipInputStream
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

data class ManagedChromiumState(
    val phase: Phase = Phase.IDLE,
    val binaryPath: String? = null,
    val source: String = "",
    val detail: String = "",
) {
    enum class Phase { IDLE, PROVISIONING, READY, FAILED }
}

/**
 * 跨平台 Chromium 浏览器解析与自托管运行时（Windows / Linux 纯 JVM 宿主用）：
 * 1. 优先使用显式路径（--browser-bin / MIO_BROWSER_BIN）；
 * 2. 其次复用私有目录已下载的 chrome-headless-shell；
 * 3. 其次毫秒级探测系统已安装的 Edge / Chrome / Chromium；
 * 4. 均未命中且 autoProvision=true 时，自动下载官方/镜像 Chrome for Testing chrome-headless-shell 并原子落盘。
 */
class ManagedChromiumRuntime(
    private val runtimeDir: File,
    private val platform: HostPlatform = HostPlatform.detectJvm(),
    private val arch: String = System.getProperty("os.arch").orEmpty(),
    private val explicitBinary: String? = null,
    private val autoProvision: Boolean = true,
    private val mirrors: List<String> = defaultMirrors(),
    private val envProvider: () -> Map<String, String> = { System.getenv() },
    private val downloader: suspend (url: String, dest: File) -> Unit = ::downloadChromiumArchive,
) {
    private val mutex = Mutex()
    private val _state = MutableStateFlow(ManagedChromiumState())
    val state: StateFlow<ManagedChromiumState> = _state.asStateFlow()

    @Volatile
    private var cachedBinary: String? = null

    /** 仅探测已有二进制（显式 / 私有托管 / 系统已装），不触发网络下载。 */
    fun findImmediateBinary(): Pair<File, String>? {
        val explicit = explicitBinary?.trim()?.takeIf { it.isNotEmpty() }
        if (explicit != null) {
            val f = File(explicit)
            return if (f.isFile) f to "显式指定" else null
        }
        findManagedExecutable(managedInstallDir())?.let { return it to "私有托管目录" }
        findSystemBrowser(platform, envProvider())?.let { return it to "系统已装浏览器" }
        return null
    }

    /** 启动预热：系统已有浏览器则秒级就绪；无系统浏览器且允许自动下载时在后台拉取。 */
    suspend fun prewarmIfNeeded(): String? = runCatching { ensureReady() }.getOrNull()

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
        val explicit = explicitBinary?.trim()?.takeIf { it.isNotEmpty() }
        if (explicit != null) {
            val file = File(explicit)
            if (file.isFile) {
                return@withContext markReady(file.absolutePath, "显式指定")
            }
            val msg = "指定的浏览器可执行文件不存在：$explicit"
            _state.value = ManagedChromiumState(ManagedChromiumState.Phase.FAILED, detail = msg)
            throw IllegalStateException(msg)
        }

        val installDir = managedInstallDir()
        findManagedExecutable(installDir)?.let { bin ->
            return@withContext markReady(bin.absolutePath, "私有托管目录")
        }

        findSystemBrowser(platform, envProvider())?.let { bin ->
            return@withContext markReady(bin.absolutePath, "系统已装浏览器")
        }

        if (!autoProvision) {
            val msg = "未检测到系统 Chrome/Edge/Chromium 且已关闭自动下载（请安装浏览器或通过 --browser-bin 指定）"
            _state.value = ManagedChromiumState(ManagedChromiumState.Phase.FAILED, detail = msg)
            throw IllegalStateException(msg)
        }

        provisionHeadlessShell(installDir)
    }

    private suspend fun provisionHeadlessShell(installDir: File): String {
        val spec = resolveArchiveSpec(platform, arch)
            ?: throw IllegalStateException("当前平台/架构暂不支持自动下载 chrome-headless-shell（${platform.wire}/$arch）")

        _state.value = ManagedChromiumState(
            phase = ManagedChromiumState.Phase.PROVISIONING,
            detail = "正在自动配置无头浏览器 chrome-headless-shell v$CHROMIUM_VERSION（${spec.platformKey}）",
        )

        val root = File(runtimeDir, "chromium").apply { mkdirs() }
        val tmpZip = File(root, ".download-${System.currentTimeMillis()}-${spec.archiveName}")
        val staging = File(root, ".staging-${System.currentTimeMillis()}")
        var lastError: Throwable? = null
        try {
            var downloaded = false
            for (mirror in mirrors) {
                val url = "${mirror.trimEnd('/')}/$CHROMIUM_VERSION/${spec.platformKey}/${spec.archiveName}"
                try {
                    tmpZip.delete()
                    downloader(url, tmpZip)
                    if (tmpZip.isFile && tmpZip.length() > 0L) {
                        downloaded = true
                        break
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Throwable) {
                    lastError = e
                    MineLog.w(TAG, "chrome-headless-shell 镜像下载失败（$url）：${e.message}")
                }
            }
            if (!downloaded) {
                throw IllegalStateException(
                    "自动下载无头浏览器失败（请检查网络或配置 MIO_CHROMIUM_MIRROR / --browser-bin）：" +
                        (lastError?.message ?: "所有镜像均不可达"),
                    lastError,
                )
            }

            deleteTreeNoFollow(staging)
            extractZipSafely(tmpZip, staging)
            val extractedRoot = staging.listFiles()?.singleOrNull { it.isDirectory } ?: staging
            installDir.parentFile?.mkdirs()
            if (installDir.exists()) deleteTreeNoFollow(installDir)
            if (!extractedRoot.renameTo(installDir)) {
                extractedRoot.copyRecursively(installDir, overwrite = true)
            }
            val bin = findManagedExecutable(installDir)
                ?: throw IllegalStateException("解压 chrome-headless-shell 后未找到可执行文件：${installDir.absolutePath}")
            if (platform == HostPlatform.LINUX) {
                bin.setExecutable(true, false)
            }
            return markReady(bin.absolutePath, "私有托管下载")
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            _state.value = ManagedChromiumState(ManagedChromiumState.Phase.FAILED, detail = e.message ?: "自动配置浏览器失败")
            throw e
        } finally {
            tmpZip.delete()
            deleteTreeNoFollow(staging)
        }
    }

    private fun markReady(path: String, source: String): String {
        _state.value = ManagedChromiumState(
            phase = ManagedChromiumState.Phase.READY,
            binaryPath = path,
            source = source,
            detail = "$source：$path",
        )
        return path
    }

    private fun managedInstallDir(): File {
        val key = resolveArchiveSpec(platform, arch)?.platformKey ?: "${platform.wire}-$arch"
        return File(runtimeDir, "chromium/headless-shell-$CHROMIUM_VERSION-$key")
    }

    internal data class ArchiveSpec(
        val platformKey: String,
        val archiveName: String,
        val executableName: String,
    )

    companion object {
        private const val TAG = "ManagedChromium"
        const val CHROMIUM_VERSION = "131.0.6778.264"

        fun isHeadlessShellBinary(binaryPath: String): Boolean =
            File(binaryPath).name.lowercase().contains("headless-shell")

        internal fun resolveArchiveSpec(platform: HostPlatform, arch: String): ArchiveSpec? {
            val a = arch.lowercase()
            val is64 = a.contains("64") || a == "amd64" || a == "x86_64"
            val isArm = a.contains("aarch64") || a.contains("arm")
            return when (platform) {
                HostPlatform.WINDOWS -> if (is64 && !isArm) {
                    ArchiveSpec("win64", "chrome-headless-shell-win64.zip", "chrome-headless-shell.exe")
                } else {
                    ArchiveSpec("win32", "chrome-headless-shell-win32.zip", "chrome-headless-shell.exe")
                }
                HostPlatform.LINUX -> if (is64 && !isArm) {
                    ArchiveSpec("linux64", "chrome-headless-shell-linux64.zip", "chrome-headless-shell")
                } else null
                HostPlatform.ANDROID -> null
            }
        }

        fun defaultMirrors(): List<String> {
            val custom = System.getenv("MIO_CHROMIUM_MIRROR")?.trim()?.takeIf { it.isNotEmpty() }
            return buildList {
                if (custom != null) add(custom)
                add("https://storage.googleapis.com/chrome-for-testing-public")
                add("https://registry.npmmirror.com/-/binary/chrome-for-testing")
            }
        }

        internal fun findManagedExecutable(dir: File): File? {
            if (!dir.isDirectory) return null
            val names = listOf("chrome-headless-shell.exe", "chrome-headless-shell", "chrome.exe", "chrome")
            for (name in names) {
                val direct = File(dir, name)
                if (direct.isFile) return direct
            }
            return dir.walkTopDown().maxDepth(3).firstOrNull { it.isFile && it.name in names }
        }

        internal fun findSystemBrowser(platform: HostPlatform, env: Map<String, String>): File? = when (platform) {
            HostPlatform.WINDOWS -> findWindowsBrowser(env)
            HostPlatform.LINUX -> findLinuxBrowser(env)
            HostPlatform.ANDROID -> null
        }

        private fun findWindowsBrowser(env: Map<String, String>): File? {
            val pf = env["ProgramFiles"].orEmpty()
            val pf86 = env["ProgramFiles(x86)"].orEmpty()
            val local = env["LOCALAPPDATA"].orEmpty()
            val candidates = buildList {
                if (pf86.isNotBlank()) add(File(pf86, """Microsoft\Edge\Application\msedge.exe"""))
                if (pf.isNotBlank()) add(File(pf, """Microsoft\Edge\Application\msedge.exe"""))
                if (pf.isNotBlank()) add(File(pf, """Google\Chrome\Application\chrome.exe"""))
                if (pf86.isNotBlank()) add(File(pf86, """Google\Chrome\Application\chrome.exe"""))
                if (local.isNotBlank()) {
                    add(File(local, """Google\Chrome\Application\chrome.exe"""))
                    add(File(local, """Microsoft\Edge\Application\msedge.exe"""))
                    add(File(local, """BraveSoftware\Brave-Browser\Application\brave.exe"""))
                }
                if (pf.isNotBlank()) add(File(pf, """BraveSoftware\Brave-Browser\Application\brave.exe"""))
            }
            candidates.firstOrNull { it.isFile }?.let { return it }
            return searchInPath(env["PATH"].orEmpty(), listOf("msedge.exe", "chrome.exe", "brave.exe"))
        }

        private fun findLinuxBrowser(env: Map<String, String>): File? {
            val names = listOf(
                "chromium", "chromium-browser", "google-chrome", "google-chrome-stable",
                "microsoft-edge", "microsoft-edge-stable", "brave-browser",
            )
            searchInPath(env["PATH"].orEmpty(), names)?.let { return it }
            val commonDirs = listOf("/usr/bin", "/usr/local/bin", "/snap/bin", "/opt/google/chrome", "/opt/microsoft/msedge")
            for (dir in commonDirs) {
                for (name in names) {
                    val f = File(dir, name)
                    if (f.isFile && f.canExecute()) return f
                }
            }
            return null
        }

        private fun searchInPath(pathEnv: String, names: List<String>): File? {
            for (rawDir in pathEnv.split(File.pathSeparatorChar)) {
                val dir = rawDir.trim().trim('"')
                if (dir.isEmpty()) continue
                for (name in names) {
                    val f = File(dir, name)
                    if (f.isFile) return f
                }
            }
            return null
        }

        fun diagnoseLaunchFailure(stderr: String): String {
            val lower = stderr.lowercase()
            if ("error while loading shared libraries" in lower) {
                val lib = Regex("""error while loading shared libraries:\s*([^\s:]+)""")
                    .find(stderr)?.groupValues?.getOrNull(1)
                val libHint = lib?.let { "缺少系统动态库 $it" } ?: "缺少系统共享库"
                return "无头浏览器启动失败（$libHint），请在宿主机安装 Chromium 运行依赖：" +
                    "apt-get install -y libatk1.0-0 libatk-bridge2.0-0 libatspi2.0-0 libxcomposite1 libxdamage1 libxfixes3 libxrandr2 libgbm1 libnss3 libasound2"
            }
            if ("no usable sandbox" in lower || "setuid_sandbox" in lower) {
                return "无头浏览器沙箱启动受限，请检查容器权限或使用 --browser-bin 指定可用浏览器"
            }
            val head = stderr.trim().lines().takeLast(3).joinToString(" | ").take(260)
            return if (head.isNotBlank()) "无头浏览器启动失败：$head" else "无头浏览器启动失败（未输出 DevTools 监听地址）"
        }

        internal fun extractZipSafely(archive: File, destDir: File) {
            destDir.mkdirs()
            val destCanonical = destDir.canonicalPath + File.separator
            ZipInputStream(BufferedInputStream(FileInputStream(archive))).use { zis ->
                val buf = ByteArray(16_384)
                while (true) {
                    val entry = zis.nextEntry ?: break
                    val out = File(destDir, entry.name)
                    val outCanonical = out.canonicalPath
                    if (!outCanonical.startsWith(destCanonical)) {
                        throw SecurityException("压缩包包含越界路径：${entry.name}")
                    }
                    if (entry.isDirectory) {
                        out.mkdirs()
                    } else {
                        out.parentFile?.mkdirs()
                        FileOutputStream(out).use { fos ->
                            while (true) {
                                val n = zis.read(buf)
                                if (n < 0) break
                                fos.write(buf, 0, n)
                            }
                        }
                    }
                    zis.closeEntry()
                }
            }
        }

        internal suspend fun downloadChromiumArchive(url: String, dest: File) {
            val conn = (URI(url).toURL().openConnection() as HttpURLConnection).apply {
                connectTimeout = 15_000
                readTimeout = 60_000
                instanceFollowRedirects = true
                setRequestProperty("User-Agent", "MioServer/1.0")
            }
            val cancelHandle = currentCoroutineContext().job.invokeOnCompletion {
                runCatching { conn.disconnect() }
            }
            try {
                val code = conn.responseCode
                if (code !in 200..299) {
                    throw IllegalStateException("HTTP $code")
                }
                dest.parentFile?.mkdirs()
                conn.inputStream.use { input ->
                    FileOutputStream(dest).use { output ->
                        val buf = ByteArray(32_768)
                        while (true) {
                            currentCoroutineContext().ensureActive()
                            val n = input.read(buf)
                            if (n < 0) break
                            output.write(buf, 0, n)
                        }
                    }
                }
            } finally {
                cancelHandle.dispose()
                runCatching { conn.disconnect() }
            }
        }
    }
}
