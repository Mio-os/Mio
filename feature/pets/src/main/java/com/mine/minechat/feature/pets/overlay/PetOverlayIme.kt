package com.mine.minechat.feature.pets.overlay

import android.animation.ValueAnimator
import android.graphics.Rect
import android.os.Build
import android.view.View
import android.view.WindowInsets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsAnimationCompat
import androidx.core.view.WindowInsetsCompat
import kotlin.math.roundToInt

/** While the platform animates the IME, only its progress drives the displayed viewport. */
internal class PetOverlayIme(
    private val view: View,
    private val display: PetOverlayDisplay,
    private val anchor: () -> PetAnchor?,
    private val displayed: () -> Boolean,
    private val onViewport: (bottom: Int, ready: Boolean, fallback: Boolean) -> Unit,
) : WindowInsetsAnimationCompat.Callback(DISPATCH_MODE_CONTINUE_ON_SUBTREE) {
    private var running: WindowInsetsAnimationCompat? = null
    private var supplemental: ValueAnimator? = null
    private var supplementalTarget = 0
    private var animateDisplayedWindow = false
    private var startBottom = 0
    private var targetBottom = 0
    private var currentBottom = 0
    private var ready = false
    private var fallback = false
    private var closed = false
    var visible = false
        private set

    private val location = IntArray(2)
    private val visibleFrame = Rect()
    private val finishWaiting = Runnable {
        if (!ready) {
            ready = true
            fallback = !visible
            publish(targetBottom)
        }
    }

    init {
        ViewCompat.setOnApplyWindowInsetsListener(view) { _, insets ->
            updateTarget(insets)
            insets
        }
        ViewCompat.setWindowInsetsAnimationCallback(view, this)
    }

    fun start() {
        if (!ready) view.postDelayed(finishWaiting, ImeStartupTimeoutMillis)
    }

    override fun onPrepare(animation: WindowInsetsAnimationCompat) {
        if (closed || !animation.tracksIme()) return
        cancelSupplemental()
        running = animation
        startBottom = currentBottom
        animateDisplayedWindow = displayed()
    }

    override fun onProgress(
        insets: WindowInsetsCompat,
        runningAnimations: MutableList<WindowInsetsAnimationCompat>,
    ): WindowInsetsCompat {
        val animation = running
        if (animateDisplayedWindow && animation != null && runningAnimations.any { it === animation }) {
            publish(startBottom + ((targetBottom - startBottom) * animation.interpolatedFraction).roundToInt())
        }
        return insets
    }

    override fun onEnd(animation: WindowInsetsAnimationCompat) {
        if (animation !== running) return
        running = null
        if (displayed() && targetBottom - currentBottom > 1) animateDiscreteChange()
        else publish(targetBottom)
        // Some keyboards publish the final display insets after the animation callback.
        view.post { ViewCompat.getRootWindowInsets(view)?.let(::updateTarget) }
    }

    private fun updateTarget(insets: WindowInsetsCompat) {
        if (closed) return
        val global = displayInset()
        visible = global > 0 || insets.isVisible(WindowInsetsCompat.Type.ime())
        targetBottom = if (visible) {
            global.takeIf { it > 0 } ?: localInset(insets).takeIf { it > 0 } ?: targetBottom
        } else 0
        if (visible && targetBottom > 0) {
            ready = true
            fallback = false
            view.removeCallbacks(finishWaiting)
        }

        when {
            !displayed() -> publish(targetBottom)
            running != null -> publish(if (animateDisplayedWindow) currentBottom else targetBottom)
            targetBottom > currentBottom -> animateDiscreteChange()
            else -> {
                cancelSupplemental()
                publish(targetBottom)
            }
        }
    }

    private fun displayInset(): Int {
        if (Build.VERSION.SDK_INT >= 30) {
            return display.manager.currentWindowMetrics.windowInsets.getInsets(WindowInsets.Type.ime()).bottom
        }
        val current = anchor() ?: return 0
        view.getWindowVisibleDisplayFrame(visibleFrame)
        return if (!visibleFrame.isEmpty && visibleFrame.bottom < current.safe.bottom) {
            current.displayBottom - visibleFrame.bottom
        } else 0
    }

    private fun localInset(insets: WindowInsetsCompat): Int {
        val overlap = insets.getInsets(WindowInsetsCompat.Type.ime()).bottom
        val current = anchor() ?: return 0
        if (overlap == 0 || view.height == 0) return 0
        view.getLocationOnScreen(location)
        return (current.displayBottom - (location[1] + view.height - overlap)).coerceAtLeast(0)
    }

    private fun animateDiscreteChange() {
        val destination = targetBottom
        if (supplemental?.isRunning == true && supplementalTarget == destination) return
        cancelSupplemental()
        supplementalTarget = destination
        supplemental = ValueAnimator.ofInt(currentBottom, destination).apply {
            duration = ImeFallbackMoveMillis
            addUpdateListener { publish(it.animatedValue as Int) }
            start()
        }
    }

    private fun publish(bottom: Int) {
        currentBottom = bottom
        onViewport(if (displayed()) bottom else targetBottom, ready, fallback)
    }

    private fun cancelSupplemental() {
        supplemental?.cancel()
        supplemental = null
    }

    fun close() {
        closed = true
        running = null
        view.removeCallbacks(finishWaiting)
        cancelSupplemental()
    }

    private fun WindowInsetsAnimationCompat.tracksIme() = typeMask and WindowInsetsCompat.Type.ime() != 0
}

private const val ImeStartupTimeoutMillis = 800L
private const val ImeFallbackMoveMillis = 145L
