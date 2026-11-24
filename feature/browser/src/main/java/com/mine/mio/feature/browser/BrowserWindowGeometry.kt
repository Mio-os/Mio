package com.mine.mio.feature.browser

import kotlin.math.max
import kotlin.math.min

internal data class BrowserWindowSize(val width: Float, val height: Float)
internal data class BrowserWindowPosition(val x: Float, val y: Float)
internal data class BrowserWindowBounds(val x: Float, val y: Float, val width: Float, val height: Float) {
    val right get() = x + width
    val bottom get() = y + height
}

internal enum class BrowserWindowMode { Floating, Maximized, Minimized }

// 独立于手机屏幕比例的小窗比例档位（默认 9:16 竖屏小窗，支持切换 3:4 阅读小窗与 16:9 横屏小窗）。
internal enum class BrowserWindowAspect(val label: String, val ratio: Float) {
    Portrait9x16("9:16", 9f / 16f),
    Compact3x4("3:4", 3f / 4f),
    Landscape16x9("16:9", 16f / 9f),
}

// 浏览器窗口几何（宿主机像素）：最大化铺满宿主，小窗按独立比例真实尺寸排布（WebView 清晰重排、零缩放模糊）。
internal data class BrowserWindowGeometry(
    val floating: BrowserWindowBounds,
    val aspect: BrowserWindowAspect = BrowserWindowAspect.Portrait9x16,
    val mode: BrowserWindowMode = BrowserWindowMode.Maximized,
    val resumeMode: BrowserWindowMode = BrowserWindowMode.Maximized,
    val capsulePosition: BrowserWindowPosition? = null,
) {
    fun displayed(area: BrowserWindowSize): BrowserWindowBounds = when (mode) {
        BrowserWindowMode.Maximized -> BrowserWindowBounds(0f, 0f, area.width, area.height)
        BrowserWindowMode.Floating, BrowserWindowMode.Minimized -> fitFloating(floating, area)
    }

    fun move(dx: Float, dy: Float, area: BrowserWindowSize): BrowserWindowGeometry {
        val cur = displayed(area)
        val next = clampPosition(cur.copy(x = cur.x + dx, y = cur.y + dy), area)
        return copy(mode = BrowserWindowMode.Floating, floating = next)
    }

    fun beginMove(area: BrowserWindowSize): BrowserWindowGeometry {
        if (mode != BrowserWindowMode.Maximized) return this
        val target = fitFloating(floating, area)
        val centered = clampPosition(target.copy(x = (area.width - target.width) / 2f, y = target.y.coerceAtMost(area.height * .08f)), area)
        return copy(mode = BrowserWindowMode.Floating, floating = centered)
    }

    // 拖动右下角按当前独立比例等比缩放小窗；继续向内缩破阈值自动收成胶囊并保留可用恢复尺寸。
    fun resize(dx: Float, dy: Float, area: BrowserWindowSize): BrowserWindowGeometry {
        val cur = displayed(area)
        val r = aspect.ratio
        val deltaW = (dx * r + dy) * r / (r * r + 1f)
        val maxW = min(area.width - cur.x, (area.height - cur.y) * r).coerceAtLeast(1f)
        val minW = collapseWidth(area).coerceAtMost(maxW)
        val requestedW = cur.width + deltaW
        if (deltaW < 0f && requestedW < minW) {
            val safeW = minW.coerceAtMost(maxW)
            val restored = clampPosition(BrowserWindowBounds(cur.x, cur.y, safeW, safeW / r), area)
            return copy(mode = BrowserWindowMode.Floating, floating = restored).minimize(area)
        }
        val nextW = requestedW.coerceIn(minW, maxW)
        val next = clampPosition(BrowserWindowBounds(cur.x, cur.y, nextW, nextW / r), area)
        return copy(mode = BrowserWindowMode.Floating, floating = next)
    }

    // 切换独立小窗比例（9:16 / 3:4 / 16:9）：保持窗口中心接近原位并落在宿主安全区内。
    fun setAspect(nextAspect: BrowserWindowAspect, area: BrowserWindowSize): BrowserWindowGeometry {
        val cur = if (mode == BrowserWindowMode.Floating) displayed(area) else fitFloating(floating, area)
        val cx = cur.x + cur.width / 2f
        val cy = cur.y + cur.height / 2f
        val sized = buildFloatingBounds(area, nextAspect, preferredWidth = cur.width)
        val placed = clampPosition(sized.copy(x = cx - sized.width / 2f, y = cy - sized.height / 2f), area)
        return copy(aspect = nextAspect, mode = BrowserWindowMode.Floating, floating = placed)
    }

    fun toggleMaximized(): BrowserWindowGeometry = copy(
        mode = if (mode == BrowserWindowMode.Maximized) BrowserWindowMode.Floating else BrowserWindowMode.Maximized,
    )

    fun minimize(area: BrowserWindowSize): BrowserWindowGeometry = copy(
        mode = BrowserWindowMode.Minimized,
        resumeMode = mode,
        capsulePosition = capsulePosition ?: displayed(area).let { BrowserWindowPosition(it.x, it.y) },
    )

    fun restore(): BrowserWindowGeometry = copy(mode = resumeMode)

    fun capsuleBounds(safe: BrowserWindowBounds, capsule: BrowserWindowSize): BrowserWindowBounds {
        val width = min(capsule.width, safe.width)
        val height = min(capsule.height, safe.height)
        val position = capsulePosition ?: BrowserWindowPosition(safe.right - width, safe.y)
        return BrowserWindowBounds(
            position.x.coerceIn(safe.x, max(safe.x, safe.right - width)),
            position.y.coerceIn(safe.y, max(safe.y, safe.bottom - height)),
            width,
            height,
        )
    }

    fun moveCapsule(dx: Float, dy: Float, safe: BrowserWindowBounds, capsule: BrowserWindowSize): BrowserWindowGeometry {
        val bounds = capsuleBounds(safe, capsule)
        return copy(
            capsulePosition = BrowserWindowPosition(
                (bounds.x + dx).coerceIn(safe.x, max(safe.x, safe.right - bounds.width)),
                (bounds.y + dy).coerceIn(safe.y, max(safe.y, safe.bottom - bounds.height)),
            ),
        )
    }

    private fun fitFloating(rect: BrowserWindowBounds, area: BrowserWindowSize): BrowserWindowBounds {
        val r = aspect.ratio
        val maxW = min(area.width, area.height * r).coerceAtLeast(1f)
        val width = rect.width.coerceIn(min(collapseWidth(area), maxW), maxW)
        val height = min(width / r, area.height).coerceAtLeast(1f)
        val finalW = min(width, height * r).coerceAtLeast(1f)
        return clampPosition(BrowserWindowBounds(rect.x, rect.y, finalW, height), area)
    }

    private fun clampPosition(rect: BrowserWindowBounds, area: BrowserWindowSize): BrowserWindowBounds = rect.copy(
        x = rect.x.coerceIn(0f, max(0f, area.width - rect.width)),
        y = rect.y.coerceIn(0f, max(0f, area.height - rect.height)),
    )

    companion object {
        const val collapseWidthFraction = .44f
        private const val initialFloatingWidthFraction = .84f

        fun collapseWidth(area: BrowserWindowSize): Float =
            min(area.width * collapseWidthFraction, area.height * .45f).coerceAtLeast(1f)

        fun buildFloatingBounds(
            area: BrowserWindowSize,
            aspect: BrowserWindowAspect,
            preferredWidth: Float = area.width * initialFloatingWidthFraction,
        ): BrowserWindowBounds {
            val r = aspect.ratio
            val maxW = min(area.width * .94f, area.height * .82f * r).coerceAtLeast(1f)
            val minW = collapseWidth(area).coerceAtMost(maxW)
            val width = preferredWidth.coerceIn(minW, maxW)
            val height = (width / r).coerceAtMost(area.height * .88f).coerceAtLeast(1f)
            val finalW = min(width, height * r).coerceAtLeast(1f)
            val x = ((area.width - finalW) / 2f).coerceAtLeast(0f)
            val y = ((area.height - height) * .25f).coerceAtLeast(0f)
            return BrowserWindowBounds(x, y, finalW, height)
        }

        fun initial(area: BrowserWindowSize): BrowserWindowGeometry {
            val aspect = BrowserWindowAspect.Portrait9x16
            return BrowserWindowGeometry(
                floating = buildFloatingBounds(area, aspect),
                aspect = aspect,
                mode = BrowserWindowMode.Maximized,
                resumeMode = BrowserWindowMode.Maximized,
            )
        }
    }
}

internal fun browserSafeBounds(
    host: BrowserWindowSize,
    left: Float,
    top: Float,
    right: Float,
    bottom: Float,
): BrowserWindowBounds {
    val safeLeft = left.coerceIn(0f, host.width)
    val safeTop = top.coerceIn(0f, host.height)
    val safeRight = (host.width - right).coerceIn(safeLeft, host.width)
    val safeBottom = (host.height - bottom).coerceIn(safeTop, host.height)
    return BrowserWindowBounds(safeLeft, safeTop, (safeRight - safeLeft).coerceAtLeast(1f), (safeBottom - safeTop).coerceAtLeast(1f))
}
