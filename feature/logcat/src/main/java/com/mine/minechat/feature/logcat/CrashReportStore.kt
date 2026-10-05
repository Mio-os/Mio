package com.mine.minechat.feature.logcat

import android.content.Context
import android.net.Uri
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

// 崩溃留档目录名（放 filesDir 持久保存，不随 cacheDir 清扫丢失）
private const val CrashDirName = "crash"
// 崩溃标记文件名：存在 = 上次会话以崩溃收场
private const val MarkerFileName = "crashed.marker"
// 留档文件命名：crash-<stamp>.txt 堆栈 / crash-<stamp>.log 抢救的会话录制 / crash-<stamp>-dump.log 系统缓冲转储
private const val CrashFilePrefix = "crash-"
private const val StackSuffix = ".txt"
private const val SessionLogSuffix = ".log"
private const val DumpLogSuffix = "-dump.log"
// LogcatRecorder 缓存文件名前缀（保持一致，崩溃时据此抢救本轮会话日志）
private const val RecorderCachePrefix = "logcat-"
// 最多保留的崩溃留档数，超出按时间删最旧
private const val MaxReports = 20
// 系统缓冲兜底转储：行数 + 读取线程等待上限（垂死进程必须有限等待，宁可截断不可卡死崩溃线程）
private const val LogcatDumpLines = 500
private const val DumpTimeoutMs = 1500L

/**
 * 一份崩溃留档。[id] = 崩溃时刻戳（yyyyMMdd-HHmmss，字典序即时间序）；
 * [hasSessionLog] 崩溃时抢救到的 LogcatRecorder 会话日志（常开录制/手动录制开着才有）；
 * [hasDumpLog] 崩溃瞬间系统缓冲转储（logcat -d 末段，无论开关都有，兜底）。
 */
data class CrashReport(
    val id: String,
    val hasSessionLog: Boolean,
    val hasDumpLog: Boolean,
)

/**
 * 崩溃留档存取（同步文件 API）：
 * - 写路径供 CrashGuard（app 壳）在垂死进程的崩溃线程上调用——全程 runCatching 静默降级、
 *   子进程读取有硬超时，任何失败都不阻断交还系统默认处理器；
 * - 读路径供 MainActivity（标记查询 → 兜底路由）与崩溃兜底调试页 VM 消费。
 * Koin 单例供 VM 用；CrashGuard 自持一个实例（不依赖 Koin 就绪，状态全在磁盘，两实例天然一致）。
 */
class CrashReportStore(private val context: Context) {

    // 仅 exportTo 用（SAF 拷贝走 IO 协程，同 LogcatRecorder.exportTo 模式）
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val crashDir get() = File(context.filesDir, CrashDirName)
    private val stampFormat = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US)

    /** 崩溃标记是否存在（MainActivity onCreate 最先查，决定进兜底页还是正常导航）。 */
    fun hasCrashMarker(): Boolean = File(crashDir, MarkerFileName).exists()

    /** 清除崩溃标记（兜底页「正常进入应用」）。 */
    fun clearCrashMarker() {
        runCatching { File(crashDir, MarkerFileName).delete() }
    }

    /**
     * 垂死进程留档（CrashGuard 在崩溃线程调用）：
     * 堆栈 → 抢救录制日志 → 系统缓冲转储 → 修剪旧档 → 最后写标记。
     * 标记最后写：兜底页出现时堆栈必定已可读；整体失败静默，绝不二次抛出。
     */
    fun recordCrash(threadName: String, error: Throwable) {
        runCatching {
            crashDir.mkdirs()
            val id = stampFormat.format(Date())
            writeStack(id, threadName, error)
            rescueRecorderLog(id)
            dumpLogcatBuffer(id)
            trimOldReports()
            File(crashDir, MarkerFileName).writeText(id)
        }
    }

    /** 留档列表（新→旧），空目录/脏数据一律回空表。 */
    fun listReports(): List<CrashReport> = runCatching {
        crashDir.listFiles()
            ?.filter { it.name.startsWith(CrashFilePrefix) && it.name.endsWith(StackSuffix) }
            ?.map { file ->
                val id = file.name.removePrefix(CrashFilePrefix).removeSuffix(StackSuffix)
                CrashReport(
                    id = id,
                    hasSessionLog = sessionLogFileRaw(id).exists(),
                    hasDumpLog = dumpLogFileRaw(id).exists(),
                )
            }
            ?.sortedByDescending { it.id }
            ?: emptyList()
    }.getOrDefault(emptyList())

    /** 读某份崩溃的堆栈全文（缺失回空串）。 */
    fun readStack(id: String): String = runCatching { stackFileRaw(id).readText() }.getOrDefault("")

    fun stackFile(id: String): File? = stackFileRaw(id).takeIf { it.exists() }

    fun sessionLogFile(id: String): File? = sessionLogFileRaw(id).takeIf { it.exists() }

    fun dumpLogFile(id: String): File? = dumpLogFileRaw(id).takeIf { it.exists() }

    /** 删除一份留档（堆栈 + 会话日志 + 转储三件套一起删）。 */
    fun deleteReport(id: String) {
        runCatching {
            stackFileRaw(id).delete()
            sessionLogFileRaw(id).delete()
            dumpLogFileRaw(id).delete()
        }
    }

    /**
     * 导出：把留档文件全量拷到 SAF 目标 Uri。写结果经 [onResult] 回吐
     * （2026-10-02 回音统一——原 runCatching 成败双吞）；回调在 IO 协程上发，
     * 调用方只做非挂起的 snackbarState.show（快照状态，线程安全）。
     */
    fun exportTo(file: File, uri: Uri, onResult: (Boolean) -> Unit = {}) {
        val resolver = context.contentResolver
        scope.launch {
            val ok = runCatching {
                resolver.openOutputStream(uri)?.use { output ->
                    file.inputStream().use { input -> input.copyTo(output) }
                } != null
            }.getOrDefault(false)
            onResult(ok)
        }
    }

    // ---- 以下为 recordCrash 内部步骤，各自独立吞错 ----

    private fun writeStack(id: String, threadName: String, error: Throwable) {
        runCatching {
            stackFileRaw(id).writeText(
                buildString {
                    appendLine("崩溃时间: $id")
                    appendLine("崩溃线程: $threadName")
                    appendLine("进程包名: ${context.packageName}")
                    appendLine()
                    appendLine("==== 异常堆栈 ====")
                    append(error.stackTraceToString())
                }
            )
        }
    }

    /**
     * 抢救本轮会话日志：LogcatRecorder 每 100ms 落盘，cacheDir 里最新一份即崩溃现场。
     * 注意内容为**末尾 ≤3000 行**（性能债务 #8 的磁盘裁剪所致，非全程）——崩溃点总在末尾，够用；
     * 若崩溃发生在极早处且日志量巨大，仍需靠 [dumpLogcatBuffer] 的 `logcat -d` 末段兜底。
     */
    private fun rescueRecorderLog(id: String) {
        runCatching {
            val latest = context.cacheDir.listFiles()
                ?.filter { it.name.startsWith(RecorderCachePrefix) }
                ?.maxByOrNull { it.lastModified() }
                ?: return
            latest.copyTo(sessionLogFileRaw(id), overwrite = true)
        }
    }

    /** 系统缓冲兜底转储（开关未开/无录制文件时的最后防线）：logcat -d 末段，读取线程限时。 */
    private fun dumpLogcatBuffer(id: String) {
        runCatching {
            val process = Runtime.getRuntime().exec(
                arrayOf("logcat", "-d", "-v", "threadtime", "-t", LogcatDumpLines.toString())
            )
            val target = dumpLogFileRaw(id)
            val copyThread = Thread {
                runCatching {
                    process.inputStream.use { input ->
                        target.outputStream().use { output -> input.copyTo(output) }
                    }
                }
            }
            copyThread.start()
            // 超时即强杀：流被关闭后读取线程自然收尾，崩溃线程绝不无限等待
            copyThread.join(DumpTimeoutMs)
            process.destroy()
        }
    }

    /** 超出保留上限时删最旧（按 id 字典序 = 时间序）。 */
    private fun trimOldReports() {
        runCatching {
            val ids = crashDir.listFiles()
                ?.filter { it.name.startsWith(CrashFilePrefix) && it.name.endsWith(StackSuffix) }
                ?.map { it.name.removePrefix(CrashFilePrefix).removeSuffix(StackSuffix) }
                ?.sorted()
                ?: return
            ids.dropLast(MaxReports).forEach { deleteReport(it) }
        }
    }

    private fun stackFileRaw(id: String) = File(crashDir, "$CrashFilePrefix$id$StackSuffix")

    private fun sessionLogFileRaw(id: String) = File(crashDir, "$CrashFilePrefix$id$SessionLogSuffix")

    private fun dumpLogFileRaw(id: String) = File(crashDir, "$CrashFilePrefix$id$DumpLogSuffix")
}
