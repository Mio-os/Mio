package com.mine.mio.core.mobile

import android.content.Context
import android.content.Intent
import android.util.Base64
import com.mine.mio.core.device.DeviceOpResult
import com.mine.mio.core.device.DeviceScreenshot
import com.mine.mio.core.domain.privilege.PrivilegedShellExecutor
import com.mine.mio.core.model.AndroidPrivilegeTier
import com.mine.mio.core.model.log.MineLog
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.File
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject

sealed interface VirtualDisplayState {
    data object Inactive : VirtualDisplayState
    data class Active(
        val displayId: Int,
        val width: Int,
        val height: Int,
        val dpi: Int,
        val lastFramePath: String? = null,
    ) : VirtualDisplayState
}

/**
 * Android 后台虚拟副屏控制器（Koin single）：
 * - 通过 Root `app_process` 持有隔离的 `VirtualDisplay + ImageReader`；
 * - 支持在后台副屏启动任意 App（`am start --display`）、零弹窗抓取真实画面、定点派发 `input -d <id>` 触控与滑动、
 *   以及把任务无缝迁移回主屏（`move_to_main`）；
 * - 任何异常或停用均会立即释放底层虚拟屏，杜绝僵尸显示残留。
 */
class VirtualDisplayController(
    private val appContext: Context,
    private val privilegedShell: PrivilegedShellExecutor? = null,
) {
    private val mutex = Mutex()
    private val _state = MutableStateFlow<VirtualDisplayState>(VirtualDisplayState.Inactive)
    val state: StateFlow<VirtualDisplayState> = _state.asStateFlow()

    val activeDisplayId: Int?
        get() = (_state.value as? VirtualDisplayState.Active)?.displayId

    private var proc: Process? = null
    private var stdin: BufferedWriter? = null
    private var stdout: BufferedReader? = null

    suspend fun ensureStarted(
        width: Int = VirtualDisplayPolicy.DEFAULT_WIDTH,
        height: Int = VirtualDisplayPolicy.DEFAULT_HEIGHT,
        dpi: Int = VirtualDisplayPolicy.DEFAULT_DPI,
    ): Result<Int> = mutex.withLock {
        withContext(Dispatchers.IO) {
            if (privilegedShell?.effectiveTier() != AndroidPrivilegeTier.ROOT) {
                return@withContext Result.failure(
                    IllegalStateException("后台虚拟副屏仅允许在已授权 Root 档位启动，请先到「设置 → 权限」开启 Root 权限。"),
                )
            }
            val existing = _state.value as? VirtualDisplayState.Active
            if (existing != null && proc?.isAlive == true) {
                return@withContext Result.success(existing.displayId)
            }
            teardownLocked()
            runCatching {
                val apkPath = appContext.applicationInfo.sourceDir
                require(apkPath.isNotBlank() && File(apkPath).isFile) { "无法定位应用 APK 路径" }
                val mainClass = VirtualDisplayBridgeMain::class.java.name
                val launchCmd = "CLASSPATH=${shellQuote(apkPath)} app_process /system/bin $mainClass"
                val pb = ProcessBuilder("su", "-c", launchCmd)
                pb.redirectErrorStream(true)
                val p = pb.start()
                val writer = BufferedWriter(OutputStreamWriter(p.outputStream, Charsets.UTF_8))
                val reader = BufferedReader(InputStreamReader(p.inputStream, Charsets.UTF_8))
                proc = p
                stdin = writer
                stdout = reader

                val initReq = JSONObject()
                    .put("width", width)
                    .put("height", height)
                    .put("dpi", dpi)
                writer.write(initReq.toString())
                writer.newLine()
                writer.flush()

                val displayId = readReadyDisplayId(reader, p)
                _state.value = VirtualDisplayState.Active(displayId, width, height, dpi)
                MineLog.w(TAG, "后台虚拟副屏已就绪：displayId=$displayId (${width}x$height @${dpi}dpi)")
                displayId
            }.onFailure { err ->
                teardownLocked()
                MineLog.e(TAG, "启动后台虚拟副屏失败：${err.message}", err)
            }
        }
    }

    suspend fun launchApp(packageName: String): DeviceOpResult<String> = withContext(Dispatchers.IO) {
        val displayId = activeDisplayId ?: return@withContext DeviceOpResult.Err("虚拟副屏未启动")
        val launchIntent = appContext.packageManager.getLaunchIntentForPackage(packageName)
            ?: return@withContext DeviceOpResult.Err("未找到可启动入口：$packageName")
        val comp = launchIntent.component?.flattenToShortString()
        val cmd = if (comp != null) {
            "am start --display $displayId -W -a ${Intent.ACTION_MAIN} -c ${Intent.CATEGORY_LAUNCHER} -n ${shellQuote(comp)}"
        } else {
            "am start --display $displayId -W -p ${shellQuote(packageName)}"
        }
        val (exit, out) = runRootCmd(cmd, 12_000L)
        if (exit == 0) {
            DeviceOpResult.Ok("已在后台虚拟副屏 #$displayId 启动 $packageName")
        } else {
            DeviceOpResult.Err("在副屏 #$displayId 启动 $packageName 失败：${out.take(240)}")
        }
    }

    suspend fun captureFrame(outFile: File, quality: Int = 82, maxEdge: Int = 1280): DeviceOpResult<DeviceScreenshot> =
        mutex.withLock {
            withContext(Dispatchers.IO) {
                val active = _state.value as? VirtualDisplayState.Active
                    ?: return@withContext DeviceOpResult.Err("虚拟副屏未启动")
                val resp = sendCommandLocked(
                    JSONObject()
                        .put("cmd", "capture")
                        .put("quality", quality)
                        .put("maxEdge", maxEdge),
                ).getOrElse { return@withContext DeviceOpResult.Err("抓取虚拟副屏画面失败：${it.message}") }
                if (!resp.optBoolean("ok", false)) {
                    return@withContext DeviceOpResult.Err("虚拟副屏截屏失败：${resp.optString("error", "unknown")}")
                }
                val b64 = resp.optString("jpegBase64", "")
                if (b64.isBlank()) return@withContext DeviceOpResult.Err("虚拟副屏返回空图像数据")
                val bytes = runCatching { Base64.decode(b64, Base64.DEFAULT) }
                    .getOrElse { return@withContext DeviceOpResult.Err("虚拟副屏图像数据解码失败：${it.message}") }
                runCatching {
                    outFile.parentFile?.mkdirs()
                    outFile.writeBytes(bytes)
                }.getOrElse { return@withContext DeviceOpResult.Err("虚拟副屏截图落盘失败：${it.message}") }
                _state.value = active.copy(lastFramePath = outFile.absolutePath)
                DeviceOpResult.Ok(
                    DeviceScreenshot(
                        fileUri = "file://${outFile.absolutePath}",
                        screenWidth = resp.optInt("screenWidth", active.width),
                        screenHeight = resp.optInt("screenHeight", active.height),
                        imageWidth = resp.optInt("imageWidth", active.width),
                        imageHeight = resp.optInt("imageHeight", active.height),
                    ),
                )
            }
        }

    suspend fun tap(x: Int, y: Int, doubleClick: Boolean = false): DeviceOpResult<String> = withContext(Dispatchers.IO) {
        val id = activeDisplayId ?: return@withContext DeviceOpResult.Err("虚拟副屏未启动")
        val cmd = if (doubleClick) "input -d $id tap $x $y && input -d $id tap $x $y" else "input -d $id tap $x $y"
        val (exit, out) = runRootCmd(cmd, 8_000L)
        if (exit == 0) DeviceOpResult.Ok("已在虚拟副屏 #$id 点击 ($x, $y)")
        else DeviceOpResult.Err("副屏点击失败：${out.take(200)}")
    }

    suspend fun longPress(x: Int, y: Int, durationMs: Long): DeviceOpResult<String> = withContext(Dispatchers.IO) {
        val id = activeDisplayId ?: return@withContext DeviceOpResult.Err("虚拟副屏未启动")
        val (exit, out) = runRootCmd("input -d $id swipe $x $y ${x + 1} $y $durationMs", 10_000L)
        if (exit == 0) DeviceOpResult.Ok("已在虚拟副屏 #$id 长按 ($x, $y) ${durationMs}ms")
        else DeviceOpResult.Err("副屏长按失败：${out.take(200)}")
    }

    suspend fun swipe(direction: String, distance: Float): DeviceOpResult<String> = withContext(Dispatchers.IO) {
        val active = _state.value as? VirtualDisplayState.Active
            ?: return@withContext DeviceOpResult.Err("虚拟副屏未启动")
        val ratio = distance.coerceIn(0.1f, 0.9f)
        val cx = active.width / 2
        val cy = active.height / 2
        val dx = (active.width * ratio / 2f).toInt()
        val dy = (active.height * ratio / 2f).toInt()
        val (x1, y1, x2, y2) = when (direction.lowercase()) {
            "up" -> listOf(cx, (cy + dy).coerceAtMost(active.height - 1), cx, (cy - dy).coerceAtLeast(1))
            "down" -> listOf(cx, (cy - dy).coerceAtLeast(1), cx, (cy + dy).coerceAtMost(active.height - 1))
            "left" -> listOf((cx + dx).coerceAtMost(active.width - 1), cy, (cx - dx).coerceAtLeast(1), cy)
            "right" -> listOf((cx - dx).coerceAtLeast(1), cy, (cx + dx).coerceAtMost(active.width - 1), cy)
            else -> return@withContext DeviceOpResult.Err("方向不合法：$direction")
        }
        val (exit, out) = runRootCmd("input -d ${active.displayId} swipe $x1 $y1 $x2 $y2 280", 8_000L)
        if (exit == 0) DeviceOpResult.Ok("已在虚拟副屏 #${active.displayId} 向 $direction 滑动")
        else DeviceOpResult.Err("副屏滑动失败：${out.take(200)}")
    }

    suspend fun systemAction(action: String): DeviceOpResult<String> = withContext(Dispatchers.IO) {
        val id = activeDisplayId ?: return@withContext DeviceOpResult.Err("虚拟副屏未启动")
        val key = when (action) {
            "back" -> 4
            "home" -> 3
            "recents" -> 187
            else -> return@withContext DeviceOpResult.Err("虚拟副屏不支持系统动作：$action")
        }
        val (exit, out) = runRootCmd("input -d $id keyevent $key", 8_000L)
        if (exit == 0) DeviceOpResult.Ok("已在虚拟副屏 #$id 执行 $action")
        else DeviceOpResult.Err("副屏按键失败：${out.take(200)}")
    }

    suspend fun moveToMainDisplay(packageName: String = ""): Result<Unit> = mutex.withLock {
        withContext(Dispatchers.IO) {
            sendCommandLocked(JSONObject().put("cmd", "move_to_main").put("package", packageName))
                .mapCatching { resp ->
                    if (!resp.optBoolean("ok", false)) error(resp.optString("error", "move_to_main failed"))
                }
        }
    }

    suspend fun release() = mutex.withLock {
        withContext(Dispatchers.IO) { teardownLocked() }
    }

    private fun readReadyDisplayId(reader: BufferedReader, p: Process): Int {
        val logs = StringBuilder()
        return withProcessTimeout(
            timeoutMs = START_TIMEOUT_MS,
            onTimeout = {
                runCatching { p.destroyForcibly() }
                runCatching { reader.close() }
            },
            timeoutMessage = { "等待虚拟副屏就绪超时（${START_TIMEOUT_MS}ms）：${logs.toString().take(400)}" },
        ) {
            while (true) {
                val line = reader.readLine() ?: break
                val trimmed = line.trim()
                if (trimmed.startsWith(VirtualDisplayBridgeMain.READY_PREFIX)) {
                    val id = trimmed.removePrefix(VirtualDisplayBridgeMain.READY_PREFIX).toIntOrNull()
                    if (id != null && VirtualDisplayPolicy.isValidVirtualDisplayId(id)) return@withProcessTimeout id
                }
                if (trimmed.startsWith(VirtualDisplayBridgeMain.RES_PREFIX)) {
                    val err = runCatching {
                        JSONObject(trimmed.removePrefix(VirtualDisplayBridgeMain.RES_PREFIX)).optString("error")
                    }.getOrDefault(trimmed)
                    error("虚拟副屏初始化失败：$err")
                }
                if (logs.length < 1000) logs.appendLine(trimmed)
            }
            val exitCode = if (p.isAlive) -1 else p.exitValue()
            error("等待虚拟副屏就绪失败（exit=$exitCode）：${logs.toString().take(400)}")
        }
    }

    private fun sendCommandLocked(cmd: JSONObject): Result<JSONObject> = runCatching {
        val p = proc ?: error("虚拟副屏进程未启动")
        val w = stdin ?: error("虚拟副屏通道未连接")
        val r = stdout ?: error("虚拟副屏输出通道未连接")
        if (!p.isAlive) error("虚拟副屏进程已退出")
        withProcessTimeout(
            timeoutMs = CMD_TIMEOUT_MS,
            onTimeout = {
                runCatching { p.destroyForcibly() }
                runCatching { r.close() }
            },
            timeoutMessage = { "虚拟副屏指令执行超时（${CMD_TIMEOUT_MS}ms）" },
        ) {
            w.write(cmd.toString())
            w.newLine()
            w.flush()
            while (true) {
                val line = r.readLine() ?: error("虚拟副屏进程提前关闭")
                val trimmed = line.trim()
                if (trimmed.startsWith(VirtualDisplayBridgeMain.RES_PREFIX)) {
                    return@withProcessTimeout JSONObject(trimmed.removePrefix(VirtualDisplayBridgeMain.RES_PREFIX))
                }
            }
            @Suppress("UNREACHABLE_CODE")
            error("unreachable")
        }
    }.onFailure {
        if (proc?.isAlive != true) {
            teardownLocked()
        }
    }

    private fun teardownLocked() {
        runCatching {
            stdin?.apply {
                write("""{"cmd":"release"}""")
                newLine()
                flush()
                close()
            }
        }
        runCatching { stdout?.close() }
        runCatching {
            proc?.let { p ->
                if (!p.waitFor(1200, TimeUnit.MILLISECONDS)) p.destroyForcibly()
            }
        }
        stdin = null
        stdout = null
        proc = null
        _state.value = VirtualDisplayState.Inactive
    }

    private fun runRootCmd(command: String, timeoutMs: Long): Pair<Int, String> = runCatching {
        val pb = ProcessBuilder("su", "-c", command).redirectErrorStream(true)
        val p = pb.start()
        var out = ""
        val reader = kotlin.concurrent.thread(name = "vd-root-cmd") {
            out = runCatching { MobileShellService.readBoundedAndDrain(p.inputStream) }.getOrDefault("")
        }
        val ok = p.waitFor(timeoutMs.coerceAtLeast(500L), TimeUnit.MILLISECONDS)
        if (!ok) {
            p.destroyForcibly()
            runCatching { reader.join(1_500L) }
            return@runCatching -1 to "[timeout]"
        }
        runCatching { reader.join(1_500L) }
        p.exitValue() to out
    }.getOrElse { -1 to (it.message ?: it.javaClass.simpleName) }

    private fun shellQuote(s: String): String = "'" + s.replace("'", "'\\''") + "'"

    internal companion object {
        private const val TAG = "VirtualDisplayCtrl"
        private const val START_TIMEOUT_MS = 8_000L
        private const val CMD_TIMEOUT_MS = 12_000L
        private val watchdogExecutor = Executors.newSingleThreadScheduledExecutor { r ->
            Thread(r, "mio-vd-watchdog").apply { isDaemon = true }
        }

        internal fun <T> withProcessTimeout(
            timeoutMs: Long,
            onTimeout: () -> Unit,
            timeoutMessage: () -> String,
            block: () -> T,
        ): T {
            val timedOut = AtomicBoolean(false)
            val task = watchdogExecutor.schedule(
                {
                    timedOut.set(true)
                    runCatching { onTimeout() }
                },
                timeoutMs.coerceAtLeast(50L),
                TimeUnit.MILLISECONDS,
            )
            return try {
                val result = block()
                if (timedOut.get()) throw IllegalStateException(timeoutMessage())
                result
            } catch (e: Throwable) {
                if (timedOut.get()) throw IllegalStateException(timeoutMessage(), e)
                throw e
            } finally {
                task.cancel(false)
            }
        }
    }
}
