package com.mine.minechat.feature.browser

import kotlin.math.max
import kotlin.math.min

/** All geometry is in host pixels. The logical viewport never follows the display scale. */
internal data class BrowserWindowSize(val width: Float, val height: Float)
internal data class BrowserWindowPose(val x: Float, val y: Float, val scale: Float)
internal data class BrowserWindowBounds(val x: Float, val y: Float, val width: Float, val height: Float)
internal enum class BrowserWindowMode { Floating, Maximized, Minimized }

internal data class BrowserWindowGeometry(
    val viewport: BrowserWindowSize,
    val floating: BrowserWindowPose,
    val mode: BrowserWindowMode = BrowserWindowMode.Floating,
    val resumeMode: BrowserWindowMode = BrowserWindowMode.Floating,
    val capsuleX: Float = 0f,
    val capsuleY: Float = 0f,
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
    fun resize(dx: Float, dy: Float, area: BrowserWindowSize, minimumWidth: Float): BrowserWindowGeometry {
        val pose = displayed(area)
        val v = viewport
        val deltaScale = (dx * v.width + dy * v.height) / (v.width * v.width + v.height * v.height)
        val limit = min((area.width - pose.x) / v.width, (area.height - pose.y) / v.height)
        val minimum = min(limit, minimumWidth / v.width)
        val scale = (pose.scale + deltaScale).coerceIn(minimum, limit)
        return copy(mode = BrowserWindowMode.Floating, floating = pose.copy(scale = scale))
    }

    fun toggleMaximized(): BrowserWindowGeometry = copy(
        mode = if (mode == BrowserWindowMode.Maximized) BrowserWindowMode.Floating else BrowserWindowMode.Maximized,
    )

    fun minimize(area: BrowserWindowSize, capsule: BrowserWindowSize): BrowserWindowGeometry {
        val bounds = bounds(area)
        return copy(
            mode = BrowserWindowMode.Minimized, resumeMode = mode,
            capsuleX = max(0f, area.width - capsule.width), capsuleY = bounds.y,
        )
    }

    fun restore(): BrowserWindowGeometry = copy(mode = resumeMode)

    fun capsuleBounds(area: BrowserWindowSize, capsule: BrowserWindowSize): BrowserWindowBounds {
        val width = min(capsule.width, area.width)
        val height = min(capsule.height, area.height)
        return BrowserWindowBounds(
            capsuleX.coerceIn(0f, max(0f, area.width - width)),
            capsuleY.coerceIn(0f, max(0f, area.height - height)), width, height,
        )
    }

    fun moveCapsule(dx: Float, dy: Float, area: BrowserWindowSize, capsule: BrowserWindowSize): BrowserWindowGeometry {
        val bounds = capsuleBounds(area, capsule)
        return copy(
            capsuleX = (bounds.x + dx).coerceIn(0f, max(0f, area.width - bounds.width)),
            capsuleY = (bounds.y + dy).coerceIn(0f, max(0f, area.height - bounds.height)),
        )
    }

    private fun constrain(pose: BrowserWindowPose, area: BrowserWindowSize) = pose.copy(
        x = pose.x.coerceIn(0f, max(0f, area.width - viewport.width * pose.scale)),
        y = pose.y.coerceIn(0f, max(0f, area.height - viewport.height * pose.scale)),
    )

    companion object {
        fun initial(viewport: BrowserWindowSize, minimumWidth: Float): BrowserWindowGeometry {
            val scale = max(.72f, minimumWidth / viewport.width).coerceAtMost(1f)
            return BrowserWindowGeometry(viewport, BrowserWindowPose(
                viewport.width * (1f - scale), viewport.height * (1f - scale) * .3f, scale,
            ))
        }
    }
}
