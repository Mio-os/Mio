package com.mine.minechat.feature.pets.overlay

import android.animation.ValueAnimator
import android.graphics.Rect
import android.os.Build
import android.view.KeyEvent
import android.view.View
import android.view.WindowInsets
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
import androidx.core.view.WindowInsetsAnimationCompat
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
    content: @Composable (imeVisible: Boolean) -> Unit,
) {
    private var anchor: PetAnchor? = null
    private var heightLimit by mutableIntStateOf(1)
    private var imeBottom = 0
    private var imeVisible by mutableStateOf(false)
    private var attached = false
    private var shown = false
    private var measured = false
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
        if (editable) 0 else WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE)
    private var unregisterBack: (() -> Unit)? = null

    init {
        owners.attach(frame)
        frame.alpha = 0f
        frame.addView(ComposeView(display.context).apply {
            id = View.generateViewId()
            setContent {
                PetTheme(settings) {
                    val limit = with(LocalDensity.current) { heightLimit.toDp() }
                    Box(Modifier.heightIn(max = limit)) { content(imeVisible) }
                }
            }
        }, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT))
        frame.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            if (frame.height > 0) {
                measured = true
                position()
                if (!shown) {
                    shown = true
                    frame.postOnAnimation {
                        if (attached) frame.fadePetWindowIn()
                    }
                }
            }
        }
        if (editable) {
            if (Build.VERSION.SDK_INT < 30) params.softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
            ViewCompat.setOnApplyWindowInsetsListener(frame) { _, insets ->
                readIme(insets)
                insets
            }
            ViewCompat.setWindowInsetsAnimationCallback(
                frame,
                object : WindowInsetsAnimationCompat.Callback(DISPATCH_MODE_CONTINUE_ON_SUBTREE) {
                    override fun onProgress(
                        insets: WindowInsetsCompat,
                        runningAnimations: MutableList<WindowInsetsAnimationCompat>,
                    ): WindowInsetsCompat = insets

                    override fun onEnd(animation: WindowInsetsAnimationCompat) {
                        if (animation.typeMask and WindowInsetsCompat.Type.ime() != 0) {
                            frame.post { ViewCompat.getRootWindowInsets(frame)?.let(::readIme) }
                        }
                    }
                },
            )
        }
    }

    fun show(at: PetAnchor) {
        anchor = at
        position()
        display.manager.addView(frame, params)
        attached = true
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
    }

    private fun readIme(insets: WindowInsetsCompat) {
        val local = insets.getInsets(WindowInsetsCompat.Type.ime()).bottom
        val global = if (Build.VERSION.SDK_INT >= 30) {
            display.manager.currentWindowMetrics.windowInsets.getInsets(WindowInsets.Type.ime()).bottom
        } else {
            val visible = Rect().also(frame::getWindowVisibleDisplayFrame)
            anchor?.takeIf { !visible.isEmpty && visible.bottom < it.safe.bottom }
                ?.let { it.displayBottom - visible.bottom } ?: 0
        }
        val visible = global > 0 || insets.isVisible(WindowInsetsCompat.Type.ime())
        imeVisible = visible
        // Local insets can shrink after this window has already moved clear of the keyboard.
        imeBottom = when {
            !visible -> 0
            global > 0 -> global
            else -> maxOf(imeBottom, local)
        }
        position()
    }

    private fun position() {
        val current = anchor ?: return
        val area = current.available(imeBottom)
        val margin = display.px(CardMarginDp).coerceAtMost((minOf(area.width, area.height) - 1).coerceAtLeast(0) / 2)
        val inset = IntRect(area.left + margin, area.top + margin, area.right - margin, area.bottom - margin)
        heightLimit = inset.height
        val width = display.px(CardWidthDp).coerceAtMost(inset.width)
        val height = if (measured) frame.height else display.px(if (editable) InputEstimateDp else CardEstimateDp)
        val target = petPanelPosition(current.pet, inset, IntSize(width, height), display.px(CardGapDp))
        if (params.x == target.left && params.y == target.top && params.width == width) return
        params.x = target.left
        params.y = target.top
        params.width = width
        if (attached) display.manager.updateViewLayout(frame, params)
    }

    private fun handleBack() {
        if (imeVisible) hideKeyboard() else onBack()
    }

    private fun hideKeyboard() {
        val controller = ViewCompat.getWindowInsetsController(frame)
        if (controller != null) controller.hide(WindowInsetsCompat.Type.ime())
        else frame.context.getSystemService(InputMethodManager::class.java)
            ?.hideSoftInputFromWindow(frame.windowToken, 0)
    }

    fun close(keepKeyboard: Boolean) {
        if (!attached) return
        unregisterBack?.invoke()
        if (editable && !keepKeyboard) hideKeyboard()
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
