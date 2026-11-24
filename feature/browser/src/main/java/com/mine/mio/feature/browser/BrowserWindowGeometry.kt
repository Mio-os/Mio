package com.mine.mio.feature.browser

import kotlin.math.max
import kotlin.math.min

internal data class BrowserWindowSize(val width: Float, val height: Float)
internal data class BrowserWindowPosition(val x: Float, val y: Float)
internal data class BrowserWindowBounds(val x: Float, val y: Float, val width: Float, val height: Float) {
    val right get() = x + width
    val bottom get() = y + height
}

internal data class BrowserWindowPlacementState(
    val x: Float,
    val y: Float,
    val viewport: BrowserWindowSize,
    val scale: Float,
) {
    val width get() = viewport.width * scale
    val height get() = viewport.height * scale
    val bounds get() = BrowserWindowBounds(x, y, width, height)
}

internal enum class BrowserWindowMode { Floating, Maximized, Minimized }

// 浏览器逻辑屏比例档位（仅影响内层固定逻辑视口形状；日常拖大拖小一律整窗等比缩放，不触发重排）。
internal enum class BrowserWindowAspect(val label: String, val ratio: Float?) {
    Screen("手机", null),
    Portrait9x16("9:16", 9f / 16f),
    Compact3x4("3:4", 3f / 4f),
    Landscape16x9("16:9", 16f / 9f),
}

// 外层自由小窗几何（两层封装）：内层恒以固定逻辑视口排版，外层按 scale 等比缩放整窗并管理位置与三态。
internal data class BrowserWindowGeometry(
    val viewport: BrowserWindowSize,
    val position: BrowserWindowPosition,
    val scale: Float = initialFloatingScale,
    val aspect: BrowserWindowAspect = BrowserWindowAspect.Screen,
    val mode: BrowserWindowMode = BrowserWindowMode.Floating,
    val resumeMode: BrowserWindowMode = BrowserWindowMode.Floating,
    val capsulePosition: BrowserWindowPosition? = null,
) {
    // 计算当前实际投影（x, y, 逻辑视口, 缩放比）；chromeHeight = 外层上下手势条占用的非缩放高度（全屏为 0）。
    fun displayed(area: BrowserWindowSize, chromeHeight: Float = 0f): BrowserWindowPlacementState = when (mode) {
        BrowserWindowMode.Maximized -> {
            val s = min(area.width / viewport.width, area.height / viewport.height).coerceAtLeast(.05f)
            val w = viewport.width * s
            val h = viewport.height * s
            BrowserWindowPlacementState(
                x = ((area.width - w) / 2f).coerceAtLeast(0f),
                y = ((area.height - h) / 2f).coerceAtLeast(0f),
                viewport = viewport,
                scale = s,
            )
        }
        BrowserWindowMode.Floating, BrowserWindowMode.Minimized -> {
            val availH = (area.height - chromeHeight).coerceAtLeast(1f)
            val fitMax = min(area.width / viewport.width, availH / viewport.height).coerceAtLeast(.05f)
            val s = scale.coerceAtMost(fitMax)
            val totalW = viewport.width * s
            val totalH = viewport.height * s + chromeHeight
            val clamped = clampPosition(position, totalW, totalH, area)
            BrowserWindowPlacementState(clamped.x, clamped.y, viewport, s)
        }
    }

    fun move(dx: Float, dy: Float, area: BrowserWindowSize, chromeHeight: Float = 0f): BrowserWindowGeometry {
        val cur = displayed(area, chromeHeight)
        val totalH = cur.height + chromeHeight
        val next = clampPosition(BrowserWindowPosition(cur.x + dx, cur.y + dy), cur.width, totalH, area)
        return copy(mode = BrowserWindowMode.Floating, position = next)
    }

    fun beginMove(area: BrowserWindowSize, chromeHeight: Float = 0f): BrowserWindowGeometry {
        if (mode != BrowserWindowMode.Maximized) return this
        val target = copy(mode = BrowserWindowMode.Floating).displayed(area, chromeHeight)
        val totalH = target.height + chromeHeight
        val centered = clampPosition(
            BrowserWindowPosition((area.width - target.width) / 2f, target.y.coerceAtMost(area.height * .08f)),
            target.width,
            totalH,
            area,
        )
        return copy(mode = BrowserWindowMode.Floating, position = centered)
    }

    // 拖动整条底边：以水平中心为锚点，按纵向位移 dy 等比缩放（对齐 TestAPK 手感），缩破下限自动收胶囊。
    fun resizeBottom(dy: Float, area: BrowserWindowSize, chromeHeight: Float = 0f): BrowserWindowGeometry {
        val cur = displayed(area, chromeHeight)
        val cx = cur.x + cur.width / 2f
        val requested = (cur.height + dy) / viewport.height
        return applyScale(requested, area, chromeHeight) { nextW -> cx - nextW / 2f }
    }

    // 拖动左下或右下角：按对角投影等比缩放并锁住对侧上角，缩破下限自动收胶囊。
    fun resizeCorner(dx: Float, dy: Float, fromLeft: Boolean, area: BrowserWindowSize, chromeHeight: Float = 0f): BrowserWindowGeometry {
        val cur = displayed(area, chromeHeight)
        val signedDx = if (fromLeft) -dx else dx
        val r = viewport.width / viewport.height
        val deltaH = (signedDx * r + dy) / (r * r + 1f)
        val requested = (cur.height + deltaH) / viewport.height
        val anchorRight = cur.x + cur.width
        return applyScale(requested, area, chromeHeight) { nextW ->
            if (fromLeft) anchorRight - nextW else cur.x
        }
    }

    // 切换内层逻辑屏比例（手机/9:16/3:4/16:9）：只改逻辑视口一次，保持小窗中心不跑偏。
    fun setAspect(nextAspect: BrowserWindowAspect, host: BrowserWindowSize, chromeHeight: Float = 0f): BrowserWindowGeometry {
        val cur = displayed(host, chromeHeight)
        val cx = cur.x + cur.width / 2f
        val cy = cur.y + (cur.height + chromeHeight) / 2f
        val nextVp = logicalViewport(host, nextAspect)
        val availH = (host.height - chromeHeight).coerceAtLeast(1f)
        val maxS = min(host.width * maxFloatingFraction / nextVp.width, availH * maxFloatingFraction / nextVp.height)
        val nextScale = scale.coerceIn(collapseScale.coerceAtMost(maxS), maxS.coerceAtLeast(collapseScale))
        val nextW = nextVp.width * nextScale
        val nextTotalH = nextVp.height * nextScale + chromeHeight
        val placed = clampPosition(BrowserWindowPosition(cx - nextW / 2f, cy - nextTotalH / 2f), nextW, nextTotalH, host)
        return copy(
            viewport = nextVp,
            aspect = nextAspect,
            scale = nextScale,
            mode = BrowserWindowMode.Floating,
            position = placed,
        )
    }

    fun toggleMaximized(): BrowserWindowGeometry = copy(
        mode = if (mode == BrowserWindowMode.Maximized) BrowserWindowMode.Floating else BrowserWindowMode.Maximized,
    )

    fun minimize(area: BrowserWindowSize, chromeHeight: Float = 0f): BrowserWindowGeometry = copy(
        mode = BrowserWindowMode.Minimized,
        resumeMode = mode,
        capsulePosition = capsulePosition ?: displayed(area, chromeHeight).let { BrowserWindowPosition(it.x, it.y) },
    )

    fun restore(): BrowserWindowGeometry = copy(mode = resumeMode)

    fun capsuleBounds(safe: BrowserWindowBounds, capsule: BrowserWindowSize): BrowserWindowBounds {
        val width = min(capsule.width, safe.width)
        val height = min(capsule.height, safe.height)
        val pos = capsulePosition ?: BrowserWindowPosition(safe.right - width, safe.y)
        return BrowserWindowBounds(
            pos.x.coerceIn(safe.x, max(safe.x, safe.right - width)),
            pos.y.coerceIn(safe.y, max(safe.y, safe.bottom - height)),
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

    private fun applyScale(
        requested: Float,
        area: BrowserWindowSize,
        chromeHeight: Float,
        nextX: (Float) -> Float,
    ): BrowserWindowGeometry {
        val cur = displayed(area, chromeHeight)
        val availH = (area.height - chromeHeight).coerceAtLeast(1f)
        val maxS = min(area.width / viewport.width, availH / viewport.height).coerceAtLeast(.05f)
        val minS = collapseScale.coerceAtMost(maxS)
        if (requested < cur.scale && requested < minS) {
            val safeW = viewport.width * minS
            val safeTotalH = viewport.height * minS + chromeHeight
            val restoredPos = clampPosition(BrowserWindowPosition(nextX(safeW), cur.y), safeW, safeTotalH, area)
            return copy(mode = BrowserWindowMode.Floating, scale = minS, position = restoredPos).minimize(area, chromeHeight)
        }
        val clampedScale = requested.coerceIn(minS, maxS)
        val nextW = viewport.width * clampedScale
        val nextTotalH = viewport.height * clampedScale + chromeHeight
        val placed = clampPosition(BrowserWindowPosition(nextX(nextW), cur.y), nextW, nextTotalH, area)
        return copy(mode = BrowserWindowMode.Floating, scale = clampedScale, position = placed)
    }

    private fun clampPosition(
        pos: BrowserWindowPosition,
        width: Float,
        height: Float,
        area: BrowserWindowSize,
    ): BrowserWindowPosition = BrowserWindowPosition(
        x = pos.x.coerceIn(0f, max(0f, area.width - width)),
        y = pos.y.coerceIn(0f, max(0f, area.height - height)),
    )

    companion object {
        const val collapseScale = .30f
        const val initialFloatingScale = .54f
        private const val maxFloatingFraction = .94f

        fun logicalViewport(host: BrowserWindowSize, aspect: BrowserWindowAspect): BrowserWindowSize {
            val ratio = aspect.ratio ?: return BrowserWindowSize(host.width.coerceAtLeast(1f), host.height.coerceAtLeast(1f))
            // 以宿主宽为逻辑基准构造独立比例屏，保证横竖屏与手机屏字号舒适一致。
            val w = host.width.coerceAtLeast(1f)
            val h = (w / ratio).coerceAtMost(host.height.coerceAtLeast(1f) * 1.15f).coerceAtLeast(1f)
            val finalW = (h * ratio).coerceAtLeast(1f)
            return BrowserWindowSize(finalW, h)
        }

        // 首次打开：默认右上角悬浮小窗（像手机系统自由小窗，不遮挡底层聊天消息流与停止按钮）。
        fun initial(host: BrowserWindowSize, topMargin: Float = 0f, endMargin: Float = 0f): BrowserWindowGeometry {
            val vp = logicalViewport(host, BrowserWindowAspect.Screen)
            val w = vp.width * initialFloatingScale
            val x = (host.width - w - endMargin).coerceAtLeast(0f)
            val y = topMargin.coerceIn(0f, max(0f, host.height - vp.height * initialFloatingScale))
            return BrowserWindowGeometry(
                viewport = vp,
                position = BrowserWindowPosition(x, y),
                scale = initialFloatingScale,
                aspect = BrowserWindowAspect.Screen,
                mode = BrowserWindowMode.Floating,
                resumeMode = BrowserWindowMode.Floating,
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
