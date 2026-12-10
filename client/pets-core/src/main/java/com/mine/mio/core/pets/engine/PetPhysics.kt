package com.mine.mio.core.pets.engine

import com.mine.mio.core.model.PET_BASE_HEIGHT_RATIO
import com.mine.mio.core.model.PET_SIZE_PERCENT_MAX
import com.mine.mio.core.model.PET_SIZE_PERCENT_MIN
import com.mine.mio.core.model.PetSize
import com.mine.mio.core.pets.pack.PetContentInsets
import com.mine.mio.core.pets.pack.PetRect
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.roundToInt

data class PetDisplayMetrics(
    val screenWidth: Int,
    val screenHeight: Int,
    val safeArea: PetRect,
)

data class PetWindowSize(val width: Int, val height: Int)

enum class PetEdge { Left, Right }

data class FlingStep(
    val x: Float,
    val y: Float,
    val vx: Float,
    val vy: Float,
    val settled: Boolean,
    val hitEdge: PetEdge? = null,
)

fun solvePetWindowSize(
    frameWidth: Int,
    frameHeight: Int,
    screenWidth: Int,
    screenHeight: Int,
    size: PetSize,
): PetWindowSize = solvePetWindowSize(frameWidth, frameHeight, screenWidth, screenHeight, size.percent)

fun solvePetWindowSize(
    frameWidth: Int,
    frameHeight: Int,
    screenWidth: Int,
    screenHeight: Int,
    sizePercent: Int,
): PetWindowSize {
    val shortEdge = min(screenWidth, screenHeight).coerceAtLeast(1)
    val scale = sizePercent.coerceIn(PET_SIZE_PERCENT_MIN, PET_SIZE_PERCENT_MAX) / 100f
    val targetHeight = (shortEdge * PET_BASE_HEIGHT_RATIO * scale).roundToInt().coerceIn(MinPetPx, MaxPetPx)
    val aspect = (frameWidth.toFloat() / frameHeight.coerceAtLeast(1).toFloat()).coerceIn(0.45f, 2.2f)
    val targetWidth = (targetHeight * aspect).roundToInt().coerceIn(MinPetPx, MaxPetPx)
    return PetWindowSize(targetWidth, targetHeight)
}

fun clampPetPosition(x: Int, y: Int, size: PetWindowSize, safeArea: PetRect): Pair<Int, Int> {
    val minX = safeArea.left
    val maxX = (safeArea.right - size.width).coerceAtLeast(minX)
    val minY = safeArea.top
    val maxY = (safeArea.bottom - size.height).coerceAtLeast(minY)
    return x.coerceIn(minX, maxX) to y.coerceIn(minY, maxY)
}

fun defaultPetPosition(size: PetWindowSize, safeArea: PetRect): Pair<Int, Int> {
    val desiredX = safeArea.right - size.width - DefaultEdgeMarginPx
    val desiredY = safeArea.bottom - size.height - (safeArea.height * 0.16f).roundToInt()
    return clampPetPosition(desiredX, desiredY, size, safeArea)
}

/**
 * 桌宠本体全屏活动/反弹边界：覆盖整块物理屏幕（不受状态栏与底部导航栏限制），
 * 并按角色透明留白占比 [insets] 外扩窗口坐标，使角色真实可见身体严丝合缝撞击屏幕四边。
 */
fun petPlayBounds(
    metrics: PetDisplayMetrics,
    size: PetWindowSize,
    insets: PetContentInsets = PetContentInsets(),
): PetRect {
    val padLeft = (size.width * insets.left.coerceIn(0f, MaxContentInsetRatio)).roundToInt()
    val padTop = (size.height * insets.top.coerceIn(0f, MaxContentInsetRatio)).roundToInt()
    val padRight = (size.width * insets.right.coerceIn(0f, MaxContentInsetRatio)).roundToInt()
    val padBottom = (size.height * insets.bottom.coerceIn(0f, MaxContentInsetRatio)).roundToInt()
    return PetRect(
        left = -padLeft,
        top = -padTop,
        right = metrics.screenWidth + padRight,
        bottom = metrics.screenHeight + padBottom,
    )
}

/** 桌宠当前可见身体在屏幕上的矩形（供头顶气泡与底部胶囊贴身锚定）。 */
fun petVisibleRect(
    windowX: Int,
    windowY: Int,
    size: PetWindowSize,
    insets: PetContentInsets = PetContentInsets(),
): PetRect {
    val padLeft = (size.width * insets.left.coerceIn(0f, MaxContentInsetRatio)).roundToInt()
    val padTop = (size.height * insets.top.coerceIn(0f, MaxContentInsetRatio)).roundToInt()
    val padRight = (size.width * insets.right.coerceIn(0f, MaxContentInsetRatio)).roundToInt()
    val padBottom = (size.height * insets.bottom.coerceIn(0f, MaxContentInsetRatio)).roundToInt()
    val left = windowX + padLeft
    val top = windowY + padTop
    val right = (windowX + size.width - padRight).coerceAtLeast(left + 1)
    val bottom = (windowY + size.height - padBottom).coerceAtLeast(top + 1)
    return PetRect(left, top, right, bottom)
}

fun peekEdgeIfNear(
    x: Int,
    size: PetWindowSize,
    screenWidth: Int,
    insets: PetContentInsets = PetContentInsets(),
): PetEdge? {
    val padLeft = (size.width * insets.left.coerceIn(0f, MaxContentInsetRatio)).roundToInt()
    val padRight = (size.width * insets.right.coerceIn(0f, MaxContentInsetRatio)).roundToInt()
    val visibleW = (size.width - padLeft - padRight).coerceAtLeast(1)
    val threshold = (visibleW * PeekTriggerFraction).roundToInt()
    val visibleLeft = x + padLeft
    val visibleRight = x + size.width - padRight
    return when {
        visibleLeft <= -threshold -> PetEdge.Left
        visibleRight >= screenWidth + threshold -> PetEdge.Right
        else -> null
    }
}

fun peekWindowX(edge: PetEdge, size: PetWindowSize, screenWidth: Int): Int {
    val hidden = (size.width * PeekHiddenFraction).roundToInt()
    return when (edge) {
        PetEdge.Left -> -hidden
        PetEdge.Right -> screenWidth - size.width + hidden
    }
}

fun unpeekWindowX(edge: PetEdge, size: PetWindowSize, safeArea: PetRect): Int = when (edge) {
    PetEdge.Left -> safeArea.left + DefaultEdgeMarginPx
    PetEdge.Right -> (safeArea.right - size.width - DefaultEdgeMarginPx).coerceAtLeast(safeArea.left)
}

fun stepFlingPhysics(
    x: Float,
    y: Float,
    vx: Float,
    vy: Float,
    dt: Float,
    size: PetWindowSize,
    safeArea: PetRect,
): FlingStep {
    val minX = safeArea.left.toFloat()
    val maxX = (safeArea.right - size.width).coerceAtLeast(safeArea.left).toFloat()
    val minY = safeArea.top.toFloat()
    val maxY = (safeArea.bottom - size.height).coerceAtLeast(safeArea.top).toFloat()

    var nvx = vx * (1f - AirDrag * dt).coerceIn(0f, 1f)
    var nvy = vy + GravityPxPerSec2 * dt
    var nx = x + nvx * dt
    var ny = y + nvy * dt
    var hitEdge: PetEdge? = null

    if (nx < minX) {
        nx = minX
        nvx = abs(nvx) * WallBounce
        hitEdge = PetEdge.Left
    } else if (nx > maxX) {
        nx = maxX
        nvx = -abs(nvx) * WallBounce
        hitEdge = PetEdge.Right
    }

    if (ny < minY) {
        ny = minY
        nvy = abs(nvy) * WallBounce
    } else if (ny >= maxY) {
        ny = maxY
        if (abs(nvy) > FloorBounceMinVy) {
            nvy = -abs(nvy) * FloorBounce
            nvx *= FloorFriction
        } else {
            nvy = 0f
            nvx *= GroundStopDecay
        }
    }

    val onFloor = ny >= maxY - 1f
    val settled = onFloor && abs(nvx) < SettleSpeedPx && abs(nvy) < SettleSpeedPx
    return FlingStep(nx, ny, if (settled) 0f else nvx, if (settled) 0f else nvy, settled, hitEdge)
}

private const val MinPetPx = 48
private const val MaxPetPx = 960
private const val MaxContentInsetRatio = 0.42f
private const val DefaultEdgeMarginPx = 24
private const val PeekTriggerFraction = 0.22f
private const val PeekHiddenFraction = 0.48f
private const val GravityPxPerSec2 = 2800f
private const val AirDrag = 1.6f
private const val WallBounce = 0.52f
private const val FloorBounce = 0.36f
private const val FloorBounceMinVy = 260f
private const val FloorFriction = 0.72f
private const val GroundStopDecay = 0.55f
private const val SettleSpeedPx = 38f
