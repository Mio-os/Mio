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

// 小窗逻辑屏比例档位：默认紧凑 2:3（高宽比 1.5:1，对齐系统浮窗与 TestAPK），全屏时自动铺满宿主屏幕。
internal enum class BrowserWindowAspect(val label: String, val ratio: Float) {
    Compact2x3("默认", 2f / 3f),
    Compact3x4("3:4", 3f / 4f),
    Portrait9x16("9:16", 9f / 16f),
    Landscape16x9("16:9", 16f / 9f),
}

// 外层自由小窗几何：内层按固定逻辑视口排版、外层等比缩放（零额外外框高度）；
// 移动/缩放统一基于「按下快照 + 根坐标总位移」计算，1:1 绝对跟手，拖动途中不强切最小化（松手才结算收胶囊）。
internal data class BrowserWindowGeometry(
    val viewport: BrowserWindowSize,
    val position: BrowserWindowPosition,
    val scale: Float = initialFloatingScale,
    val aspect: BrowserWindowAspect = BrowserWindowAspect.Compact2x3,
    val mode: BrowserWindowMode = BrowserWindowMode.Floating,
    val resumeMode: BrowserWindowMode = BrowserWindowMode.Floating,
    val capsulePosition: BrowserWindowPosition? = null,
) {
    // 拖动缩破收起阈值时的视觉提示标记（松手即收胶囊，不松手拉回即恢复）。
    val pendingCollapse: Boolean get() = mode == BrowserWindowMode.Floating && scale < collapseScale

    fun displayed(area: BrowserWindowSize): BrowserWindowPlacementState = when (mode) {
        BrowserWindowMode.Maximized -> BrowserWindowPlacementState(
            x = 0f,
            y = 0f,
            viewport = BrowserWindowSize(area.width.coerceAtLeast(1f), area.height.coerceAtLeast(1f)),
            scale = 1f,
        )
        BrowserWindowMode.Floating, BrowserWindowMode.Minimized -> {
            val fitMax = min(area.width / viewport.width, area.height / viewport.height).coerceAtLeast(.05f)
            val s = scale.coerceAtMost(fitMax)
            val w = viewport.width * s
            val h = viewport.height * s
            val clamped = clampPosition(position, w, h, area)
            BrowserWindowPlacementState(clamped.x, clamped.y, viewport, s)
        }
    }

    // 智能键盘避让：小窗底边若本就高于键盘顶边，则原地一动不动不缩放；只有真被键盘挡住时才上移刚好避开的最小距离。
    fun displayedForKeyboard(full: BrowserWindowSize, keyboardPx: Float, safeTop: Float = 0f): BrowserWindowPlacementState {
        if (keyboardPx <= 0f) return displayed(full)
        val availH = (full.height - keyboardPx).coerceAtLeast(1f)
        if (mode == BrowserWindowMode.Maximized) {
            return BrowserWindowPlacementState(0f, 0f, BrowserWindowSize(full.width.coerceAtLeast(1f), availH), 1f)
        }
        val base = displayed(full)
        if (base.y + base.height <= availH) return base
        val topBound = safeTop.coerceIn(0f, max(0f, availH - 1f))
        val maxFitH = (availH - topBound).coerceAtLeast(1f)
        if (base.height <= maxFitH) {
            return base.copy(y = (availH - base.height).coerceAtLeast(topBound))
        }
        val fitScale = min(full.width / viewport.width, maxFitH / viewport.height).coerceAtLeast(.05f)
        val w = viewport.width * fitScale
        val h = viewport.height * fitScale
        val clampedX = base.x.coerceIn(0f, max(0f, full.width - w))
        return BrowserWindowPlacementState(clampedX, (availH - h).coerceAtLeast(0f), viewport, fitScale)
    }

    // 基于按下快照的根坐标总位移移动小窗（零增量漂移、1:1 跟手）。
    fun moveFrom(totalDx: Float, totalDy: Float, area: BrowserWindowSize): BrowserWindowGeometry {
        val cur = displayed(area)
        val next = clampPosition(BrowserWindowPosition(cur.x + totalDx, cur.y + totalDy), cur.width, cur.height, area)
        return copy(mode = BrowserWindowMode.Floating, position = next)
    }

    fun beginMove(area: BrowserWindowSize): BrowserWindowGeometry {
        if (mode != BrowserWindowMode.Maximized) return this
        val target = copy(mode = BrowserWindowMode.Floating).displayed(area)
        val centered = clampPosition(
            BrowserWindowPosition((area.width - target.width) / 2f, target.y.coerceAtMost(area.height * .08f)),
            target.width,
            target.height,
            area,
        )
        return copy(mode = BrowserWindowMode.Floating, position = centered)
    }

    // 基于按下快照拖动底边：以水平中心为锚点、按根坐标总位移 totalDy 精确 1:1 等比缩放，途中绝不中断手势。
    fun resizeBottomFrom(totalDy: Float, area: BrowserWindowSize): BrowserWindowGeometry {
        val cur = displayed(area)
        val cx = cur.x + cur.width / 2f
        val requested = (cur.height + totalDy) / viewport.height
        return applyScaleFrom(cur, requested, area) { nextW -> cx - nextW / 2f }
    }

    // 基于按下快照拖动左下/右下角：锁住对侧上角，按根坐标总位移 1:1 等比缩放，途中绝不中断手势。
    fun resizeCornerFrom(totalDx: Float, totalDy: Float, fromLeft: Boolean, area: BrowserWindowSize): BrowserWindowGeometry {
        val cur = displayed(area)
        val signedDx = if (fromLeft) -totalDx else totalDx
        val r = viewport.width / viewport.height
        val deltaH = (signedDx * r + totalDy) / (r * r + 1f)
        val requested = (cur.height + deltaH) / viewport.height
        val anchorRight = cur.x + cur.width
        return applyScaleFrom(cur, requested, area) { nextW ->
            if (fromLeft) anchorRight - nextW else cur.x
        }
    }

    // 松手结算：若最终比例低于 collapseScale，则以可用最小比例保存并收成胶囊。
    fun settleResize(area: BrowserWindowSize): BrowserWindowGeometry {
        if (mode != BrowserWindowMode.Floating || scale >= collapseScale) return this
        val cur = displayed(area)
        val cx = cur.x + cur.width / 2f
        val maxS = min(area.width / viewport.width, area.height / viewport.height).coerceAtLeast(.05f)
        val safeS = collapseScale.coerceAtMost(maxS)
        val safeW = viewport.width * safeS
        val safeH = viewport.height * safeS
        val restoredPos = clampPosition(BrowserWindowPosition(cx - safeW / 2f, cur.y), safeW, safeH, area)
        return copy(mode = BrowserWindowMode.Floating, scale = safeS, position = restoredPos).minimize(area)
    }

    fun setAspect(nextAspect: BrowserWindowAspect, host: BrowserWindowSize): BrowserWindowGeometry {
        val cur = displayed(host)
        val cx = cur.x + cur.width / 2f
        val cy = cur.y + cur.height / 2f
        val nextVp = logicalViewport(host, nextAspect)
        val maxS = min(host.width * maxFloatingFraction / nextVp.width, host.height * maxFloatingFraction / nextVp.height)
        val nextScale = scale.coerceIn(collapseScale.coerceAtMost(maxS), maxS.coerceAtLeast(collapseScale))
        val nextW = nextVp.width * nextScale
        val nextH = nextVp.height * nextScale
        val placed = clampPosition(BrowserWindowPosition(cx - nextW / 2f, cy - nextH / 2f), nextW, nextH, host)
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

    fun minimize(area: BrowserWindowSize): BrowserWindowGeometry = copy(
        mode = BrowserWindowMode.Minimized,
        resumeMode = mode,
        capsulePosition = capsulePosition ?: displayed(area).let { BrowserWindowPosition(it.x, it.y) },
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

    private fun applyScaleFrom(
        anchor: BrowserWindowPlacementState,
        requested: Float,
        area: BrowserWindowSize,
        nextX: (Float) -> Float,
    ): BrowserWindowGeometry {
        val maxS = min(area.width / viewport.width, (area.height - anchor.y).coerceAtLeast(1f) / viewport.height)
            .coerceAtMost(min(area.width / viewport.width, area.height / viewport.height))
            .coerceAtLeast(.05f)
        val minS = minDragScale.coerceAtMost(maxS)
        val clampedScale = requested.coerceIn(minS, maxS)
        val nextW = viewport.width * clampedScale
        val nextH = viewport.height * clampedScale
        val placed = clampPosition(BrowserWindowPosition(nextX(nextW), anchor.y), nextW, nextH, area)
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
        const val minDragScale = .22f
        const val initialFloatingScale = .62f
        private const val maxFloatingFraction = .94f

        fun logicalViewport(host: BrowserWindowSize, aspect: BrowserWindowAspect): BrowserWindowSize {
            val w = host.width.coerceAtLeast(1f)
            val h = (w / aspect.ratio).coerceAtMost(host.height.coerceAtLeast(1f)).coerceAtLeast(1f)
            val finalW = (h * aspect.ratio).coerceAtLeast(1f)
            return BrowserWindowSize(finalW, h)
        }

        // 首次打开：紧凑 2:3 比例右上角浮窗（宽约 62%、高约 1.5 倍宽，对齐系统小窗与 TestAPK，不细长不遮挡聊天）。
        fun initial(host: BrowserWindowSize, topMargin: Float = 0f, endMargin: Float = 0f): BrowserWindowGeometry {
            val vp = logicalViewport(host, BrowserWindowAspect.Compact2x3)
            val w = vp.width * initialFloatingScale
            val h = vp.height * initialFloatingScale
            val x = (host.width - w - endMargin).coerceAtLeast(0f)
            val y = topMargin.coerceIn(0f, max(0f, host.height - h))
            return BrowserWindowGeometry(
                viewport = vp,
                position = BrowserWindowPosition(x, y),
                scale = initialFloatingScale,
                aspect = BrowserWindowAspect.Compact2x3,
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
