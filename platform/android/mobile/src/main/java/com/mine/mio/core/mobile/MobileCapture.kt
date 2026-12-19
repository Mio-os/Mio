package com.mine.mio.core.mobile

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.Image
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.os.Build
import android.util.DisplayMetrics
import android.view.Display
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

// 视觉通道（M2 T2.1）：MediaProjection 截图单例——MobileCaptureService 持有前台服务生命周期，
// attach 建投影 + 虚拟屏镜像；mobile_screenshot 经 capture() 取最新帧。
// ★ 旋转修复（2026-11-11 真机实测：横屏游戏被截成竖屏——采集面尺寸冻结在授权时刻所致）：
// 每次取帧前经 DisplayManager 现查屏幕真实尺寸（display 级查询，不吃调用方 App 锁屏方向影响），
// 尺寸变化 = 屏幕旋转了 ⇒ 保留投影、重建虚拟屏与采集画布，再取帧。
// ready 状态口经 MobileStatusRepository.captureReady 暴露给设置页；授权启动 = MobileCaptureController.start（app 壳调）。
class MobileCapture {

    @Volatile
    private var projection: MediaProjection? = null

    @Volatile
    private var context: Context? = null

    @Volatile
    private var display: VirtualDisplay? = null

    private var reader: ImageReader? = null
    private var cached: Bitmap? = null
    private var screenWidth = 0
    private var screenHeight = 0

    private val _ready = MutableStateFlow(false)
    val ready: StateFlow<Boolean> = _ready.asStateFlow()

    // 屏幕当前真实尺寸（截图坐标换算基准；capture 后读 = 已按当前旋转刷新）
    fun screen(): Pair<Int, Int>? = if (screenWidth > 0) screenWidth to screenHeight else null

    // 服务 onStartCommand 调（API 34+ 须在 startForeground 之后）：建投影回调 + 初始采集面
    @Synchronized
    fun attach(context: Context, projection: MediaProjection) {
        release()
        this.context = context
        this.projection = projection
        projection.registerCallback(
            object : MediaProjection.Callback() {
                override fun onStop() = release()
            },
            null,
        )
        val (w, h, dpi) = displayInfo(context)
        rebuildSurface(projection, w, h, dpi)
        _ready.value = true
    }

    // 取最新帧：先复核屏幕方向（旋转即重建采集面）；静止画面无新帧回缓存帧，首帧未到等一小会
    @Synchronized
    fun capture(): Bitmap? {
        val projection = this.projection ?: return null
        val context = this.context ?: return null
        val (w, h, dpi) = displayInfo(context)
        if (w != screenWidth || h != screenHeight) {
            rebuildSurface(projection, w, h, dpi)
        }
        val deadline = System.currentTimeMillis() + FIRST_FRAME_TIMEOUT_MS
        while (true) {
            val image = reader?.acquireLatestImage()
            if (image != null) {
                val bmp = image.toBitmap()
                image.close()
                if (bmp != null) {
                    cached = bmp
                    return bmp
                }
            }
            cached?.let { return it }
            if (System.currentTimeMillis() >= deadline) return null
            Thread.sleep(PROBE_INTERVAL_MS)
        }
    }

    // 重建虚拟屏 + 采集画布（保留投影；Android 14+ 禁止对同一 MediaProjection 重复 createVirtualDisplay，
    // 旋转时直接原地 resize + 切换新 surface 再关闭旧 ImageReader）
    private fun rebuildSurface(projection: MediaProjection, w: Int, h: Int, dpi: Int) {
        val oldReader = reader
        val existingDisplay = display
        cached = null
        screenWidth = w
        screenHeight = h
        val newReader = ImageReader.newInstance(w, h, PixelFormat.RGBA_8888, READER_BUFFER)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE && existingDisplay != null) {
            existingDisplay.resize(w, h, dpi)
            existingDisplay.surface = newReader.surface
            reader = newReader
            runCatching { oldReader?.close() }
        } else {
            runCatching { existingDisplay?.release() }
            runCatching { oldReader?.close() }
            display = projection.createVirtualDisplay(
                "mobile-capture", w, h, dpi,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                newReader.surface, null, null,
            )
            reader = newReader
        }
    }

    @Synchronized
    fun release() {
        _ready.value = false
        runCatching { display?.release() }
        runCatching { reader?.close() }
        runCatching { projection?.stop() }
        display = null
        reader = null
        projection = null
        context = null
        cached = null
        screenWidth = 0
        screenHeight = 0
    }

    // ImageReader RGBA 帧 → Bitmap（行跨度含 padding 时先按跨度假宽拷贝再裁回真宽，并回收临时 Bitmap）
    private fun Image.toBitmap(): Bitmap? = runCatching {
        val plane = planes[0]
        val rowStride = plane.rowStride
        val pixelStride = plane.pixelStride
        val paddedW = rowStride / pixelStride
        val raw = Bitmap.createBitmap(paddedW, height, Bitmap.Config.ARGB_8888)
        var returnedRaw = false
        try {
            raw.copyPixelsFromBuffer(plane.buffer)
            if (paddedW == width) {
                returnedRaw = true
                raw
            } else {
                Bitmap.createBitmap(raw, 0, 0, width, height)
            }
        } finally {
            if (!returnedRaw) raw.recycle()
        }
    }.getOrNull()

    // display 级真实尺寸（当前旋转；与前台 App 同视图，不受调用方锁屏方向影响）
    private fun displayInfo(context: Context): Triple<Int, Int, Int> {
        val display = context.getSystemService(DisplayManager::class.java)
            .getDisplay(Display.DEFAULT_DISPLAY)
        val dm = DisplayMetrics()
        @Suppress("DEPRECATION")
        display.getRealMetrics(dm)
        return Triple(dm.widthPixels, dm.heightPixels, dm.densityDpi)
    }

    companion object {
        private const val READER_BUFFER = 2
        private const val FIRST_FRAME_TIMEOUT_MS = 1_500L
        private const val PROBE_INTERVAL_MS = 50L
    }
}

// 授权启动口（宿主调）：用户在系统确认框授权后，携 resultCode/data 拉起前台截图服务。
object MobileCaptureController {
    fun start(context: Context, resultCode: Int, data: Intent) {
        val intent = Intent(context, MobileCaptureService::class.java)
            .putExtra(MobileCaptureService.EXTRA_RESULT_CODE, resultCode)
            .putExtra(MobileCaptureService.EXTRA_DATA, data)
        context.startForegroundService(intent)
    }
}
