package com.mine.mio.feature.logcat

import android.content.Context
import android.net.Uri
import com.mine.mio.core.model.log.MineLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private const val CRASH_STORE_TAG = "CrashReportStore"

// 崩溃留档目录名（放 filesDir 持久保存）
private const val CrashDirName = "crash"
// 崩溃标记文件名：存在 = 上次会话以崩溃收场
private const val MarkerFileName = "crashed.marker"
// 留档文件命名：crash-<stamp>.txt 堆栈 / .log 会话录制 / -dump.log 系统缓冲转储
private const val CrashFilePrefix = "crash-"
private const val StackSuffix = ".txt"
private const val SessionLogSuffix = ".log"
private const val DumpLogSuffix = "-dump.log"
// LogcatRecorder 缓存文件名前缀，崩溃时据此抢救本轮会话日志
private const val RecorderCachePrefix = "logcat-"
// 最多保留的崩溃留档数，超出按时间删最旧
private const val MaxReports = 20
// 系统缓冲兜底转储的行数与读取线程等待上限
private const val LogcatDumpLines = 500
private const val DumpTimeoutMs = 1500L

// 一份崩溃留档：id = 崩溃时刻戳，字典序即时间序；另两项标记有无抢救日志与转储
data class CrashReport(
    val id: String,
    val hasSessionLog: Boolean,
    val hasDumpLog: Boolean,
)

// 崩溃留档存取：写路径供 CrashGuard（app 壳）在垂死进程崩溃线程调用（静默降级、绝不二次抛出）；
// 读路径供 MainActivity 与崩溃兜底调试页 VM 消费。状态全在磁盘，不依赖 Koin 就绪。
class CrashReportStore(private val context: Context) {

    // 仅 exportTo 用（SAF 拷贝走 IO 协程）
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val crashDir get() = File(context.filesDir, CrashDirName)

    // 崩溃标记是否存在（MainActivity onCreate 最先查，决定进兜底页还是正常导航）
    fun hasCrashMarker(): Boolean = File(crashDir, MarkerFileName).exists()

    // 清除崩溃标记（兜底页「正常进入应用」）
    fun clearCrashMarker() {
        runCatching { File(crashDir, MarkerFileName).delete() }
    }

    // 垂死进程留档（CrashGuard 在崩溃线程调用）：标记最后写，保证兜底页出现时堆栈已可读
    fun recordCrash(threadName: String, error: Throwable) {
        runCatching {
            crashDir.mkdirs()
            // SimpleDateFormat 非线程安全，崩溃线程可能并发进入，每次本地创建避免竞态损坏时间戳
            val id = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
            writeStack(id, threadName, error)
            rescueRecorderLog(id)
            dumpLogcatBuffer(id)
            trimOldReports()
            File(crashDir, MarkerFileName).writeText(id)
        }
    }

    // 留档列表（新→旧），空目录/脏数据一律回空表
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

    // 读某份崩溃的堆栈全文（缺失回空串；按 2MB 上限截断防畸形日志 OOM）
    fun readStack(id: String): String = runCatching {
        val file = stackFileRaw(id)
        if (!file.isFile) return@runCatching ""
        file.inputStream().use { input ->
            val buf = ByteArray(8192)
            val out = java.io.ByteArrayOutputStream()
            var total = 0
            while (total < MAX_STACK_READ_BYTES) {
                val read = input.read(buf, 0, minOf(buf.size, MAX_STACK_READ_BYTES - total))
                if (read <= 0) break
                out.write(buf, 0, read)
                total += read
            }
            out.toString(Charsets.UTF_8.name())
        }
    }.getOrDefault("")

    fun stackFile(id: String): File? = stackFileRaw(id).takeIf { it.exists() }

    fun sessionLogFile(id: String): File? = sessionLogFileRaw(id).takeIf { it.exists() }

    fun dumpLogFile(id: String): File? = dumpLogFileRaw(id).takeIf { it.exists() }

    // 删除一份留档（三件套一起删）
    fun deleteReport(id: String) {
        runCatching {
            stackFileRaw(id).delete()
            sessionLogFileRaw(id).delete()
            dumpLogFileRaw(id).delete()
        }
    }

    // 导出：在 IO 线程把留档文件拷到 SAF 目标 Uri，结果切回 Main.immediate 回吐，避免 IO 线程操作 Compose Snackbar。
    fun exportTo(file: File, uri: Uri, onResult: (Boolean) -> Unit = {}) {
        val resolver = context.contentResolver
        scope.launch {
            val ok = try {
                resolver.openOutputStream(uri)?.use { output ->
                    file.inputStream().use { input -> input.copyTo(output) }
                } != null
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                MineLog.w(CRASH_STORE_TAG, "export crash report failed: file=${file.name} uri=$uri", e)
                false
            }
            withContext(Dispatchers.Main.immediate) { onResult(ok) }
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

    // 抢救本轮会话日志：cacheDir 里最新的录制缓存即崩溃现场（末尾若干行，崩溃点总在末尾）
    private fun rescueRecorderLog(id: String) {
        runCatching {
            val latest = context.cacheDir.listFiles()
                ?.filter { it.name.startsWith(RecorderCachePrefix) }
                ?.maxByOrNull { it.lastModified() }
                ?: return
            latest.copyTo(sessionLogFileRaw(id), overwrite = true)
        }
    }

    // 系统缓冲兜底转储：logcat -d 末段，合并 stderr 防管道死锁，读取线程限时，超时强杀
    private fun dumpLogcatBuffer(id: String) {
        runCatching {
            val process = ProcessBuilder(
                "logcat", "-d", "-v", "threadtime", "-t", LogcatDumpLines.toString()
            ).redirectErrorStream(true).start()
            val target = dumpLogFileRaw(id)
            val copyThread = Thread {
                runCatching {
                    process.inputStream.use { input ->
                        target.outputStream().use { output -> input.copyTo(output) }
                    }
                }
            }
            copyThread.start()
            // 超时即强杀，崩溃线程绝不无限等待
            copyThread.join(DumpTimeoutMs)
            process.destroy()
            if (process.isAlive) process.destroyForcibly()
        }
    }

    // 超出保留上限时删最旧（按 id 字典序 = 时间序）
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

private const val MAX_STACK_READ_BYTES = 2 * 1024 * 1024
