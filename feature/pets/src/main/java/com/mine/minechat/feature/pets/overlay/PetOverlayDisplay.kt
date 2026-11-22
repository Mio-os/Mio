package com.mine.minechat.feature.pets.overlay

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.PixelFormat
import android.graphics.Point
import android.hardware.display.DisplayManager
import android.os.Build
import android.view.Display
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.view.WindowManager
import androidx.compose.ui.unit.IntRect
import kotlin.math.roundToInt

internal class PetOverlayDisplay(service: Context) {
    private val display = requireNotNull(service.getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY))
    val context: Context = if (Build.VERSION.SDK_INT >= 30) {
        service.createDisplayContext(display).createWindowContext(WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, null)
    } else {
        service
    }
    val manager: WindowManager = requireNotNull(context.getSystemService(WindowManager::class.java))
    fun px(dp: Int): Int = (dp * context.resources.displayMetrics.density).roundToInt()

    @Suppress("DEPRECATION")
    fun area(root: View): Pair<IntRect, Int> {
        if (Build.VERSION.SDK_INT >= 30) {
            val metrics = manager.currentWindowMetrics
            val bars = metrics.windowInsets.getInsetsIgnoringVisibility(
                WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout(),
            )
            val screen = metrics.bounds
            return IntRect(screen.left + bars.left, screen.top + bars.top,
                screen.right - bars.right, screen.bottom - bars.bottom) to screen.bottom
        }
        val screen = Point().also(display::getRealSize)
        val bars = root.rootWindowInsets
        return IntRect(bars?.stableInsetLeft ?: 0, bars?.stableInsetTop ?: 0,
            screen.x - (bars?.stableInsetRight ?: 0), screen.y - (bars?.stableInsetBottom ?: 0)) to screen.y
    }
}

@SuppressLint("RtlHardcoded")
internal fun overlayLayout(width: Int, height: Int, extraFlags: Int) = WindowManager.LayoutParams(
    width, height, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED or
        WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or extraFlags,
    PixelFormat.TRANSLUCENT,
).apply {
    gravity = Gravity.TOP or Gravity.LEFT
    softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING
    if (Build.VERSION.SDK_INT >= 30) setFitInsetsTypes(0)
}
