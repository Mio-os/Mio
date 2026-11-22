package com.mine.minechat.feature.pets.overlay

import android.animation.ValueAnimator
import android.os.Build
import android.view.KeyEvent
import android.view.View
import android.view.ViewTreeObserver
import android.view.WindowManager
import android.view.inputmethod.InputMethodManager
import android.widget.FrameLayout
import android.window.OnBackInvokedCallback
import android.window.OnBackInvokedDispatcher
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.heightIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.doOnAttach
import com.mine.minechat.core.domain.repository.SettingsRepository
import com.mine.minechat.feature.pets.component.PetTheme

internal class PetOverlayCardWindow(
    private val display: PetOverlayDisplay,
    owners: PetOverlayOwners,
    settings: SettingsRepository,
    private val editable: Boolean,
    private val onBack: () -> Unit,
    content: @Composable (keyboardFallback: Boolean) -> Unit,
) {
    private var anchor: PetAnchor? = null
    private var heightLimit by mutableIntStateOf(1)
    private var imeBottom = 0
    private var keyboardReady = !editable
    private var keyboardFallback by mutableStateOf(false)
    private var attached = false
    private var shown = false
    private var requested: IntRect? = null
    private val inputPosition = if (editable) PetInputPlacement() else null
    private var revealListener: ViewTreeObserver.OnPreDrawListener? = null
    private val screenPosition = IntArray(2)
    private val frame = object : FrameLayout(display.context) {
        override fun dispatchKeyEvent(event: KeyEvent): Boolean {
            if (editable && event.keyCode == KeyEvent.KEYCODE_BACK) {
                if (event.action == KeyEvent.ACTION_UP && !event.isCanceled) handleBack()
                return true
            }
            return super.dispatchKeyEvent(event)
        }
    }
    private val params = overlayLayout(1, WindowManager.LayoutParams.WRAP_CONTENT,
        if (editable) 0 else WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE).apply {
        if (editable && Build.VERSION.SDK_INT < 30) {
            softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
        }
        if (editable && Build.VERSION.SDK_INT >= 34) setCanPlayMoveAnimation(false)
    }
    private val ime = if (editable) {
        PetOverlayIme(frame, display, { anchor }, { shown }, ::applyKeyboardViewport)
    } else null
    private var unregisterBack: (() -> Unit)? = null

    init {
        owners.attach(frame)
        frame.alpha = 0f
        frame.addView(ComposeView(display.context).apply {
            id = View.generateViewId()
            setContent {
                PetTheme(settings) {
                    val limit = with(LocalDensity.current) { heightLimit.toDp() }
                    Box(Modifier.heightIn(max = limit)) { content(keyboardFallback) }
                }
            }
        }, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT))
        frame.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            position()
            revealWhenPlaced()
        }
    }

    fun show(at: PetAnchor) {
        anchor = at
        position()
        display.manager.addView(frame, params)
        attached = true
        ime?.start()
        if (editable && Build.VERSION.SDK_INT >= 33) {
            frame.doOnAttach {
                frame.findOnBackInvokedDispatcher()?.let { dispatcher ->
                    val callback = OnBackInvokedCallback(::handleBack)
                    dispatcher.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT, callback)
                    unregisterBack = { dispatcher.unregisterOnBackInvokedCallback(callback) }
                }
            }
        }
        ViewCompat.requestApplyInsets(frame)
    }

    fun reposition(at: PetAnchor) {
        anchor = at
        position()
        revealWhenPlaced()
    }

    private fun applyKeyboardViewport(bottom: Int, ready: Boolean, fallback: Boolean) {
        if (imeBottom == bottom && keyboardReady == ready && keyboardFallback == fallback) return
        imeBottom = bottom
        keyboardReady = ready
        keyboardFallback = fallback
        position()
        revealWhenPlaced()
    }

    private fun revealWhenPlaced() {
        if (!attached || shown || !keyboardReady || revealListener != null) return
        val listener = ViewTreeObserver.OnPreDrawListener {
            revealIfPlaced()
            true
        }
        revealListener = listener
        frame.viewTreeObserver.addOnPreDrawListener(listener)
        frame.postInvalidateOnAnimation()
    }

    private fun revealIfPlaced() {
        val target = requested ?: return
        if (frame.width != target.width || frame.height != target.height) return
        // A new layout parameter can reach WindowManager one traversal after measurement.
        frame.getLocationOnScreen(screenPosition)
        if (screenPosition[0] != target.left || screenPosition[1] != target.top) return
        forgetRevealListener()
        shown = true
        inputPosition?.retain(target)
        frame.fadePetWindowIn()
    }

    private fun forgetRevealListener() {
        revealListener?.let(frame.viewTreeObserver::removeOnPreDrawListener)
        revealListener = null
    }

    private fun position() {
        val current = anchor ?: return
        val inset = insetCardArea(current.available(imeBottom))
        heightLimit = inset.height
        val width = display.px(CardWidthDp).coerceAtMost(inset.width)
        val height = frame.height.takeIf { it > 0 } ?: display.px(if (editable) InputEstimateDp else CardEstimateDp)
        val size = IntSize(width, height)
        val gap = display.px(CardGapDp)
        val target = inputPosition?.locate(current.pet, inset, size, gap, insetCardArea(current.safe))
            ?: petPanelPosition(current.pet, inset, size, gap)
        requested = target
        if (shown) inputPosition?.retain(target)
        if (params.x == target.left && params.y == target.top && params.width == width) return
        params.x = target.left
        params.y = target.top
        params.width = width
        if (attached) display.manager.updateViewLayout(frame, params)
    }

    private fun insetCardArea(area: IntRect): IntRect {
        val margin = display.px(CardMarginDp).coerceAtMost((minOf(area.width, area.height) - 1).coerceAtLeast(0) / 2)
        return IntRect(area.left + margin, area.top + margin, area.right - margin, area.bottom - margin)
    }

    private fun handleBack() {
        if (ime?.visible == true) hideKeyboard() else onBack()
    }

    private fun hideKeyboard() {
        val controller = ViewCompat.getWindowInsetsController(frame)
        if (controller != null) controller.hide(WindowInsetsCompat.Type.ime())
        else frame.context.getSystemService(InputMethodManager::class.java)
            ?.hideSoftInputFromWindow(frame.windowToken, 0)
    }

    fun close(keepKeyboard: Boolean) {
        if (!attached) return
        ime?.close()
        unregisterBack?.invoke()
        if (editable && !keepKeyboard) hideKeyboard()
        forgetRevealListener()
        frame.animate().cancel()
        display.manager.removeViewImmediate(frame)
        attached = false
    }
}

internal fun View.fadePetWindowIn() {
    if (ValueAnimator.areAnimatorsEnabled()) animate().alpha(1f).setDuration(PetEntranceMillis).start()
    else alpha = 1f
}

internal const val CardWidthDp = 304
internal const val CardGapDp = 8
internal const val CardMarginDp = 8
private const val InputEstimateDp = 174
private const val CardEstimateDp = 132
private const val PetEntranceMillis = 145L
