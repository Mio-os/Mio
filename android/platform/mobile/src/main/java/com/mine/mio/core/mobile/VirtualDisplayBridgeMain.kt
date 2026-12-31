package com.mine.mio.core.mobile

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.Image
import android.media.ImageReader
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.Looper
import android.os.Process
import android.system.Os
import android.util.Base64
import android.view.Display
import java.io.BufferedReader
import java.io.ByteArrayOutputStream
import java.io.InputStreamReader
import kotlin.system.exitProcess
import org.json.JSONObject

/**
 * Android Root 特权后台虚拟副屏桥接进程入口（由 `su -c "CLASSPATH=<apk> app_process /system/bin ..."` 启动）：
 * - 全版本兼容 API 29（Android 10）至 API 36（Android 16），按 SDK 分级下发 Display flags 与 IME 隐藏策略；
 * - 自持 `ImageReader(RGBA_8888)` 与静态强引用防 ART GC 回收，收到 stdin JSON 指令即时抓取虚拟屏帧并以 Base64 JPEG
 *   直出 stdout，彻底绕开跨 UID 文件权限与 SELinux 拦截；
 * - stdin 断开或收到 `{"cmd":"release"}` 即自动销毁 VirtualDisplay 并干净退出（零僵尸副屏）。
 */
object VirtualDisplayBridgeMain {
    const val READY_PREFIX = "MIO_VD_READY:"
    const val RES_PREFIX = "MIO_VD_RES:"

    @Volatile
    private var retainedDisplay: VirtualDisplay? = null

    @Volatile
    private var retainedReader: ImageReader? = null

    @Volatile
    private var readerThread: HandlerThread? = null

    private val frameLock = Any()
    private var latestFrame: Bitmap? = null

    @JvmStatic
    fun main(args: Array<String>) {
        try {
            val uid = Process.myUid()
            if (uid != 0 && uid != Process.SYSTEM_UID) {
                emitRes(JSONObject().put("ok", false).put("error", "ROOT_OR_SYSTEM_UID_REQUIRED"))
                exitProcess(1)
            }
            if (Looper.getMainLooper() == null) {
                @Suppress("DEPRECATION")
                Looper.prepareMainLooper()
            }
            val reader = BufferedReader(InputStreamReader(System.`in`, Charsets.UTF_8))
            val firstLine = reader.readLine()?.trim().orEmpty()
            val req = if (firstLine.isNotEmpty()) JSONObject(firstLine) else JSONObject()
            val width = req.optInt("width", VirtualDisplayPolicy.DEFAULT_WIDTH).coerceIn(320, 2160)
            val height = req.optInt("height", VirtualDisplayPolicy.DEFAULT_HEIGHT).coerceIn(480, 4096)
            val dpi = req.optInt("dpi", VirtualDisplayPolicy.DEFAULT_DPI).coerceIn(120, 640)

            runCatching {
                if (Process.myUid() == 0) {
                    Os.setuid(Process.SYSTEM_UID)
                }
            }

            val bgThread = HandlerThread("mio-vd-image-reader").apply { start() }
            readerThread = bgThread
            val bgHandler = Handler(bgThread.looper)

            val imageReader = ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 2)
            imageReader.setOnImageAvailableListener({ ir ->
                var img: Image? = null
                try {
                    img = ir.acquireLatestImage()
                    if (img != null) {
                        val bmp = imageToBitmap(img, width, height)
                        synchronized(frameLock) {
                            val old = latestFrame
                            latestFrame = bmp
                            if (old != null && old !== bmp && !old.isRecycled) {
                                old.recycle()
                            }
                        }
                    }
                } catch (err: Throwable) {
                    System.err.println("[mio-vd] acquireLatestImage failed: ${err.message}")
                } finally {
                    runCatching { img?.close() }
                }
            }, bgHandler)
            retainedReader = imageReader

            val vd = createVirtualDisplay(imageReader, width, height, dpi)
            if (vd == null) {
                cleanup()
                emitRes(JSONObject().put("ok", false).put("error", "CREATE_VIRTUAL_DISPLAY_FAILED"))
                exitProcess(1)
            }
            retainedDisplay = vd
            val displayId = vd.display?.displayId ?: Display.INVALID_DISPLAY
            if (!VirtualDisplayPolicy.isValidVirtualDisplayId(displayId)) {
                cleanup()
                emitRes(JSONObject().put("ok", false).put("error", "INVALID_DISPLAY_ID:$displayId"))
                exitProcess(1)
            }

            if (VirtualDisplayPolicy.supportsDisplayImeHide(Build.VERSION.SDK_INT)) {
                applyImePolicyHide(displayId)
            }

            println("$READY_PREFIX$displayId")
            System.out.flush()

            val mainHandler = Handler(Looper.getMainLooper())
            Thread({
                try {
                    while (true) {
                        val line = reader.readLine() ?: break
                        val trimmed = line.trim()
                        if (trimmed.isEmpty()) continue
                        val cmdObj = runCatching { JSONObject(trimmed) }.getOrNull() ?: continue
                        when (cmdObj.optString("cmd")) {
                            "capture" -> handleCapture(cmdObj, width, height)
                            "move_to_main" -> handleMoveToMain(cmdObj, displayId)
                            "ping" -> emitRes(JSONObject().put("ok", true).put("displayId", displayId))
                            "release" -> break
                            else -> emitRes(JSONObject().put("ok", false).put("error", "UNKNOWN_CMD"))
                        }
                    }
                } catch (err: Throwable) {
                    System.err.println("[mio-vd] command loop terminated: ${err.message}")
                } finally {
                    mainHandler.post {
                        cleanup()
                        exitProcess(0)
                    }
                }
            }, "mio-vd-cmd-loop").apply {
                isDaemon = true
                start()
            }

            try {
                Looper.loop()
            } finally {
                cleanup()
            }
            exitProcess(0)
        } catch (t: Throwable) {
            emitRes(
                JSONObject()
                    .put("ok", false)
                    .put("error", "${t.javaClass.simpleName}: ${t.message}"),
            )
            cleanup()
            exitProcess(1)
        }
    }

    @SuppressLint("WrongConstant")
    private fun createVirtualDisplay(
        imageReader: ImageReader,
        width: Int,
        height: Int,
        dpi: Int,
    ): VirtualDisplay? {
        val atClass = Class.forName("android.app.ActivityThread")
        val thread = atClass.getMethod("systemMain").invoke(null)
        val systemCtx = atClass.getMethod("getSystemContext").invoke(thread) as Context
        val dm = systemCtx.getSystemService(DisplayManager::class.java) ?: return null

        val primaryFlags = VirtualDisplayPolicy.flagsForSdk(Build.VERSION.SDK_INT)
        val fallbackFlags = VirtualDisplayPolicy.fallbackFlags()

        for (flags in listOf(primaryFlags, fallbackFlags).distinct()) {
            val created = runCatching {
                if (VirtualDisplayPolicy.supportsVirtualDisplayConfig(Build.VERSION.SDK_INT)) {
                    createWithConfig(systemCtx, dm, imageReader, width, height, dpi, flags)
                } else {
                    dm.createVirtualDisplay(
                        VirtualDisplayPolicy.VIRTUAL_DISPLAY_NAME,
                        width,
                        height,
                        dpi,
                        imageReader.surface,
                        flags,
                    )
                }
            }.getOrNull()
            if (created != null && VirtualDisplayPolicy.isValidVirtualDisplayId(created.display?.displayId ?: -1)) {
                return created
            }
            runCatching { created?.release() }
        }
        return null
    }

    @SuppressLint("WrongConstant")
    private fun createWithConfig(
        systemCtx: Context,
        dm: DisplayManager,
        imageReader: ImageReader,
        width: Int,
        height: Int,
        dpi: Int,
        flags: Int,
    ): VirtualDisplay? {
        if (Build.VERSION.SDK_INT < 33) return null
        val config = android.hardware.display.VirtualDisplayConfig.Builder(
            VirtualDisplayPolicy.VIRTUAL_DISPLAY_NAME,
            width,
            height,
            dpi,
        )
            .setSurface(imageReader.surface)
            .setFlags(flags)
            .build()
        val dmgClass = runCatching { Class.forName("android.hardware.display.DisplayManagerGlobal") }.getOrNull()
        if (dmgClass != null) {
            val dmg = runCatching { dmgClass.getMethod("getInstance").invoke(null) }.getOrNull()
            val method = dmgClass.methods.firstOrNull {
                it.name == "createVirtualDisplay" &&
                    it.parameterCount >= 3 &&
                    it.parameterTypes[0] == Context::class.java &&
                    it.parameterTypes[2] == android.hardware.display.VirtualDisplayConfig::class.java
            }
            if (dmg != null && method != null) {
                val callArgs = arrayOfNulls<Any?>(method.parameterCount)
                callArgs[0] = systemCtx
                callArgs[1] = null
                callArgs[2] = config
                val vd = runCatching { method.invoke(dmg, *callArgs) as? VirtualDisplay }.getOrNull()
                if (vd != null) return vd
            }
        }
        return dm.createVirtualDisplay(config)
    }

    private fun applyImePolicyHide(displayId: Int) {
        runCatching {
            val sm = Class.forName("android.os.ServiceManager")
            val binder = sm.getMethod("getService", String::class.java)
                .invoke(null, Context.WINDOW_SERVICE) as? IBinder ?: return
            val wms = Class.forName("android.view.IWindowManager\$Stub")
                .getMethod("asInterface", IBinder::class.java)
                .invoke(null, binder) ?: return
            val setIme = wms.javaClass.methods.firstOrNull {
                it.name == "setDisplayImePolicy" && it.parameterCount == 2
            } ?: return
            setIme.invoke(wms, displayId, VirtualDisplayPolicy.DISPLAY_IME_POLICY_HIDE)
        }
    }

    private fun handleCapture(cmd: JSONObject, screenW: Int, screenH: Int) {
        val quality = cmd.optInt("quality", 82).coerceIn(30, 95)
        val maxEdge = cmd.optInt("maxEdge", 1280).coerceIn(320, 2160)
        // 若刚启动应用尚未刷帧，短等最多 800ms 等待首帧到达；在 frameLock 内拷贝防止后台刷新线程并发 recycle 触发崩溃
        var copy: Bitmap? = null
        var waitMs = 0
        while (copy == null && waitMs <= 800) {
            copy = synchronized(frameLock) {
                val bmp = latestFrame
                if (bmp == null || bmp.isRecycled) null else bmp.copy(Bitmap.Config.ARGB_8888, false)
            }
            if (copy != null || waitMs >= 800) break
            Thread.sleep(50)
            waitMs += 50
        }
        if (copy == null) {
            emitRes(JSONObject().put("ok", false).put("error", "NO_FRAME_AVAILABLE"))
            return
        }
        val nonBlank = hasNonBlankPixels(copy)
        val scaled = scaleDown(copy, maxEdge)
        val baos = ByteArrayOutputStream()
        scaled.compress(Bitmap.CompressFormat.JPEG, quality, baos)
        val bytes = baos.toByteArray()
        val outW = scaled.width
        val outH = scaled.height
        if (scaled !== copy) scaled.recycle()
        copy.recycle()
        emitRes(
            JSONObject()
                .put("ok", true)
                .put("screenWidth", screenW)
                .put("screenHeight", screenH)
                .put("imageWidth", outW)
                .put("imageHeight", outH)
                .put("nonBlank", nonBlank)
                .put("byteLength", bytes.size)
                .put("jpegBase64", Base64.encodeToString(bytes, Base64.NO_WRAP)),
        )
    }

    private fun handleMoveToMain(cmd: JSONObject, displayId: Int) {
        val targetPkg = cmd.optString("package").trim()
        val res = runCatching {
            val atmClass = Class.forName("android.app.ActivityTaskManager")
            val svc = atmClass.getMethod("getService").invoke(null) ?: error("ATM_NULL")
            val getTasks = svc.javaClass.methods.firstOrNull { it.name == "getTasks" && it.parameterCount >= 1 }
            val rawTasks = when (getTasks?.parameterCount) {
                1 -> getTasks.invoke(svc, 50)
                3 -> getTasks.invoke(svc, 50, false, false)
                4 -> getTasks.invoke(svc, 50, false, false, Display.INVALID_DISPLAY)
                else -> null
            } as? List<*> ?: emptyList<Any>()

            var taskId = -1
            for (item in rawTasks) {
                val ti = item as? android.app.TaskInfo ?: continue
                val dId = runCatching { android.app.TaskInfo::class.java.getField("displayId").getInt(ti) }
                    .getOrDefault(Display.INVALID_DISPLAY)
                val pkg = ti.topActivity?.packageName ?: ti.baseActivity?.packageName ?: ""
                if (dId == displayId && (targetPkg.isEmpty() || pkg == targetPkg)) {
                    taskId = ti.taskId
                    break
                }
            }
            if (taskId <= 0) error("TASK_NOT_FOUND")
            val moveMethod = svc.javaClass.methods.firstOrNull {
                (it.name == "moveRootTaskToDisplay" || it.name == "moveStackToDisplay") && it.parameterCount == 2
            } ?: error("MOVE_METHOD_NOT_FOUND")
            moveMethod.invoke(svc, taskId, Display.DEFAULT_DISPLAY)
            JSONObject().put("ok", true).put("taskId", taskId)
        }.getOrElse {
            JSONObject().put("ok", false).put("error", it.message ?: it.javaClass.simpleName)
        }
        emitRes(res)
    }

    private fun imageToBitmap(image: Image, width: Int, height: Int): Bitmap {
        val plane = image.planes[0]
        val buffer = plane.buffer
        val pixelStride = plane.pixelStride
        val rowStride = plane.rowStride
        val rowPadding = rowStride - pixelStride * width
        val paddedW = width + rowPadding / pixelStride
        val raw = Bitmap.createBitmap(paddedW, height, Bitmap.Config.ARGB_8888)
        raw.copyPixelsFromBuffer(buffer)
        return if (paddedW == width) {
            raw
        } else {
            val cropped = Bitmap.createBitmap(raw, 0, 0, width, height)
            raw.recycle()
            cropped
        }
    }

    private fun hasNonBlankPixels(bmp: Bitmap): Boolean {
        val stepX = (bmp.width / 16).coerceAtLeast(1)
        val stepY = (bmp.height / 16).coerceAtLeast(1)
        var nonBlack = 0
        var y = 0
        while (y < bmp.height) {
            var x = 0
            while (x < bmp.width) {
                val rgb = bmp.getPixel(x, y) and 0x00FFFFFF
                if (rgb != 0) nonBlack++
                if (nonBlack >= 12) return true
                x += stepX
            }
            y += stepY
        }
        return false
    }

    private fun scaleDown(bmp: Bitmap, maxEdge: Int): Bitmap {
        val longest = maxOf(bmp.width, bmp.height)
        if (longest <= maxEdge) return bmp
        val scale = maxEdge.toFloat() / longest
        return Bitmap.createScaledBitmap(
            bmp,
            (bmp.width * scale).toInt().coerceAtLeast(1),
            (bmp.height * scale).toInt().coerceAtLeast(1),
            true,
        )
    }

    private fun emitRes(obj: JSONObject) {
        println("$RES_PREFIX$obj")
        System.out.flush()
    }

    private fun cleanup() {
        val vd = retainedDisplay
        val ir = retainedReader
        val th = readerThread
        retainedDisplay = null
        retainedReader = null
        readerThread = null
        synchronized(frameLock) {
            latestFrame?.let { if (!it.isRecycled) it.recycle() }
            latestFrame = null
        }
        runCatching { vd?.release() }
        runCatching { ir?.close() }
        runCatching { th?.quitSafely() }
    }
}
