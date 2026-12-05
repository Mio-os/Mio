package com.mine.mio.core.designsystem.diagnostics

import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import com.mine.mio.core.model.log.MineLog
import com.mine.mio.core.model.log.ProbeGate
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.io.BufferedWriter
import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit

data class UiProbeState(
    val uiPerfOn: Boolean = false,
    val scrollTraceOn: Boolean = false,
    val agentDebugOn: Boolean = false,
    val lineCount: Long = 0L,
    val fileBytes: Long = 0L,
    val exportFileName: String = FallbackExportName,
) {
    val hasLogFile: Boolean get() = fileBytes > 0L
}

private const val SidecarDirName = "ui_probes"
private const val FilePrefix = "mio-ui-probe-"
private const val FallbackExportName = "mio-ui-probe.log"
private const val MaxFileBytes = 10L * 1024L * 1024L
private const val TrimKeepBytes = 5L * 1024L * 1024L
private const val FlushIntervalMs = 500L

/**
 * 纯 Android 客户端运行期探针控制台 + 独立旁路日志文件：
 * - 全部开关仅驻内存，重启应用自动恢复关闭，绝不污染核心库或服务端；
 * - 全关时零文件、零后台线程、零热路径磁盘 IO；
 * - 摘要日志同步进 logcat（应用内「系统日志」页可见），高频逐帧明细仅入旁路文件防冲满 3,000 行缓冲。
 */
object UiProbeController {

    private val uiPerfTags = listOf("RichPerf", "RichRepro", "GeoProbe")
    private const val ScrollTag = "ChatScroll"
    private const val AgentTag = "Mio"

    private val _state = MutableStateFlow(UiProbeState())
    val state: StateFlow<UiProbeState> = _state.asStateFlow()

    @Volatile
    private var probeDir: File? = null

    private val ioLock = Any()
    private var executor: ScheduledExecutorService? = null
    private var writer: BufferedWriter? = null
    private var currentFile: File? = null
    private var currentBytes: Long = 0L
    private var currentLines: Long = 0L
    private var flushScheduled: Boolean = false

    init {
        ProbeGate.addListener { syncStateFromGate() }
        syncStateFromGate()
    }

    fun install(cacheDir: File) {
        probeDir = File(cacheDir, SidecarDirName)
        syncStateFromGate()
    }

    fun setUiPerf(enabled: Boolean) {
        ProbeGate.setUiPerf(enabled)
    }

    fun setScrollTrace(enabled: Boolean) {
        ProbeGate.setScrollTrace(enabled)
    }

    fun setAgentDebug(enabled: Boolean) {
        ProbeGate.setAgentDebug(enabled)
    }

    fun syncStateFromGate() {
        val uiPerf = ProbeGate.uiPerfOn
        val scroll = ProbeGate.scrollTraceOn
        val agent = ProbeGate.agentDebugOn
        uiPerfTags.forEach { MineLog.setSilenced(it, !uiPerf) }
        MineLog.setSilenced(ScrollTag, !scroll)
        _state.update {
            it.copy(
                uiPerfOn = uiPerf,
                scrollTraceOn = scroll,
                agentDebugOn = agent,
            )
        }
    }

    /**
     * 决定一条探针日志是否同时进入系统 logcat：
     * - `ChatScroll` 高频逐帧坐标行（pass/bubble/ctrl/inp）仅入旁路文件，避免把应用内 3,000 行 Logcat 冲爆；
     * - 卡帧（jank）、慢测、缓存命中、以及 `RichPerf` / `FrameMetrics` / `Mio` 摘要双路输出。
     */
    fun shouldEmitToLogcat(tag: String, message: String): Boolean {
        if (tag != ScrollTag) return true
        return !isHighFrequencyScrollLine(message)
    }

    internal fun isHighFrequencyScrollLine(message: String): Boolean {
        val marker = message.indexOf(' ')
        if (marker < 0 || marker + 1 >= message.length) return false
        val body = message.substring(marker + 1)
        val afterSlot = if (body.startsWith("s")) {
            val sp = body.indexOf(' ')
            if (sp > 0 && sp + 1 < body.length) body.substring(sp + 1) else body
        } else {
            body
        }
        return afterSlot.startsWith("pass ") ||
            afterSlot.startsWith("bubble ") ||
            afterSlot.startsWith("ctrl ") ||
            afterSlot.startsWith("inp ")
    }

    fun isProbeTag(tag: String): Boolean = when (tag) {
        ScrollTag -> ProbeGate.scrollTraceOn
        "RichPerf", "RichRepro", "GeoProbe" -> ProbeGate.uiPerfOn
        AgentTag -> ProbeGate.agentDebugOn
        else -> false
    }

    /** 由 MioApp 日志汇点在探针开启时调用；主线程零磁盘 IO，异步批量写盘。 */
    fun append(level: MineLog.Level, tag: String, message: String, error: Throwable?) {
        if (!isProbeTag(tag)) return
        val dir = probeDir ?: return
        val line = formatProbeLine(level, tag, message, error)
        val exec = ensureExecutor()
        exec.execute {
            writeLineLocked(dir, line)
        }
    }

    fun exportTo(context: Context, uri: Uri, onResult: (Boolean) -> Unit) {
        val mainHandler = Handler(Looper.getMainLooper())
        val exec = synchronized(ioLock) { executor }
        if (exec == null) {
            mainHandler.post { onResult(false) }
            return
        }
        exec.execute {
            val ok = synchronized(ioLock) {
                runCatching { writer?.flush() }
                val file = currentFile?.takeIf { it.isFile && it.length() > 0L }
                file != null && runCatching {
                    context.contentResolver.openOutputStream(uri)?.use { out ->
                        file.inputStream().use { input -> input.copyTo(out) }
                    } != null
                }.getOrDefault(false)
            }
            mainHandler.post { onResult(ok) }
        }
    }

    fun clear() {
        val exec = synchronized(ioLock) { executor }
        if (exec == null) {
            _state.update { it.copy(lineCount = 0L, fileBytes = 0L, exportFileName = FallbackExportName) }
            return
        }
        exec.execute {
            synchronized(ioLock) {
                runCatching { writer?.flush() }
                runCatching { writer?.close() }
                writer = null
                currentFile?.delete()
                currentFile = null
                probeDir?.listFiles()?.filter { it.name.startsWith(FilePrefix) }?.forEach { it.delete() }
                currentBytes = 0L
                currentLines = 0L
                publishStatsLocked()
            }
        }
    }

    private fun ensureExecutor(): ScheduledExecutorService = synchronized(ioLock) {
        executor ?: Executors.newSingleThreadScheduledExecutor { r ->
            Thread(r, "MioUiProbeWriter").apply { isDaemon = true }
        }.also { executor = it }
    }

    private fun writeLineLocked(dir: File, line: String) {
        synchronized(ioLock) {
            if (writer == null) {
                openFreshFileLocked(dir) ?: return
            }
            val w = writer ?: return
            if (runCatching { w.appendLine(line) }.isSuccess) {
                currentLines++
                currentBytes += line.toByteArray(Charsets.UTF_8).size + 1L
                if (currentBytes > MaxFileBytes) {
                    trimCurrentFileLocked()
                }
                if (!flushScheduled) {
                    flushScheduled = true
                    executor?.schedule({ flushAndPublish() }, FlushIntervalMs, TimeUnit.MILLISECONDS)
                }
            }
        }
    }

    private fun flushAndPublish() {
        synchronized(ioLock) {
            flushScheduled = false
            runCatching { writer?.flush() }
            currentFile?.takeIf { it.isFile }?.let { currentBytes = it.length() }
            publishStatsLocked()
        }
    }

    private fun openFreshFileLocked(dir: File): BufferedWriter? {
        if (!dir.exists() && !dir.mkdirs()) return null
        dir.listFiles()?.filter { it.name.startsWith(FilePrefix) }?.forEach { it.delete() }
        val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
        val file = File(dir, "$FilePrefix$stamp.log")
        val opened = runCatching { BufferedWriter(file.writer(Charsets.UTF_8)) }.getOrNull() ?: return null
        currentFile = file
        writer = opened
        currentBytes = 0L
        currentLines = 0L
        publishStatsLocked()
        return opened
    }

    private fun trimCurrentFileLocked() {
        val file = currentFile ?: return
        runCatching { writer?.flush() }
        runCatching { writer?.close() }
        writer = null
        val trimmedBytes = trimFileTailBytes(file, TrimKeepBytes)
        currentBytes = trimmedBytes
        writer = runCatching { FileOutputStream(file, true).bufferedWriter(Charsets.UTF_8) }.getOrNull()
        publishStatsLocked()
    }

    private fun publishStatsLocked() {
        val name = currentFile?.name ?: FallbackExportName
        val lines = currentLines
        val bytes = currentBytes
        _state.update {
            it.copy(
                lineCount = lines,
                fileBytes = bytes,
                exportFileName = name,
            )
        }
    }

    internal fun formatProbeLine(
        level: MineLog.Level,
        tag: String,
        message: String,
        error: Throwable?,
    ): String {
        val time = SimpleDateFormat("HH:mm:ss.SSS", Locale.US).format(Date())
        val base = "$time ${level.name}/$tag: $message"
        return if (error == null) base else "$base | ${error.javaClass.simpleName}: ${error.message}"
    }

    internal fun trimFileTailBytes(file: File, keepBytes: Long): Long {
        if (!file.isFile) return 0L
        val len = file.length()
        if (len <= keepBytes) return len
        val tmp = File(file.parentFile, "${file.name}.tmp")
        return runCatching {
            RandomAccessFile(file, "r").use { raf ->
                raf.seek((len - keepBytes).coerceAtLeast(0L))
                // 跳过半行，从下一整行开始保留
                raf.readLine()
                FileOutputStream(tmp).use { out ->
                    val buf = ByteArray(16 * 1024)
                    while (true) {
                        val n = raf.read(buf)
                        if (n <= 0) break
                        out.write(buf, 0, n)
                    }
                }
            }
            if (file.delete() && tmp.renameTo(file)) file.length() else len
        }.getOrElse {
            runCatching { tmp.delete() }
            file.length()
        }
    }
}
