package com.mine.mio.feature.logcat

import android.app.Application
import android.net.Uri
import com.mine.mio.core.model.log.MineLog
import java.io.BufferedWriter
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

// 保留行数上限：界面与磁盘同一个数
private const val MaxLines = 3000
// 待刷队列硬上限：防止 logcat 爆发刷屏期间 pendingLines 无界膨胀触发 OOM（满后丢弃最旧）
internal const val MaxPendingLines = 8192
// 磁盘裁剪滞后量：涨到 MaxLines + 这个值才裁一次，摊薄重写成本
private const val DiskTrimSlack = 1000
// UI 单行截断上限（磁盘保留完整行）
private const val UiMaxLineChars = 500
// UI 批量刷新间隔：logcat 出词极快，逐行刷会打爆重组
private const val FlushIntervalMs = 100L
// 单次刷进 UI 的最大行数
private const val FlushMaxLines = 400
// 缓存文件名前缀（重录开始时按前缀清扫旧文件）
private const val CacheFilePrefix = "logcat-"
private const val LOGCAT_TAG = "LogcatRecorder"

// App 级录制引擎（Koin 单例）：录制生命周期随进程不随页面，退出页面继续录、重进页面续上状态流
// 磁盘占用有界：界面与磁盘同为末尾 [MaxLines] 行，超限由 [maybeTrimDisk] 原地重写
class LogcatRecorder internal constructor(
    private val application: Application,
    private val openLogcat: () -> Process,
) {
    constructor(application: Application) : this(application, ::openLogcatProcess)

    // 单例自持作用域：不随页面/VM 销毁而取消
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private val _uiState = MutableStateFlow(LogcatUiState())
    val uiState: StateFlow<LogcatUiState> = _uiState.asStateFlow()

    // 开始/停止状态迁移串行化（防连点交叠出双读取进程）
    private val captureMutex = Mutex()
    private val requestedCapture = AtomicLong()
    private var activeCapture = 0L
    private var reader: LogcatReader? = null
    private var readerJob: Job? = null
    private var flushJob: Job? = null
    private var diskWriter: BufferedWriter? = null
    private var diskFile: File? = null
    // 已写进磁盘文件的行数（持锁访问；裁剪后按实际行数回写）
    private var diskLineCount = 0
    // 上次裁剪失败时的行数（-1 = 没失败过）：失败后涨满一个 slack 才重试
    private var trimFailedAt = -1
    private val pendingLock = Any()
    private val pendingLines = ArrayDeque<String>()

    internal val pendingCount: Int
        get() = synchronized(pendingLock) { pendingLines.size }

    fun start() {
        if (_uiState.value.phase == LogcatPhase.Recording) return
        // 先占位成录制中（同时清掉上一轮的 UI 行），再串行做「清理旧录制 + 起新读取」
        val capture = requestedCapture.incrementAndGet()
        _uiState.value = LogcatUiState(phase = LogcatPhase.Recording)
        withCapture {
            finishCapture(keepFile = false)
            if (capture == requestedCapture.get()) beginReader(capture)
        }
    }

    fun stop() {
        if (_uiState.value.phase != LogcatPhase.Recording) return
        _uiState.update { it.copy(phase = LogcatPhase.Stopped) }
        withCapture { finishCapture(keepFile = true) }
    }

    // 清理（仅「已停止」可用）：删缓存文件 + 清空界面行，回「未开始」态
    fun clear() {
        if (_uiState.value.phase == LogcatPhase.Recording) return
        // 先同步回空态（界面立刻清干净，不等下面的 IO）
        requestedCapture.incrementAndGet()
        _uiState.value = LogcatUiState()
        withCapture { finishCapture(keepFile = false) }
    }

    // 在调用线程排入互斥锁，使相邻的开始、停止、清理、导出按请求顺序处理。
    private fun withCapture(block: suspend () -> Unit) {
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            captureMutex.withLock { withContext(Dispatchers.IO) { block() } }
        }
    }

    private inline fun updateCapture(id: Long, change: (LogcatUiState) -> LogcatUiState) {
        _uiState.update { if (requestedCapture.get() == id) change(it) else it }
    }

    // 导出：在 IO 线程把磁盘文件拷到 SAF 目标 Uri；结果切回 Main.immediate 回吐，避免在 IO 线程触碰 Compose Snackbar 状态。
    fun exportTo(uri: Uri, onResult: (Boolean) -> Unit = {}) {
        withCapture {
            val file = diskFile
            val ok = file != null && try {
                application.contentResolver.openOutputStream(uri)?.use { output ->
                    file.inputStream().use { input -> input.copyTo(output) }
                } != null
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                MineLog.w(LOGCAT_TAG, "export logcat failed: uri=$uri", e)
                false
            }
            withContext(Dispatchers.Main.immediate) { onResult(ok) }
        }
    }

    // 起一轮新录制：清扫旧缓存 + 新缓存文件 + logcat 读取（IO）+ 批量刷新循环
    private fun beginReader(capture: Long) {
        activeCapture = capture
        diskLineCount = 0
        trimFailedAt = -1
        // 清掉历史残留（含孤儿文件），cacheDir 不越积越多
        runCatching {
            application.cacheDir.listFiles()
                ?.filter { it.name.startsWith(CacheFilePrefix) }
                ?.forEach { it.delete() }
        }
        val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
        val fileName = "$CacheFilePrefix$stamp.log"
        val file = File(application.cacheDir, fileName)
        val writer = runCatching { BufferedWriter(file.writer()) }.getOrNull()
        if (writer == null) {
            // 缓存文件开不出来，直接退回停止态
            updateCapture(capture) { it.copy(phase = LogcatPhase.Stopped) }
            return
        }
        diskFile = file
        diskWriter = writer
        updateCapture(capture) { it.copy(exportFileName = fileName) }

        val logcatReader = LogcatReader(openLogcat, ::onLogLine)
        reader = logcatReader
        readerJob = scope.launch(Dispatchers.IO) {
            try {
                logcatReader.start()
            } catch (_: IOException) {
                // 操作系统无法启动读取器时也走同一个收尾入口。
            } finally {
                withCapture {
                    if (reader === logcatReader) {
                        finishCapture(keepFile = true)
                        updateCapture(capture) { it.copy(phase = LogcatPhase.Stopped) }
                    }
                }
            }
        }
        flushJob = scope.launch { flushLoop(capture) }
    }

    // 读取回调（IO 线程）：磁盘逐行写 + 进有界 UI 待刷队列
    private fun onLogLine(line: String) {
        synchronized(this) {
            val writer = diskWriter
            if (writer != null && runCatching { writer.appendLine(line) }.isSuccess) diskLineCount++
        }
        enqueuePendingLine(line)
    }

    internal fun enqueuePendingLine(line: String) {
        val clipped = line.take(UiMaxLineChars)
        synchronized(pendingLock) {
            if (pendingLines.size >= MaxPendingLines) {
                pendingLines.removeFirst()
            }
            pendingLines.addLast(clipped)
        }
    }

    internal fun pendingSnapshot(): List<String> = synchronized(pendingLock) { pendingLines.toList() }

    private suspend fun flushLoop(capture: Long) {
        while (true) {
            delay(FlushIntervalMs)
            withContext(Dispatchers.IO) {
                synchronized(this@LogcatRecorder) {
                    runCatching { diskWriter?.flush() }
                    maybeTrimDisk()
                }
            }
            drainPending(capture, all = false)
        }
    }

    // 磁盘裁剪（调用方须持锁且位于 Dispatchers.IO）：涨过 MaxLines + DiskTrimSlack 就把文件重写成末尾 [MaxLines] 行
    // 句柄必须先关再裁（改名覆盖后旧句柄指向旧 inode），裁完以追加模式重开，全程持锁
    private fun maybeTrimDisk() {
        if (diskLineCount <= MaxLines + DiskTrimSlack) return
        if (trimFailedAt >= 0 && diskLineCount - trimFailedAt < DiskTrimSlack) return
        val file = diskFile ?: return
        runCatching { diskWriter?.flush() }
        runCatching { diskWriter?.close() }
        val kept = LogFileTrimmer.trimTail(file, MaxLines)
        if (kept >= 0) {
            diskLineCount = kept
            trimFailedAt = -1
        } else {
            // 裁不动（磁盘满等）：记下位置等涨满一个 slack 再重试；文件继续追加
            trimFailedAt = diskLineCount
            MineLog.w(LOGCAT_TAG, "trim logcat disk file failed at lineCount=$diskLineCount")
        }
        // 追加模式重开（UTF-8）
        diskWriter = runCatching { FileOutputStream(file, true).bufferedWriter() }.getOrNull()
    }

    // 队列 → UI 状态：单次最多 [FlushMaxLines] 行，逐行截断，界面缓冲只留末尾 [MaxLines] 行
    private fun drainPending(capture: Long, all: Boolean) {
        val tail = ArrayDeque<String>(FlushMaxLines)
        var count = 0L
        synchronized(pendingLock) {
            while (pendingLines.isNotEmpty()) {
                val line = pendingLines.removeFirst()
                if (tail.size == MaxLines) tail.removeFirst()
                tail.addLast(line)
                count++
                if (!all && count == FlushMaxLines.toLong()) break
            }
        }
        if (count == 0L) return
        updateCapture(capture) { state ->
            val keep = minOf(state.lines.size, MaxLines - tail.size)
            val lines = buildList(keep + tail.size) {
                addAll(state.lines.subList(state.lines.size - keep, state.lines.size))
                addAll(tail)
            }
            state.copy(lines = lines, lineCount = state.lineCount + count)
        }
    }

    // 停止时收齐最后一批，清理或开始新轮时丢弃旧队列。
    private suspend fun finishCapture(keepFile: Boolean) {
        reader?.stop()
        reader = null
        flushJob?.cancelAndJoin()
        flushJob = null
        // 等读取循环真正收尾，把流内余量落盘
        readerJob?.join()
        readerJob = null
        if (keepFile) {
            drainPending(activeCapture, all = true)
        } else {
            synchronized(pendingLock) { pendingLines.clear() }
        }
        synchronized(this) {
            runCatching { diskWriter?.flush() }
            runCatching { diskWriter?.close() }
            diskWriter = null
        }
        if (!keepFile) {
            runCatching { diskFile?.delete() }
            diskFile = null
        }
    }
}
