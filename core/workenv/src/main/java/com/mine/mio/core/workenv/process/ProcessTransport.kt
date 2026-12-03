package com.mine.mio.core.workenv.process

import java.io.BufferedOutputStream
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.attribute.PosixFilePermissions
import java.util.concurrent.TimeUnit

// 命令启动规格：各平台 ShellBackend（Android 原生 / proot / Linux / Windows）统一产出，
// 由 ProcessLauncher 接管直写日志文件与进程句柄生命周期。
data class ShellLaunchSpec(
    val argv: List<String>,
    val env: Map<String, String> = emptyMap(),
    val workingDirectory: File? = null,
    val mode: String,
    val unsetEnv: Set<String> = emptySet(),
)

// 受管进程传输句柄：封装 stdin 写入、信号、等待退出与进程树回收，隔离管道与未来 PTY 实现。
interface ManagedProcessHandle {
    val isAlive: Boolean
    val exitCode: Int?
    fun writeInput(bytes: ByteArray)
    fun sendEof()
    fun sendInterrupt()
    fun awaitExit(timeoutMs: Long): Boolean
    fun destroyTree()
}

// 可选 PTY 扩展端口（桌面端 ConPTY / Unix PTY 后续接入，纯 JVM/Android 缺省 null 走直写文件管道）。
interface PtyProcessProvider {
    fun start(spec: ShellLaunchSpec, logFile: File): ManagedProcessHandle?
}

// 统一进程启动器：启动前创建日志文件（POSIX 0600 尽力设置），stdout+stderr 合并直写文件，
// 启动第 0 秒起即可并发读取增量日志。
object ProcessLauncher {

    private val OWNER_RW = runCatching { PosixFilePermissions.fromString("rw-------") }.getOrNull()

    fun start(
        spec: ShellLaunchSpec,
        logFile: File,
        ptyProvider: PtyProcessProvider? = null,
    ): ManagedProcessHandle {
        prepareLogFile(logFile)
        ptyProvider?.start(spec, logFile)?.let { return it }
        val process = ProcessBuilder(spec.argv)
            .redirectErrorStream(true)
            .redirectOutput(ProcessBuilder.Redirect.to(logFile))
            .apply {
                spec.workingDirectory?.let { directory(it) }
                val procEnv = environment()
                if (spec.unsetEnv.isNotEmpty()) {
                    val targets = spec.unsetEnv.mapTo(HashSet()) { it.uppercase() }
                    procEnv.keys.removeIf { it.uppercase() in targets }
                }
                if (spec.env.isNotEmpty()) procEnv.putAll(spec.env)
            }
            .start()
        return PipeProcessHandle(process)
    }

    internal fun prepareLogFile(logFile: File) {
        logFile.parentFile?.mkdirs()
        if (!logFile.exists()) {
            logFile.createNewFile()
        } else {
            logFile.writeBytes(ByteArray(0))
        }
        OWNER_RW?.let { perms ->
            runCatching { Files.setPosixFilePermissions(logFile.toPath(), perms) }
        }
    }
}

// 标准管道进程句柄：输出已由 OS 直写 logFile，本句柄持有 stdin 与进程树回收权。
internal class PipeProcessHandle(
    private val process: Process,
) : ManagedProcessHandle {

    private val writeLock = Any()
    private val stdin = BufferedOutputStream(process.outputStream)

    @Volatile
    private var stdinClosed = false

    override val isAlive: Boolean get() = process.isAlive

    override val exitCode: Int?
        get() = if (process.isAlive) null else runCatching { process.exitValue() }.getOrNull()

    override fun writeInput(bytes: ByteArray) {
        synchronized(writeLock) {
            if (stdinClosed || !process.isAlive) {
                throw IOException("进程已结束或输入流已关闭，无法写入")
            }
            stdin.write(bytes)
            stdin.flush()
        }
    }

    override fun sendEof() {
        synchronized(writeLock) {
            if (stdinClosed) return
            stdinClosed = true
            runCatching { stdin.flush() }
            runCatching { stdin.close() }
        }
    }

    override fun sendInterrupt() {
        synchronized(writeLock) {
            if (!process.isAlive) return
            // 非 Windows 平台在无 PTY 管道下主动投递真实 SIGINT 给子进程树，避免 0x03 被非交互进程静默忽略
            if (!IS_WINDOWS) {
                sendPosixSigint(process)
            }
            if (!stdinClosed) {
                runCatching {
                    stdin.write(0x03)
                    stdin.flush()
                }
            }
        }
    }

    override fun awaitExit(timeoutMs: Long): Boolean =
        process.waitFor(timeoutMs.coerceAtLeast(1L), TimeUnit.MILLISECONDS)

    override fun destroyTree() {
        sendEof()
        destroyProcessTree(process)
    }

    companion object {
        private val IS_WINDOWS: Boolean =
            System.getProperty("os.name").orEmpty().contains("windows", ignoreCase = true)

        internal fun sendPosixSigint(process: Process) {
            val pids = buildList {
                runCatching {
                    process.toHandle().descendants().forEach { child -> add(child.pid()) }
                }
                runCatching { add(process.pid()) }
            }.distinct()
            if (pids.isEmpty()) return
            runCatching {
                val argv = listOf("kill", "-INT") + pids.map { it.toString() }
                ProcessBuilder(argv).redirectErrorStream(true).start().waitFor(300, TimeUnit.MILLISECONDS)
            }
        }

        // 尽量递归收割子进程树（Windows/Linux JVM 9+ 与 Android 14+ 生效；低版本 Android 退回 destroyForcibly）
        internal fun destroyProcessTree(process: Process) {
            runCatching {
                process.toHandle().descendants().forEach { child ->
                    runCatching { child.destroyForcibly() }
                }
            }
            process.destroyForcibly()
        }
    }
}
