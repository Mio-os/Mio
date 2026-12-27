package com.mine.mio.core.mobile

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Base64
import com.mine.mio.core.device.DeviceForegroundApp
import com.mine.mio.core.device.DeviceOpResult
import com.mine.mio.core.device.DeviceScreenshot
import com.mine.mio.core.domain.workenv.AdbShellExecutor
import com.mine.mio.core.domain.workenv.AdbShellOutcome
import com.mine.mio.core.domain.workenv.PrivilegedShellExecutor
import com.mine.mio.core.model.AndroidPrivilegeTier
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.File

// Android 设备操控特权择优助手：在 Root / Shizuku ADB 就绪时提供免弹窗 screencap -p 截屏、
// 无障碍掉线时的 input 手势/按键兜底、uiautomator dump 与前台窗口解析。
internal class AndroidDevicePrivilegeFallback(
    private val adb: AdbShellExecutor,
    private val privilegedShell: PrivilegedShellExecutor?,
) {

    fun hasPrivilegedShell(): Boolean = when (val shell = privilegedShell) {
        null -> adb.ready
        else -> shell.effectiveTier().atLeast(AndroidPrivilegeTier.ADB)
    }

    fun channelLabel(): String = when (privilegedShell?.effectiveTier()) {
        AndroidPrivilegeTier.ROOT -> "Root"
        AndroidPrivilegeTier.ADB -> "ADB"
        else -> if (privilegedShell == null && adb.ready) "ADB" else "标准"
    }

    suspend fun exec(command: String, timeoutMs: Long = DEFAULT_TIMEOUT_MS): AdbShellOutcome {
        val shell = privilegedShell
        if (shell != null) {
            if (!shell.effectiveTier().atLeast(AndroidPrivilegeTier.ADB)) {
                return AdbShellOutcome(-1, "ADB（Shizuku）或 Root 未就绪：请到「设置 → 权限」开启并授予对应权限")
            }
            return shell.exec(command, timeoutMs)
        }
        return adb.exec(command, cwd = null, timeoutMs = timeoutMs)
    }

    suspend fun captureScreenshot(
        downscale: (Bitmap) -> Bitmap,
        writeJpeg: (Bitmap) -> File,
    ): DeviceOpResult<DeviceScreenshot>? = withContext(Dispatchers.IO) {
        if (!hasPrivilegedShell()) return@withContext null
        val pngBytes = capturePngBytes() ?: return@withContext null
        val bitmap = BitmapFactory.decodeByteArray(pngBytes, 0, pngBytes.size)
            ?: return@withContext null
        var scaled: Bitmap? = null
        try {
            val screenW = bitmap.width
            val screenH = bitmap.height
            val target = downscale(bitmap)
            scaled = target
            val imageW = target.width
            val imageH = target.height
            val file = runCatching { writeJpeg(target) }
                .getOrElse { return@withContext DeviceOpResult.Err("截图落盘失败：${it.message}") }
            DeviceOpResult.Ok(
                DeviceScreenshot(
                    fileUri = "file://${file.absolutePath}",
                    screenWidth = screenW,
                    screenHeight = screenH,
                    imageWidth = imageW,
                    imageHeight = imageH,
                ),
            )
        } finally {
            if (scaled != null && scaled !== bitmap) scaled.recycle()
            bitmap.recycle()
        }
    }

    private suspend fun capturePngBytes(): ByteArray? {
        val shell = privilegedShell
        if (shell != null && shell.effectiveTier().atLeast(AndroidPrivilegeTier.ADB)) {
            val (exit, bytes) = shell.execRawBytes("screencap -p", SCREENCAP_TIMEOUT_MS)
            if (exit == 0 && bytes.size > 8) return bytes
        }
        if (privilegedShell == null && adb.ready) {
            val res = adb.exec("screencap -p | base64", cwd = null, timeoutMs = SCREENCAP_TIMEOUT_MS)
            if (res.exitCode == 0 && res.output.isNotBlank()) {
                val decoded = runCatching { Base64.decode(res.output.trim(), Base64.DEFAULT) }.getOrNull()
                if (decoded != null && decoded.size > 8) return decoded
            }
        }
        return null
    }

    suspend fun dumpUiXml(maxChars: Int): DeviceOpResult<String> {
        if (!hasPrivilegedShell()) {
            return DeviceOpResult.Err("ADB（Shizuku）或 Root 未就绪：请到「设置 → 权限」开启并授予对应权限")
        }
        val dumpPath = "/data/local/tmp/mio_window_dump.xml"
        val dump = exec("uiautomator dump $dumpPath", DUMP_TIMEOUT_MS)
        if (dump.exitCode != 0) {
            return DeviceOpResult.Err("uiautomator dump 失败（界面在播放动画或系统限制）：${dump.output.take(200)}")
        }
        val xml = exec("cat $dumpPath").output
        if (xml.isBlank()) return DeviceOpResult.Err("dump 文件为空")
        return DeviceOpResult.Ok(if (xml.length > maxChars) xml.take(maxChars) + "\n<!-- 超长已截断 -->" else xml)
    }

    suspend fun tap(x: Int, y: Int, doubleClick: Boolean): DeviceOpResult<String> {
        val res = exec("input tap $x $y")
        if (res.exitCode != 0) {
            return DeviceOpResult.Err("特权点击 ($x, $y) 失败：${res.output.take(200)}")
        }
        if (doubleClick) {
            delay(60L)
            exec("input tap $x $y")
        }
        return DeviceOpResult.Ok("已通过 ${channelLabel()} 点击 ($x, $y)")
    }

    suspend fun longPress(x: Int, y: Int, durationMs: Long): DeviceOpResult<String> {
        val res = exec("input swipe $x $y ${x + 1} $y $durationMs")
        return if (res.exitCode == 0) DeviceOpResult.Ok("已通过 ${channelLabel()} 长按 ($x, $y) ${durationMs}ms")
        else DeviceOpResult.Err("特权长按 ($x, $y) 失败：${res.output.take(200)}")
    }

    suspend fun swipe(direction: String, distance: Float, knownSize: Pair<Int, Int>?): DeviceOpResult<String> {
        val (w, h) = knownSize ?: queryScreenSize()
            ?: return DeviceOpResult.Err("滑动失败：无法获取屏幕分辨率")
        val ratio = distance.coerceIn(0.1f, 0.9f)
        val cx = w / 2
        val cy = h / 2
        val dx = (w * ratio / 2f).toInt()
        val dy = (h * ratio / 2f).toInt()
        val (x1, y1, x2, y2) = when (direction.lowercase()) {
            "up" -> Quad(cx, (cy + dy).coerceAtMost(h - 1), cx, (cy - dy).coerceAtLeast(1))
            "down" -> Quad(cx, (cy - dy).coerceAtLeast(1), cx, (cy + dy).coerceAtMost(h - 1))
            "left" -> Quad((cx + dx).coerceAtMost(w - 1), cy, (cx - dx).coerceAtLeast(1), cy)
            "right" -> Quad((cx - dx).coerceAtLeast(1), cy, (cx + dx).coerceAtMost(w - 1), cy)
            else -> return DeviceOpResult.Err("方向不合法：$direction（支持 up / down / left / right）")
        }
        val res = exec("input swipe $x1 $y1 $x2 $y2 300")
        return if (res.exitCode == 0) DeviceOpResult.Ok("已通过 ${channelLabel()} 向 $direction 滑动")
        else DeviceOpResult.Err("特权滑动失败：${res.output.take(200)}")
    }

    suspend fun systemAction(action: String): DeviceOpResult<String> {
        val cmd = when (action) {
            "back" -> "input keyevent 4"
            "home" -> "input keyevent 3"
            "recents" -> "input keyevent 187"
            "notifications" -> "cmd statusbar expand-notifications"
            else -> return DeviceOpResult.Err("action 只支持 back / home / recents / notifications")
        }
        val res = exec(cmd)
        return if (res.exitCode == 0) DeviceOpResult.Ok("已通过 ${channelLabel()} 执行系统导航：$action")
        else DeviceOpResult.Err("特权系统导航失败：${res.output.take(200)}")
    }

    suspend fun getCurrentForegroundApp(): DeviceOpResult<DeviceForegroundApp> {
        val winOut = exec("dumpsys window displays | grep -E 'mCurrentFocus|mFocusedApp'").output
        parseForegroundComponent(winOut)?.let { (pkg, act) ->
            return DeviceOpResult.Ok(DeviceForegroundApp(appId = pkg, activityOrProcess = act, windowTitle = ""))
        }
        val actOut = exec("dumpsys activity activities | grep -E 'mResumedActivity|topResumedActivity'").output
        parseForegroundComponent(actOut)?.let { (pkg, act) ->
            return DeviceOpResult.Ok(DeviceForegroundApp(appId = pkg, activityOrProcess = act, windowTitle = ""))
        }
        return DeviceOpResult.Err("无法从系统窗口信息解析前台应用")
    }

    suspend fun queryScreenSize(): Pair<Int, Int>? {
        val out = exec("wm size").output
        return parseWmSize(out)
    }

    private data class Quad(val x1: Int, val y1: Int, val x2: Int, val y2: Int)

    companion object {
        private const val DEFAULT_TIMEOUT_MS = 15_000L
        private const val SCREENCAP_TIMEOUT_MS = 10_000L
        private const val DUMP_TIMEOUT_MS = 20_000L
        private val COMPONENT_REGEX = Regex("([a-zA-Z0-9_]+(?:\\.[a-zA-Z0-9_]+)+)/([a-zA-Z0-9_.$]+)")
        private val WM_SIZE_REGEX = Regex("(\\d+)x(\\d+)")

        internal fun parseForegroundComponent(output: String): Pair<String, String>? {
            for (line in output.lineSequence()) {
                val m = COMPONENT_REGEX.find(line) ?: continue
                val pkg = m.groupValues[1]
                val rawAct = m.groupValues[2]
                val act = if (rawAct.startsWith(".")) "$pkg$rawAct" else rawAct
                return pkg to act
            }
            return null
        }

        internal fun parseWmSize(output: String): Pair<Int, Int>? {
            // 优先取 Override size，否则 Physical size（最后一条匹配即生效尺寸）
            val match = WM_SIZE_REGEX.findAll(output).lastOrNull() ?: return null
            val w = match.groupValues[1].toIntOrNull() ?: return null
            val h = match.groupValues[2].toIntOrNull() ?: return null
            return if (w > 0 && h > 0) w to h else null
        }
    }
}
