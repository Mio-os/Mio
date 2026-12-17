package com.mine.mio.core.workenv.probe

import com.mine.mio.core.model.HostPlatform
import com.mine.mio.core.model.log.MineLog
import com.mine.mio.core.workenv.env.PlatformWorkEnvProfile
import com.mine.mio.core.workenv.env.SystemPathBinaryLocator
import com.mine.mio.core.workenv.linuxenv.TarGzExtractor
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.zip.ZipInputStream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.job
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import com.mine.mio.core.domain.coroutines.runSuspendCatching

/**
 * 桌面 / 云端工作区自托管 ripgrep（rg）管理：
 * 优先复用私有 binDir 或系统 PATH 中已有 rg；缺失且开启 autoProvision 时自动下载单文件 rg 到 binDir，
 * 失败静默降级至 Kotlin 搜索引擎，绝不阻断工作区启动。
 */
class ManagedRipgrepRuntime(
    val binDir: File,
    private val platform: HostPlatform = HostPlatform.detectJvm(),
    private val arch: String = System.getProperty("os.arch").orEmpty(),
    private val autoProvision: Boolean = true,
    private val downloadUrls: List<String> = defaultDownloadUrls(platform, arch),
    private val pathEnvProvider: () -> String = { System.getenv("PATH").orEmpty() },
    private val downloader: suspend (url: String, dest: File) -> Unit = ::downloadFile,
    private val onInstalled: (File) -> Unit = {},
) {
    private val mutex = Mutex()

    suspend fun ensureReady(): File? = mutex.withLock {
        withContext(Dispatchers.IO) {
            val locator = SystemPathBinaryLocator(
                bundledBinDir = binDir,
                pathEnvProvider = pathEnvProvider,
                platformProfile = PlatformWorkEnvProfile.forPlatform(platform = platform),
            )
            locator.ripgrep?.let { return@withContext it }

            if (!autoProvision || !platform.isDesktopOrServer || downloadUrls.isEmpty()) {
                return@withContext null
            }

            binDir.mkdirs()
            val exeName = if (platform.isWindows) "rg.exe" else "rg"
            val stagingRoot = File(binDir, ".rg-staging-${System.currentTimeMillis()}")
            val archiveFile = File(binDir, ".rg-download-${System.currentTimeMillis()}")
            try {
                var downloadedUrl: String? = null
                for (url in downloadUrls) {
                    try {
                        archiveFile.delete()
                        downloader(url, archiveFile)
                        if (archiveFile.isFile && archiveFile.length() > 0L) {
                            downloadedUrl = url
                            break
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Throwable) {
                        MineLog.w(TAG, "ripgrep 下载失败（$url）：${e.message}")
                    }
                }
                val url = downloadedUrl ?: return@withContext null

                stagingRoot.mkdirs()
                if (url.endsWith(".zip", ignoreCase = true) || platform.isWindows) {
                    extractZip(archiveFile, stagingRoot)
                } else {
                    TarGzExtractor.extract(archiveFile, stagingRoot)
                }

                val extracted = stagingRoot.walkTopDown()
                    .firstOrNull { it.isFile && it.name.equals(exeName, ignoreCase = platform.isWindows) }
                    ?: return@withContext null

                val target = File(binDir, exeName)
                val tmpTarget = File(binDir, "$exeName.tmp")
                tmpTarget.delete()
                extracted.copyTo(tmpTarget, overwrite = true)
                if (!platform.isWindows) tmpTarget.setExecutable(true)
                target.delete()
                if (!tmpTarget.renameTo(target)) {
                    tmpTarget.copyTo(target, overwrite = true)
                    tmpTarget.delete()
                }
                if (!platform.isWindows) target.setExecutable(true)
                onInstalled(target)
                target
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                MineLog.w(TAG, "自动配置 ripgrep 失败（将继续使用 Kotlin 搜索引擎）：${e.message}")
                null
            } finally {
                archiveFile.delete()
                stagingRoot.deleteRecursively()
            }
        }
    }

    private fun extractZip(archive: File, destRoot: File) {
        val rootCanon = destRoot.canonicalFile
        ZipInputStream(archive.inputStream().buffered()).use { zip ->
            var entry = zip.nextEntry
            while (entry != null) {
                val cleaned = entry.name.trim().replace('\\', '/')
                if (cleaned.isNotEmpty() && !cleaned.startsWith("/") && !cleaned.split('/').contains("..")) {
                    val target = File(rootCanon, cleaned).canonicalFile
                    val prefix = if (rootCanon.path.endsWith(File.separator)) rootCanon.path else "${rootCanon.path}${File.separator}"
                    if (target.path.startsWith(prefix)) {
                        if (entry.isDirectory) {
                            target.mkdirs()
                        } else {
                            target.parentFile?.mkdirs()
                            FileOutputStream(target).use { out -> zip.copyTo(out) }
                        }
                    }
                }
                zip.closeEntry()
                entry = zip.nextEntry
            }
        }
    }

    companion object {
        private const val TAG = "ManagedRipgrepRuntime"
        const val RG_VERSION = "14.1.1"
        private const val MAX_REDIRECTS = 6

        fun defaultDownloadUrls(
            platform: HostPlatform,
            arch: String,
            env: Map<String, String> = System.getenv(),
        ): List<String> = buildList {
            env["MIO_RG_URL"]?.trim()?.takeIf { it.isNotEmpty() }?.let(::add)
            val fileName = archiveFileName(platform, arch)
            if (fileName != null) {
                val base = env["MIO_RG_MIRROR"]?.trim()?.takeIf { it.isNotEmpty() }
                if (base != null) add("${base.trimEnd('/')}/$fileName")
                add("https://github.com/BurntSushi/ripgrep/releases/download/$RG_VERSION/$fileName")
            }
        }.distinct()

        internal fun archiveFileName(platform: HostPlatform, arch: String): String? {
            val normArch = when (arch.trim().lowercase()) {
                "amd64", "x86_64", "x64" -> "x64"
                "aarch64", "arm64" -> "arm64"
                else -> return null
            }
            return when (platform) {
                HostPlatform.WINDOWS -> when (normArch) {
                    "x64" -> "ripgrep-$RG_VERSION-x86_64-pc-windows-msvc.zip"
                    "arm64" -> "ripgrep-$RG_VERSION-aarch64-pc-windows-msvc.zip"
                    else -> null
                }
                HostPlatform.LINUX -> when (normArch) {
                    "x64" -> "ripgrep-$RG_VERSION-x86_64-unknown-linux-musl.tar.gz"
                    "arm64" -> "ripgrep-$RG_VERSION-aarch64-unknown-linux-gnu.tar.gz"
                    else -> null
                }
                HostPlatform.ANDROID -> null
            }
        }

        internal suspend fun downloadFile(url: String, dest: File) = withContext(Dispatchers.IO) {
            var currentUrl = url
            var redirects = 0
            while (true) {
                currentCoroutineContext().ensureActive()
                val conn = (URL(currentUrl).openConnection() as HttpURLConnection).apply {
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
                        currentUrl = URL(URL(currentUrl), next).toString()
                        continue
                    }
                    if (code !in 200..299) throw IllegalStateException("HTTP $code：$currentUrl")
                    dest.parentFile?.mkdirs()
                    conn.inputStream.use { input ->
                        FileOutputStream(dest).use { output ->
                            val buf = ByteArray(32 * 1024)
                            while (true) {
                                currentCoroutineContext().ensureActive()
                                val read = input.read(buf)
                                if (read < 0) break
                                output.write(buf, 0, read)
                            }
                        }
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
