package com.mine.mio.core.container.android

import android.util.Base64
import com.mine.mio.core.domain.privilege.AdbShellExecutor
import com.mine.mio.core.model.AndroidPrivilegeTier
import com.mine.mio.core.model.ContainerFileEntry
import com.mine.mio.core.container.env.HostPrivilegeGateway
import com.mine.mio.core.container.env.PrivilegedFileBridge
import com.mine.mio.core.container.env.PrivilegedFileStat
import com.mine.mio.core.container.filecore.ContainerFileException
import com.mine.mio.core.container.filecore.ContainerLimits
import com.mine.mio.core.container.runtime.OneShotRunner
import kotlinx.coroutines.runBlocking
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.File
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

// Android 跨 UID 透明文件桥：
// ROOT 档走常驻 su -mm 持久会话（毫秒级往返 + stdin heredoc 写入无 ARG_MAX 限制）；
// ADB 档复用 Shizuku 常驻 UserService；STANDARD 档完全静默。
class AndroidPrivilegedFileBridge(
    private val privilegeGateway: HostPrivilegeGateway,
    private val rootBackend: RootShellBackend,
    private val adbExecutor: AdbShellExecutor? = null,
) : PrivilegedFileBridge {

    private data class ExecOutcome(val exit: Int, val output: String, val truncated: Boolean = false)

    private val rootLock = Any()
    private var rootProcess: Process? = null
    private var rootWriter: BufferedWriter? = null
    private var rootReader: BufferedReader? = null

    override fun isActive(): Boolean =
        privilegeGateway.effectiveTier() != AndroidPrivilegeTier.STANDARD

    override fun stat(path: String): PrivilegedFileStat {
        val p = q(path)
        val cmd = "r=0; w=0; [ -r $p ] && r=1; [ -w $p ] && w=1; " +
            "s=$(stat -L -c '%F|%s|%Y' -- $p 2>/dev/null || echo MISSING); " +
            "printf '%s|%s|%s\\n' \"\$s\" \"\$r\" \"\$w\""
        val out = exec(cmd).output.lineSequence().map { it.trim() }.lastOrNull { it.isNotEmpty() }.orEmpty()
        if (out.isEmpty() || out.startsWith("MISSING")) return PrivilegedFileStat(exists = false)
        val parts = out.split('|')
        if (parts.size < 5) return PrivilegedFileStat(exists = false)
        val type = parts[0].lowercase()
        val size = parts[1].toLongOrNull() ?: 0L
        val mtimeSec = parts[2].toLongOrNull() ?: 0L
        val readable = parts[3] == "1"
        val writable = parts[4] == "1"
        return PrivilegedFileStat(
            exists = true,
            isDirectory = "directory" in type,
            isFile = "regular" in type,
            sizeBytes = size,
            lastModifiedMs = mtimeSec * 1000L,
            readable = readable,
            writable = writable,
        )
    }

    override fun listDir(dirPath: String, maxEntries: Int): List<ContainerFileEntry> {
        val p = q(dirPath)
        val cap = maxEntries.coerceAtLeast(1)
        val cmd = "cd -- $p 2>/dev/null || exit 2; " +
            "ls -A1 | head -n $cap | while IFS= read -r f; do " +
            "[ -z \"\$f\" ] && continue; " +
            "info=$(stat -L -c '%F|%s|%Y' -- \"\$f\" 2>/dev/null || echo 'other|0|0'); " +
            "printf '%s|%s\\n' \"\$info\" \"\$f\"; " +
            "done"
        val res = exec(cmd)
        if (res.exit != 0) throw ContainerFileException("目录不可读: $dirPath")
        return res.output.lineSequence()
            .filter { it.isNotEmpty() }
            .mapNotNull { line ->
                val p1 = line.indexOf('|')
                val p2 = if (p1 >= 0) line.indexOf('|', p1 + 1) else -1
                val p3 = if (p2 >= 0) line.indexOf('|', p2 + 1) else -1
                if (p1 < 0 || p2 < 0 || p3 < 0) return@mapNotNull null
                val type = line.substring(0, p1).lowercase()
                val size = line.substring(p1 + 1, p2).toLongOrNull() ?: 0L
                val mtime = (line.substring(p2 + 1, p3).toLongOrNull() ?: 0L) * 1000L
                val name = line.substring(p3 + 1)
                if (name.isEmpty() || name == "." || name == "..") return@mapNotNull null
                ContainerFileEntry(
                    name = name,
                    relPath = name,
                    isDirectory = "directory" in type,
                    sizeBytes = if ("regular" in type) size else 0L,
                    lastModified = mtime,
                )
            }
            .toList()
    }

    override fun readBytes(path: String, maxBytes: Int): Pair<ByteArray, Long> {
        val cap = maxBytes.coerceIn(0, MAX_PRIVILEGED_READ_BYTES)
        val p = q(path)
        val cmd = "[ -f $p ] && [ -r $p ] || exit 3; " +
            "sz=$(stat -L -c '%s' -- $p 2>/dev/null) || exit 2; " +
            "printf '%s\\n' \"\$sz\"; " +
            "head -c $cap -- $p | base64"
        val res = exec(cmd)
        if (res.exit != 0) throw ContainerFileException("读取失败: $path")
        if (res.truncated) throw ContainerFileException("读取输出超出上限: $path")
        val lines = res.output.lineSequence().toList()
        val total = lines.firstOrNull()?.trim()?.toLongOrNull()
            ?: throw ContainerFileException("读取文件大小失败: $path")
        val b64 = lines.drop(1).joinToString("") { it.trim() }
        val bytes = if (b64.isEmpty()) {
            ByteArray(0)
        } else {
            try {
                Base64.decode(b64, Base64.DEFAULT)
            } catch (e: IllegalArgumentException) {
                throw ContainerFileException("解码文件内容失败: $path (${e.message})")
            }
        }
        return bytes to total
    }

    override fun writeBytes(path: String, bytes: ByteArray) {
        val parent = File(path).parent ?: "/"
        val tmp = "$path.mio_tmp_${System.nanoTime()}"
        val p = q(path)
        val t = q(tmp)
        val parentQ = q(parent)
        if (bytes.isEmpty()) {
            val res = exec("mkdir -p -- $parentQ && : > $t && mv -f -- $t $p")
            if (res.exit != 0) throw ContainerFileException("写入失败: $path (${res.output.trim()})")
            return
        }
        val res = if (privilegeGateway.effectiveTier() == AndroidPrivilegeTier.ROOT) {
            val b64Wrapped = Base64.encodeToString(bytes, Base64.DEFAULT).trim()
            val marker = "__MIO_B64_${UUID.randomUUID().toString().replace("-", "")}__"
            val script = "mkdir -p -- $parentQ && base64 -d <<'$marker' > $t && mv -f -- $t $p\n$b64Wrapped\n$marker"
            execRoot(script)
        } else {
            val b64 = Base64.encodeToString(bytes, Base64.NO_WRAP)
            // ADB 档通过分块追加避免触发单次命令 ARG_MAX
            val init = execAdb("mkdir -p -- $parentQ && : > $t")
            if (init.exit != 0) init else {
                var failed: ExecOutcome? = null
                var offset = 0
                while (offset < b64.length) {
                    val chunk = b64.substring(offset, minOf(offset + ADB_B64_CHUNK, b64.length))
                    val step = execAdb("printf '%s' ${q(chunk)} | base64 -d >> $t")
                    if (step.exit != 0) {
                        failed = step
                        break
                    }
                    offset += ADB_B64_CHUNK
                }
                failed ?: execAdb("mv -f -- $t $p")
            }
        }
        if (res.exit != 0) {
            runCatching { exec("rm -f -- $t") }
            throw ContainerFileException("写入失败: $path (${res.output.trim()})")
        }
    }

    override fun mkdir(path: String): Boolean = exec("mkdir -p -- ${q(path)}").exit == 0

    override fun delete(path: String): Int {
        val normalized = normalizeProtectedPath(path)
        if (normalized in PROTECTED_DELETE_ROOTS) {
            throw ContainerFileException("拒绝删除系统关键目录: $normalized")
        }
        val p = q(normalized)
        val res = exec("cnt=$(find $p 2>/dev/null | wc -l); rm -rf -- $p && printf '%s\\n' \"\${cnt:-1}\"")
        if (res.exit != 0) throw ContainerFileException("删除失败: $path (${res.output.trim()})")
        return res.output.lineSequence().mapNotNull { it.trim().toIntOrNull() }.lastOrNull()?.coerceAtLeast(1) ?: 1
    }

    override fun move(sourcePath: String, destPath: String) {
        val normSrc = normalizeProtectedPath(sourcePath)
        val normDst = normalizeProtectedPath(destPath)
        if (normSrc in PROTECTED_DELETE_ROOTS) {
            throw ContainerFileException("拒绝移动系统关键目录或受保护根目录: $normSrc")
        }
        if (normDst in PROTECTED_DELETE_ROOTS) {
            throw ContainerFileException("拒绝移动至系统关键目录或受保护根目录: $normDst")
        }
        val dstParent = File(destPath).parent ?: "/"
        val s = q(sourcePath)
        val d = q(destPath)
        val res = exec("if [ -e $d ] || [ -L $d ]; then echo '目标已存在（不覆盖）'; exit 1; fi; mkdir -p -- ${q(dstParent)} && mv -- $s $d")
        if (res.exit != 0) throw ContainerFileException("移动失败: ${res.output.trim()}")
    }

    override fun runRipgrep(argv: List<String>, cwdPath: String, capLines: Int): Pair<Int, List<String>>? {
        val tier = privilegeGateway.effectiveTier()
        if (tier == AndroidPrivilegeTier.STANDARD) return null
        val cmdLine = "cd -- ${q(cwdPath)} && ${argv.joinToString(" ") { q(it) }}"
        return when (tier) {
            AndroidPrivilegeTier.ROOT -> {
                val probe = rootBackend.probe(forceRefresh = false)
                if (probe.available && probe.suPath.isNotBlank()) {
                    val outcome = runCatching {
                        OneShotRunner.run(
                            argv = RootShellBackend.buildSuArgv(probe, cmdLine),
                            timeoutMs = ContainerLimits.RG_TIMEOUT_MS,
                        )
                    }.getOrNull() ?: return null
                    if (outcome.timedOut) return null
                    outcome.exit to outcome.output.lineSequence().filter { it.isNotEmpty() }.take(capLines + 1).toList()
                } else {
                    val adb = adbExecutor?.takeIf { it.ready && it.isRootUid } ?: return null
                    val outcome = runCatching {
                        runBlocking { adb.exec(cmdLine, cwd = cwdPath, timeoutMs = ContainerLimits.RG_TIMEOUT_MS) }
                    }.getOrNull() ?: return null
                    outcome.exitCode to outcome.output.lineSequence().filter { it.isNotEmpty() }.take(capLines + 1).toList()
                }
            }
            AndroidPrivilegeTier.ADB -> {
                val adb = adbExecutor ?: return null
                val outcome = runCatching {
                    runBlocking { adb.exec(cmdLine, cwd = cwdPath, timeoutMs = ContainerLimits.RG_TIMEOUT_MS) }
                }.getOrNull() ?: return null
                outcome.exitCode to outcome.output.lineSequence().filter { it.isNotEmpty() }.take(capLines + 1).toList()
            }
            AndroidPrivilegeTier.STANDARD -> null
        }
    }

    override fun shutdown() {
        synchronized(rootLock) { closeRootLocked() }
    }

    private fun exec(command: String): ExecOutcome = when (privilegeGateway.effectiveTier()) {
        AndroidPrivilegeTier.ROOT -> {
            val probe = rootBackend.probe(forceRefresh = false)
            if (probe.available && probe.suPath.isNotBlank()) {
                execRoot(command)
            } else if (adbExecutor?.ready == true && adbExecutor.isRootUid) {
                execAdb(command)
            } else {
                execRoot(command)
            }
        }
        AndroidPrivilegeTier.ADB -> execAdb(command)
        AndroidPrivilegeTier.STANDARD -> ExecOutcome(exit = 1, output = "未开启特权模式")
    }

    private fun execAdb(command: String): ExecOutcome {
        val adb = adbExecutor ?: return ExecOutcome(exit = 1, output = "Shizuku ADB 未连接")
        val res = runBlocking { adb.exec(command, cwd = null, timeoutMs = IO_TIMEOUT_MS) }
        return ExecOutcome(exit = res.exitCode, output = res.output)
    }

    private fun execRoot(command: String): ExecOutcome = synchronized(rootLock) {
        try {
            runInPersistentRootLocked(command)
        } catch (e: RootSessionTimeoutException) {
            closeRootLocked()
            ExecOutcome(exit = 1, output = e.message ?: "Root 会话执行超时")
        } catch (_: Exception) {
            closeRootLocked()
            runCatching { runInPersistentRootLocked(command) }
                .getOrElse { ExecOutcome(exit = 1, output = it.message ?: "Root 会话执行失败") }
        }
    }

    private fun runInPersistentRootLocked(command: String): ExecOutcome {
        ensureRootProcessLocked()
        val proc = rootProcess ?: throw ContainerFileException("Root 持久会话未就绪")
        val writer = rootWriter ?: throw ContainerFileException("Root 持久会话未就绪")
        val reader = rootReader ?: throw ContainerFileException("Root 持久会话未就绪")
        val token = UUID.randomUUID().toString().replace("-", "")
        val sentinelPrefix = "__MIO_DONE_${token}__"
        writer.write(command)
        writer.newLine()
        writer.write("printf '\\n${sentinelPrefix}%d\\n' \$?")
        writer.newLine()
        writer.flush()
        val (exitCode, output, truncated) = readUntilSentinelBounded(
            reader = reader,
            sentinelPrefix = sentinelPrefix,
            timeoutMs = IO_TIMEOUT_MS,
            maxChars = MAX_ROOT_OUTPUT_CHARS,
            onTimeout = {
                runCatching { proc.destroyForcibly() }
                runCatching { reader.close() }
            },
        )
        return ExecOutcome(exit = exitCode, output = output, truncated = truncated)
    }

    private fun ensureRootProcessLocked() {
        if (rootProcess?.isAlive == true && rootWriter != null && rootReader != null) return
        closeRootLocked()
        val probe = rootBackend.probe(forceRefresh = false)
        if (!probe.available || probe.suPath.isBlank()) {
            throw ContainerFileException("Root（su）不可用或未授权")
        }
        val argv = if (probe.useMountMaster) listOf(probe.suPath, "-mm") else listOf(probe.suPath)
        val proc = ProcessBuilder(argv).redirectErrorStream(true).start()
        rootProcess = proc
        rootWriter = BufferedWriter(OutputStreamWriter(proc.outputStream, Charsets.UTF_8))
        rootReader = BufferedReader(InputStreamReader(proc.inputStream, Charsets.UTF_8))
    }

    private fun closeRootLocked() {
        runCatching { rootWriter?.close() }
        runCatching { rootReader?.close() }
        runCatching { rootProcess?.destroyForcibly() }
        rootWriter = null
        rootReader = null
        rootProcess = null
    }

    internal class RootSessionTimeoutException(message: String) : RuntimeException(message)

    internal data class SentinelReadResult(
        val exitCode: Int,
        val output: String,
        val truncated: Boolean,
    )

    companion object {
        private const val IO_TIMEOUT_MS = 15_000L
        internal const val MAX_PRIVILEGED_READ_BYTES = 16 * 1024 * 1024
        // 16 MiB 原始字节经 base64（含 76 列换行与首行 size）约 22.7 MiB 字符，上限须覆盖满额读取避免半路截断
        internal const val MAX_ROOT_OUTPUT_CHARS = 24 * 1024 * 1024
        // 32KB base64（24KB 原始字节，必须为 4 的倍数）确保每块合法解码且远低于 Linux ARG_MAX
        private const val ADB_B64_CHUNK = 32 * 1024
        private val watchdogExecutor = Executors.newSingleThreadScheduledExecutor { r ->
            Thread(r, "mio-root-bridge-watchdog").apply { isDaemon = true }
        }
        private val PROTECTED_DELETE_ROOTS = setOf(
            "/", "/system", "/system_ext", "/vendor", "/product", "/odm", "/apex",
            "/data", "/data/data", "/data/user", "/data/user/0", "/data/adb",
            "/data/media", "/data/media/0",
            "/mnt", "/mnt/user", "/mnt/user/0", "/mnt/user/0/primary",
            "/proc", "/dev", "/sys", "/etc",
            "/sdcard", "/storage", "/storage/self", "/storage/self/primary",
            "/storage/emulated", "/storage/emulated/0",
        )

        internal fun q(value: String): String = "'" + value.replace("'", "'\"'\"'") + "'"

        internal fun readUntilSentinelBounded(
            reader: BufferedReader,
            sentinelPrefix: String,
            timeoutMs: Long,
            maxChars: Int,
            onTimeout: () -> Unit,
        ): SentinelReadResult {
            val timedOut = AtomicBoolean(false)
            val watchdog = watchdogExecutor.schedule(
                {
                    timedOut.set(true)
                    runCatching { onTimeout() }
                },
                timeoutMs.coerceAtLeast(50L),
                TimeUnit.MILLISECONDS,
            )
            try {
                val out = StringBuilder()
                val cap = maxChars.coerceAtLeast(0)
                var truncated = false
                while (true) {
                    val line = try {
                        reader.readLine()
                    } catch (e: Exception) {
                        if (timedOut.get()) throw RootSessionTimeoutException("Root 持久会话执行超时（${timeoutMs}ms）")
                        throw e
                    }
                    if (line == null) {
                        if (timedOut.get()) throw RootSessionTimeoutException("Root 持久会话执行超时（${timeoutMs}ms）")
                        throw IllegalStateException("Root 持久会话意外中断")
                    }
                    if (line.startsWith(sentinelPrefix)) {
                        val exitCode = line.removePrefix(sentinelPrefix).trim().toIntOrNull() ?: 1
                        return SentinelReadResult(exitCode = exitCode, output = out.toString(), truncated = truncated)
                    }
                    val remaining = cap - out.length
                    if (remaining > 0) {
                        if (out.isNotEmpty()) {
                            out.append('\n')
                        }
                        val avail = cap - out.length
                        if (avail > 0) {
                            if (line.length <= avail) {
                                out.append(line)
                            } else {
                                out.append(line, 0, avail)
                                truncated = true
                            }
                        } else if (line.isNotEmpty()) {
                            truncated = true
                        }
                    } else if (line.isNotEmpty()) {
                        truncated = true
                    }
                }
            } finally {
                watchdog.cancel(false)
            }
        }

        /**
         * 词法归一化绝对路径：折叠重复 `/`、消解 `.` 与 `..`、剥离尾 `/`（根保留 `/`），
         * 防止 `//system`、`/system/.`、`/system/app/..` 等变体绕过 `PROTECTED_DELETE_ROOTS` 护栏。
         */
        internal fun normalizeProtectedPath(path: String): String {
            val trimmed = path.trim()
            if (trimmed.isEmpty()) return "/"
            val parts = ArrayDeque<String>()
            for (seg in trimmed.split('/')) {
                when (seg) {
                    "", "." -> Unit
                    ".." -> if (parts.isNotEmpty()) parts.removeLast()
                    else -> parts.addLast(seg)
                }
            }
            return if (parts.isEmpty()) "/" else "/" + parts.joinToString("/")
        }
    }
}
