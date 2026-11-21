package com.mine.minechat.feature.browser

import kotlin.math.max
import kotlin.math.min

/** All geometry is in host pixels. The logical viewport never follows the display scale. */
internal data class BrowserWindowSize(val width: Float, val height: Float)
internal data class BrowserWindowPose(val x: Float, val y: Float, val scale: Float)
internal data class BrowserWindowPosition(val x: Float, val y: Float)
internal data class BrowserWindowBounds(val x: Float, val y: Float, val width: Float, val height: Float) {
    val right get() = x + width
    val bottom get() = y + height
}
internal enum class BrowserWindowMode { Floating, Maximized, Minimized }

internal data class BrowserWindowGeometry(
    val viewport: BrowserWindowSize,
    val floating: BrowserWindowPose,
    val mode: BrowserWindowMode = BrowserWindowMode.Floating,
    val resumeMode: BrowserWindowMode = BrowserWindowMode.Floating,
    val capsulePosition: BrowserWindowPosition? = null,
) {
    fun maximumScale(area: BrowserWindowSize): Float = min(area.width / viewport.width, area.height / viewport.height)

    fun fitPose(pose: BrowserWindowPose, area: BrowserWindowSize): BrowserWindowPose =
        constrain(pose.copy(scale = min(pose.scale, maximumScale(area))), area)

    fun displayed(area: BrowserWindowSize): BrowserWindowPose {
        val scale = if (mode == BrowserWindowMode.Maximized) maximumScale(area)
        else min(floating.scale, maximumScale(area))
        return if (mode == BrowserWindowMode.Maximized) {
            BrowserWindowPose((area.width - viewport.width * scale) / 2f, 0f, scale)
        } else constrain(floating.copy(scale = scale), area)
    }

    fun bounds(area: BrowserWindowSize): BrowserWindowBounds {
        val pose = displayed(area)
        return BrowserWindowBounds(pose.x, pose.y, viewport.width * pose.scale, viewport.height * pose.scale)
    }

    fun move(dx: Float, dy: Float, area: BrowserWindowSize): BrowserWindowGeometry {
        val pose = displayed(area)
        return copy(mode = BrowserWindowMode.Floating, floating = constrain(pose.copy(x = pose.x + dx, y = pose.y + dy), area))
    }

    fun beginMove(area: BrowserWindowSize): BrowserWindowGeometry {
        if (mode != BrowserWindowMode.Maximized) return this
        val maxBounds = bounds(area)
        val scale = min(floating.scale, maximumScale(area))
        val pose = BrowserWindowPose(maxBounds.x + (maxBounds.width - viewport.width * scale) / 2f, 0f, scale)
        return copy(mode = BrowserWindowMode.Floating, floating = constrain(pose, area))
    }

    /** Project the corner delta onto the fixed aspect ratio, anchored at the top left. */
    fun resize(dx: Float, dy: Float, area: BrowserWindowSize): BrowserWindowGeometry {
        val pose = displayed(area)
        val v = viewport
        val deltaScale = (dx * v.width + dy * v.height) / (v.width * v.width + v.height * v.height)
        val limit = min((area.width - pose.x) / v.width, (area.height - pose.y) / v.height)
        val requested = pose.scale + deltaScale
        if (deltaScale < 0f && requested < collapseScale) {
            // Restore to a usable 30% window, never to an invisible or negative-sized page.
            return copy(mode = BrowserWindowMode.Floating, floating = pose.copy(scale = collapseScale)).minimize(area)
        }
        val scale = min(requested, limit)
        return copy(mode = BrowserWindowMode.Floating, floating = pose.copy(scale = scale))
    }

    fun toggleMaximized(): BrowserWindowGeometry = copy(
        mode = if (mode == BrowserWindowMode.Maximized) BrowserWindowMode.Floating else BrowserWindowMode.Maximized,
    )

    fun minimize(area: BrowserWindowSize): BrowserWindowGeometry = copy(
        mode = BrowserWindowMode.Minimized, resumeMode = mode,
        // Only the first collapse chooses a position; full-screen and IME changes never overwrite it.
        capsulePosition = capsulePosition ?: bounds(area).let { BrowserWindowPosition(it.x, it.y) },
    )

    fun restore(): BrowserWindowGeometry = copy(mode = resumeMode)

    fun capsuleBounds(safe: BrowserWindowBounds, capsule: BrowserWindowSize): BrowserWindowBounds {
        val width = min(capsule.width, safe.width)
        val height = min(capsule.height, safe.height)
        val position = capsulePosition ?: BrowserWindowPosition(safe.x, safe.y)
        return BrowserWindowBounds(
            position.x.coerceIn(safe.x, safe.right - width),
            position.y.coerceIn(safe.y, safe.bottom - height), width, height,
        )
    }

    fun moveCapsule(dx: Float, dy: Float, safe: BrowserWindowBounds, capsule: BrowserWindowSize): BrowserWindowGeometry {
        val bounds = capsuleBounds(safe, capsule)
        return copy(
            capsulePosition = BrowserWindowPosition(
                (bounds.x + dx).coerceIn(safe.x, safe.right - bounds.width),
                (bounds.y + dy).coerceIn(safe.y, safe.bottom - bounds.height),
            ),
        )
    }

    private fun constrain(pose: BrowserWindowPose, area: BrowserWindowSize) = pose.copy(
        x = pose.x.coerceIn(0f, max(0f, area.width - viewport.width * pose.scale)),
        y = pose.y.coerceIn(0f, max(0f, area.height - viewport.height * pose.scale)),
    )

    companion object {
        const val collapseScale = .30f
        private const val initialFloatingScale = .75f

        fun initial(viewport: BrowserWindowSize): BrowserWindowGeometry {
            val scale = initialFloatingScale
            return BrowserWindowGeometry(viewport, BrowserWindowPose(
                viewport.width * (1f - scale), viewport.height * (1f - scale) * .3f, scale,
            ), mode = BrowserWindowMode.Maximized, resumeMode = BrowserWindowMode.Maximized)
        }
    }
}
