package com.mine.minechat.feature.logcat

import android.app.Application
import android.net.Uri
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.BufferedWriter
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.ConcurrentLinkedQueue

// 保留行数上限：**界面与磁盘同一个数**（性能债务 #8——原先 3000 只管界面环形缓冲，磁盘全量无上限）
private const val MaxLines = 3000
// 磁盘裁剪的滞后量：行数涨到 MaxLines + 这个值才裁一次，摊薄重写成本 ⇒ 磁盘实际占用在 3000~4000 行之间摆动
private const val DiskTrimSlack = 1000
// UI 单行截断上限（磁盘保留完整行）
private const val UiMaxLineChars = 500
// UI 批量刷新间隔：logcat 出词极快，逐行刷会打爆重组
private const val FlushIntervalMs = 100L
// 单次刷进 UI 的最大行数
private const val FlushMaxLines = 400
// 缓存文件名前缀（重录开始时按前缀清扫旧文件）
private const val CacheFilePrefix = "logcat-"

/**
 * App 级录制引擎（Koin 单例）：录制生命周期由用户「开始/停止」决定，与页面进出无关——
 * 退出页面后继续录、缓存文件保留；重进页面时新 VM 直接续上本状态流。
 * 缓存文件只在「下一轮开始录制」时清旧开新；进程被杀后的孤儿文件也靠这次清扫兜底。
 *
 * 磁盘占用有界（2026-09-26，性能债务 #8）：界面与磁盘**同为末尾 [MaxLines] 行**，磁盘超过
 * `MaxLines + DiskTrimSlack` 时由 [maybeTrimDisk] 原地重写成末尾 [MaxLines] 行。停止后用户可点
 * 「清理」走 [clear] 把本轮记录（文件 + 界面行）整体丢掉。
 */
class LogcatRecorder(private val application: Application) {

    // 单例自持作用域：不随页面/VM 销毁而取消
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private val _uiState = MutableStateFlow(LogcatUiState())
    val uiState: StateFlow<LogcatUiState> = _uiState.asStateFlow()

    // 开始/停止状态迁移串行化（防连点交叠出双读取进程）
    private val captureMutex = Mutex()
    private var reader: LogcatReader? = null
    private var readerJob: Job? = null
    private var flushJob: Job? = null
    private var diskWriter: BufferedWriter? = null
    private var diskFile: File? = null
    // 已写进磁盘文件的行数（只统计真正写成功的；裁剪后按裁完的实际行数回写）。持锁访问。
    private var diskLineCount = 0
    // 上次裁剪失败时的行数（-1 = 没失败过）：失败后要再涨满一个 slack 才重试，避免每 100ms 空转重试
    private var trimFailedAt = -1
    private val pendingLines = ConcurrentLinkedQueue<String>()

    fun start() {
        if (_uiState.value.phase == LogcatPhase.Recording) return
        // 先占位成录制中（同时清掉上一轮的 UI 行），再串行做「清理旧录制 + 起新读取」
        _uiState.value = LogcatUiState(phase = LogcatPhase.Recording)
        scope.launch {
            captureMutex.withLock {
                finishCapture(keepFile = false)
                beginReader()
            }
        }
    }

    fun stop() {
        if (_uiState.value.phase != LogcatPhase.Recording) return
        _uiState.update { it.copy(phase = LogcatPhase.Stopped) }
        scope.launch {
            captureMutex.withLock { finishCapture(keepFile = true) }
        }
    }

    /**
     * 清理（仅「已停止」可用）：把本轮记录整体丢掉——删缓存文件 + 清空界面行，回「未开始」态。
     * 回到未开始而不是留在已停止：文件已经没了，留在已停止会留下一个点了没反应的「导出」。
     */
    fun clear() {
        if (_uiState.value.phase == LogcatPhase.Recording) return
        // 先**同步**回空态（与 start() 同一手法：界面立刻清干净，不等下面的 IO）
        _uiState.value = LogcatUiState()
        scope.launch {
            captureMutex.withLock {
                finishCapture(keepFile = false, drain = false)
                pendingLines.clear()
            }
        }
    }

    /**
     * 导出：把磁盘文件（末尾 [MaxLines] 行，与界面所见同一批）拷到 SAF 目标 Uri。
     * 写结果经 [onResult] 回吐（2026-10-02 回音统一——原 runCatching 成败双吞、页面无感）；
     * 回调在 IO 协程上发，调用方只做非挂起的 snackbarState.show（快照状态，线程安全）。
     */
    fun exportTo(uri: Uri, onResult: (Boolean) -> Unit = {}) {
        val file = diskFile
        if (file == null) {
            onResult(false)
            return
        }
        val resolver = application.contentResolver
        scope.launch {
            val ok = withContext(Dispatchers.IO) {
                runCatching {
                    resolver.openOutputStream(uri)?.use { output ->
                        file.inputStream().use { input -> input.copyTo(output) }
                    } != null
                }.getOrDefault(false)
            }
            onResult(ok)
        }
    }

    /** 起一轮新录制：清扫旧缓存 + 新缓存文件 + logcat 读取（IO）+ 批量刷新循环。 */
    private fun beginReader() {
        pendingLines.clear()
        diskLineCount = 0
        trimFailedAt = -1
        // 清掉历史残留（含进程被杀留下的孤儿文件），cacheDir 不越积越多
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
            // 缓存文件都开不出来，直接退回停止态
            _uiState.update { it.copy(phase = LogcatPhase.Stopped) }
            return
        }
        diskFile = file
        diskWriter = writer
        _uiState.update { it.copy(exportFileName = fileName) }

        val logcatReader = LogcatReader(onLine = ::onLogLine)
        reader = logcatReader
        readerJob = scope.launch(Dispatchers.IO) { logcatReader.start() }
        flushJob = scope.launch { flushLoop() }
    }

    /** 读取回调（IO 线程）：磁盘逐行写 + 进 UI 待刷队列。 */
    private fun onLogLine(line: String) {
        synchronized(this) {
            val writer = diskWriter
            if (writer != null && runCatching { writer.appendLine(line) }.isSuccess) diskLineCount++
        }
        pendingLines.add(line)
    }

    private suspend fun flushLoop() {
        while (true) {
            delay(FlushIntervalMs)
            synchronized(this) {
                runCatching { diskWriter?.flush() }
                maybeTrimDisk()
            }
            drainPending()
        }
    }

    /**
     * 磁盘裁剪（**调用方须持锁**）：行数涨过 `MaxLines + DiskTrimSlack` 就把文件重写成末尾 [MaxLines] 行。
     *
     * 写句柄必须**先关掉再裁**：裁剪是「临时文件改名覆盖原文件」，仍开着的旧句柄指向被换掉的旧 inode，
     * 继续写等于写进一个没人认得的文件（日志静默丢失）。故关 → 裁 → 以追加模式重开，全程持锁 ——
     * 读取线程在这几十毫秒里被挡住，不会写进半截。重写 I/O 被 [DiskTrimSlack] 摊薄。
     */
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
            // 裁不动（磁盘满等）：记下位置，等再涨一个 slack 才重试；文件继续追加，不能因为裁不了就不录
            trimFailedAt = diskLineCount
        }
        // 追加模式重开（UTF-8，与开新文件时的 file.writer() 同默认字符集）
        diskWriter = runCatching { FileOutputStream(file, true).bufferedWriter() }.getOrNull()
    }

    /** 队列 → UI 状态：单次最多 [FlushMaxLines] 行，逐行截断，界面缓冲只留末尾 [MaxLines] 行。 */
    private fun drainPending() {
        if (pendingLines.isEmpty()) return
        val batch = ArrayList<String>(FlushMaxLines)
        while (batch.size < FlushMaxLines) {
            batch.add(pendingLines.poll() ?: break)
        }
        if (batch.isEmpty()) return
        _uiState.update { state ->
            state.copy(
                lines = (state.lines + batch.map { it.take(UiMaxLineChars) }).takeLast(MaxLines),
                lineCount = state.lineCount + batch.size,
            )
        }
    }

    /** 停读取并关写盘；keepFile=false 时连缓存文件一起删（重录 / 清理）；drain=false 时余量直接丢弃（清理）。 */
    private suspend fun finishCapture(keepFile: Boolean, drain: Boolean = true) {
        reader?.stop()
        reader = null
        flushJob?.cancel()
        flushJob = null
        // 等读取循环真正收尾（进程销毁后流关闭即返回），把流内余量落盘
        readerJob?.join()
        readerJob = null
        if (drain) drainPending() else pendingLines.clear()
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
