package com.mine.mio.feature.pets.runtime

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Point
import android.hardware.display.DisplayManager
import android.os.Build
import android.view.Display
import android.view.WindowInsets
import android.view.WindowManager
import androidx.compose.ui.unit.IntRect
import androidx.core.content.ContextCompat
import com.mine.mio.core.pets.engine.PetDisplayMetrics
import com.mine.mio.core.pets.pack.PetRect

internal fun PetRect.toIntRect(): IntRect = IntRect(left, top, right, bottom)

internal class PetPositionStore(context: Context) {
    private val appContext = context.applicationContext
    private val prefs = appContext.getSharedPreferences(PrefsName, Context.MODE_PRIVATE)

    fun load(): Pair<Int, Int>? {
        val x = prefs.getInt(KeyX, Int.MIN_VALUE)
        val y = prefs.getInt(KeyY, Int.MIN_VALUE)
        return if (x == Int.MIN_VALUE || y == Int.MIN_VALUE) null else x to y
    }

    fun save(x: Int, y: Int) {
        prefs.edit().putInt(KeyX, x).putInt(KeyY, y).apply()
    }

    @Suppress("DEPRECATION")
    fun displayMetrics(): PetDisplayMetrics {
        val dm = appContext.getSystemService(DisplayManager::class.java)
        val display = dm?.getDisplay(Display.DEFAULT_DISPLAY)
        val wm = if (Build.VERSION.SDK_INT >= 30 && display != null) {
            appContext.createDisplayContext(display)
                .createWindowContext(WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, null)
                .getSystemService(WindowManager::class.java)
        } else {
            appContext.getSystemService(WindowManager::class.java)
        }
        if (Build.VERSION.SDK_INT >= 30 && wm != null) {
            val metrics = wm.currentWindowMetrics
            val bounds = metrics.bounds
            val bars = metrics.windowInsets.getInsetsIgnoringVisibility(
                WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout(),
            )
            val safe = PetRect(
                bounds.left + bars.left,
                bounds.top + bars.top,
                bounds.right - bars.right,
                bounds.bottom - bars.bottom,
            )
            return PetDisplayMetrics(bounds.width().coerceAtLeast(1), bounds.height().coerceAtLeast(1), safe)
        }
        val size = Point()
        if (display != null) display.getRealSize(size)
        else {
            val res = appContext.resources.displayMetrics
            size.set(res.widthPixels, res.heightPixels)
        }
        val w = size.x.coerceAtLeast(1)
        val h = size.y.coerceAtLeast(1)
        return PetDisplayMetrics(w, h, PetRect(0, 0, w, h))
    }

    private companion object {
        const val PrefsName = "pet_window_position"
        const val KeyX = "window_x"
        const val KeyY = "window_y"
    }
}

internal class PetScreenPowerObserver(
    private val context: Context,
    private val onScreenOffChanged: (Boolean) -> Unit,
) {
    private var registered = false
    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(ctx: Context?, intent: Intent?) {
            when (intent?.action) {
                Intent.ACTION_SCREEN_OFF -> onScreenOffChanged(true)
                Intent.ACTION_SCREEN_ON -> onScreenOffChanged(false)
            }
        }
    }

    fun start() {
        if (registered) return
        runCatching {
            ContextCompat.registerReceiver(
                context,
                receiver,
                IntentFilter().apply {
                    addAction(Intent.ACTION_SCREEN_OFF)
                    addAction(Intent.ACTION_SCREEN_ON)
                },
                ContextCompat.RECEIVER_NOT_EXPORTED,
            )
            registered = true
        }
    }

    fun stop() {
        if (!registered) return
        registered = false
        runCatching { context.unregisterReceiver(receiver) }
    }
}
