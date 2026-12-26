package com.mine.mio.core.designsystem.theme.style

import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.CornerSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.invalidateDraw
import androidx.compose.ui.platform.InspectorInfo
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

private const val SeamExtraMarginPx = 4f
private const val HalfSizeEpsilonPx = 0.01f
private val CornerProbeSmall = Size(100f, 100f)
private val CornerProbeLarge = Size(200f, 200f)
private val CornerProbeDensity = Density(1f)

internal val NinePatchMinBlurRadius = 2.dp

internal fun Shape.supportsNinePatchShadow(): Boolean {
    if (this === RectangleShape) return true
    if (this === CircleShape || this !is RoundedCornerShape) return false
    return !topStart.isHalfPercentOrMore() &&
        !topEnd.isHalfPercentOrMore() &&
        !bottomEnd.isHalfPercentOrMore() &&
        !bottomStart.isHalfPercentOrMore()
}

private fun CornerSize.isHalfPercentOrMore(): Boolean {
    val small = toPx(CornerProbeSmall, CornerProbeDensity)
    val large = toPx(CornerProbeLarge, CornerProbeDensity)
    return large > small + HalfSizeEpsilonPx &&
        large >= CornerProbeLarge.width * 0.5f - HalfSizeEpsilonPx
}

internal fun List<SurfaceShadowLayer>.supportsNinePatchShadow(): Boolean {
    if (isEmpty()) return false
    for (i in indices) {
        val layer = this[i]
        if (layer.color.alpha > 0f && layer.radius < NinePatchMinBlurRadius) {
            return false
        }
    }
    return true
}

internal fun Modifier.ninePatchOuterShadows(
    layers: List<SurfaceShadowLayer>,
    shape: Shape,
    openTop: Boolean,
    openBottom: Boolean,
    seamClipExtend: Dp,
): Modifier = this.then(
    NinePatchShadowElement(
        kind = ShadowPatchKind.Outer,
        layers = layers,
        shape = shape,
        openTop = openTop,
        openBottom = openBottom,
        seamExtend = seamClipExtend,
    ),
)

internal fun Modifier.ninePatchInnerShadows(
    layers: List<SurfaceShadowLayer>,
    shape: Shape,
    openTop: Boolean,
    openBottom: Boolean,
    seamInnerExtend: Dp,
): Modifier = this.then(
    NinePatchShadowElement(
        kind = ShadowPatchKind.Inner,
        layers = layers,
        shape = shape,
        openTop = openTop,
        openBottom = openBottom,
        seamExtend = seamInnerExtend,
    ),
)

private data class NinePatchShadowElement(
    val kind: ShadowPatchKind,
    val layers: List<SurfaceShadowLayer>,
    val shape: Shape,
    val openTop: Boolean,
    val openBottom: Boolean,
    val seamExtend: Dp,
) : ModifierNodeElement<NinePatchShadowNode>() {
    override fun create(): NinePatchShadowNode =
        NinePatchShadowNode(kind, layers, shape, openTop, openBottom, seamExtend)

    override fun update(node: NinePatchShadowNode) {
        val changed = node.kind != kind ||
            node.layers != layers ||
            node.shape != shape ||
            node.openTop != openTop ||
            node.openBottom != openBottom ||
            node.seamExtend != seamExtend
        if (!changed) return
        node.updateParams(kind, layers, shape, openTop, openBottom, seamExtend)
        node.invalidateDraw()
    }

    override fun InspectorInfo.inspectableProperties() {
        name = if (kind == ShadowPatchKind.Outer) "ninePatchOuterShadows" else "ninePatchInnerShadows"
        properties["layerCount"] = layers.size
        properties["openTop"] = openTop
        properties["openBottom"] = openBottom
    }
}

private class NinePatchShadowNode(
    var kind: ShadowPatchKind,
    var layers: List<SurfaceShadowLayer>,
    var shape: Shape,
    var openTop: Boolean,
    var openBottom: Boolean,
    var seamExtend: Dp,
) : Modifier.Node(), DrawModifierNode {
    private var tintFilters: Array<ColorFilter> = buildTintFilters(layers)
    private val cornerRadii = FloatArray(4)
    private var clipPath: Path? = null
    private var fallbackDrawer: NinePatchShadowFallback? = null
    private var clipPathWidth = Float.NaN
    private var clipPathHeight = Float.NaN
    private var clipTl = Float.NaN
    private var clipTr = Float.NaN
    private var clipBr = Float.NaN
    private var clipBl = Float.NaN

    fun updateParams(
        kind: ShadowPatchKind,
        layers: List<SurfaceShadowLayer>,
        shape: Shape,
        openTop: Boolean,
        openBottom: Boolean,
        seamExtend: Dp,
    ) {
        val layersChanged = this.layers != layers
        this.kind = kind
        this.layers = layers
        this.shape = shape
        this.openTop = openTop
        this.openBottom = openBottom
        this.seamExtend = seamExtend
        if (layersChanged) {
            tintFilters = buildTintFilters(layers)
        }
        clipPathWidth = Float.NaN
    }

    override fun ContentDrawScope.draw() {
        if (size.width > 0f && size.height > 0f && layers.isNotEmpty()) {
            resolveClampedCornerRadii(shape, size, layoutDirection, this, cornerRadii)
            when (kind) {
                ShadowPatchKind.Outer -> drawOuterLayers()
                ShadowPatchKind.Inner -> drawInnerLayers()
            }
        }
        // 与 Compose SimpleDropShadowNode / SimpleInnerShadowNode 严格对齐：阴影先绘，正文/子内容后绘。
        drawContent()
    }

    private fun DrawScope.drawOuterLayers() {
        val tl = cornerRadii[0]
        val tr = cornerRadii[1]
        val br = cornerRadii[2]
        val bl = cornerRadii[3]
        if (openTop || openBottom) {
            val clipPad = max(seamExtend.toPx(), maxOuterExtentPx())
            clipRect(
                left = -clipPad,
                top = if (openTop) 0f else -clipPad,
                right = size.width + clipPad,
                bottom = if (openBottom) size.height else size.height + clipPad,
            ) {
                drawOuterShadowList(tl, tr, br, bl)
            }
        } else {
            drawOuterShadowList(tl, tr, br, bl)
        }
    }

    private fun DrawScope.drawOuterShadowList(tl: Float, tr: Float, br: Float, bl: Float) {
        for (i in layers.indices) {
            val layer = layers[i]
            if (layer.color.alpha <= 0f) continue
            val radiusPx = layer.radius.toPx().coerceAtLeast(0f)
            val spreadPx = layer.spread.toPx()
            val offsetX = layer.offsetX.toPx()
            val offsetY = layer.offsetY.toPx()
            val padFull = radiusPx * BlurPadMultiplier + BlurPadExtraPx
            val extendAbove = if (openTop) padFull + abs(offsetY) + SeamExtraMarginPx else 0f
            val extendBelow = if (openBottom) padFull + abs(offsetY) + SeamExtraMarginPx else 0f
            val boxLeft = offsetX - spreadPx
            val boxTop = offsetY - spreadPx - extendAbove
            val boxW = size.width + 2f * spreadPx
            val boxH = size.height + 2f * spreadPx + extendAbove + extendBelow
            if (boxW <= 0f || boxH <= 0f) continue

            val sTl = if (openTop) 0f else adjustSpreadCorner(tl, spreadPx)
            val sTr = if (openTop) 0f else adjustSpreadCorner(tr, spreadPx)
            val sBr = if (openBottom) 0f else adjustSpreadCorner(br, spreadPx)
            val sBl = if (openBottom) 0f else adjustSpreadCorner(bl, spreadPx)
            if (isCompactForNinePatch(boxW, boxH, radiusPx, sTl, sTr, sBr, sBl)) {
                fallback().drawCompactOuter(this, boxLeft, boxTop, boxW, boxH, radiusPx, sTl, sTr, sBr, sBl, layer.color)
                continue
            }
            val baked = NinePatchShadowCache.getOrBake(
                kind = ShadowPatchKind.Outer,
                radiusPx = radiusPx,
                tlPx = sTl,
                trPx = sTr,
                brPx = sBr,
                blPx = sBl,
            )
            drawNinePatchShadow(
                baked = baked,
                boxLeft = boxLeft,
                boxTop = boxTop,
                boxW = boxW,
                boxH = boxH,
                colorFilter = tintFilters[i],
                skipCenter = false,
            )
        }
    }

    private fun DrawScope.drawInnerLayers() {
        val tl = cornerRadii[0]
        val tr = cornerRadii[1]
        val br = cornerRadii[2]
        val bl = cornerRadii[3]
        val innerClip = ensureClipPath(size.width, size.height, tl, tr, br, bl)
        clipPath(innerClip) {
            for (i in layers.indices) {
                val layer = layers[i]
                if (layer.color.alpha <= 0f) continue
                val radiusPx = layer.radius.toPx().coerceAtLeast(0f)
                val spreadPx = layer.spread.toPx()
                val offsetX = layer.offsetX.toPx()
                val offsetY = layer.offsetY.toPx()
                val padFull = radiusPx * BlurPadMultiplier + BlurPadExtraPx
                val maxCorner = max(max(tl, tr), max(br, bl))
                val openExtend = max(seamExtend.toPx(), padFull * 2f + abs(offsetY) + maxCorner + SeamExtraMarginPx)
                val extendAbove = if (openTop) openExtend else 0f
                val extendBelow = if (openBottom) openExtend else 0f
                val boxLeft = offsetX + spreadPx
                val boxTop = offsetY + spreadPx - extendAbove
                val boxW = size.width - 2f * spreadPx
                val boxH = size.height - 2f * spreadPx + extendAbove + extendBelow
                if (boxW <= 0f || boxH <= 0f) {
                    drawRect(layer.color)
                    continue
                }

                val sTl = if (openTop) 0f else (tl - spreadPx).coerceAtLeast(0f)
                val sTr = if (openTop) 0f else (tr - spreadPx).coerceAtLeast(0f)
                val sBr = if (openBottom) 0f else (br - spreadPx).coerceAtLeast(0f)
                val sBl = if (openBottom) 0f else (bl - spreadPx).coerceAtLeast(0f)
                if (isCompactForNinePatch(boxW, boxH, radiusPx, sTl, sTr, sBr, sBl)) {
                    fallback().drawCompactInner(this, boxLeft, boxTop, boxW, boxH, radiusPx, sTl, sTr, sBr, sBl, layer.color)
                    continue
                }
                val baked = NinePatchShadowCache.getOrBake(
                    kind = ShadowPatchKind.Inner,
                    radiusPx = radiusPx,
                    tlPx = sTl,
                    trPx = sTr,
                    brPx = sBr,
                    blPx = sBl,
                )
                val invScale = 1f / baked.scale
                val padPx = baked.padScaled * invScale
                val dstL = (boxLeft - padPx).roundToInt()
                val dstT = (boxTop - padPx).roundToInt()
                val dstR = (boxLeft + boxW + padPx).roundToInt()
                val dstB = (boxTop + boxH + padPx).roundToInt()
                drawInnerSolidMargins(layer.color, dstL, dstT, dstR, dstB)
                drawNinePatchShadow(
                    baked = baked,
                    boxLeft = boxLeft,
                    boxTop = boxTop,
                    boxW = boxW,
                    boxH = boxH,
                    colorFilter = tintFilters[i],
                    skipCenter = true,
                )
            }
        }
    }

    private fun DrawScope.drawInnerSolidMargins(
        color: Color,
        dstL: Int,
        dstT: Int,
        dstR: Int,
        dstB: Int,
    ) {
        val w = size.width
        val h = size.height
        if (dstL > 0) {
            drawRect(color = color, topLeft = Offset.Zero, size = Size(min(w, dstL.toFloat()), h))
        }
        if (dstR < w) {
            val left = max(0f, dstR.toFloat())
            drawRect(color = color, topLeft = Offset(left, 0f), size = Size(w - left, h))
        }
        val midL = max(0f, dstL.toFloat())
        val midR = min(w, dstR.toFloat())
        if (midR > midL) {
            if (dstT > 0) {
                drawRect(color = color, topLeft = Offset(midL, 0f), size = Size(midR - midL, min(h, dstT.toFloat())))
            }
            if (dstB < h) {
                val top = max(0f, dstB.toFloat())
                drawRect(color = color, topLeft = Offset(midL, top), size = Size(midR - midL, h - top))
            }
        }
    }

    private fun DrawScope.maxOuterExtentPx(): Float {
        var maxExtent = 0f
        for (layer in layers) {
            val extent = layer.radius.toPx() * BlurPadMultiplier +
                BlurPadExtraPx +
                abs(layer.spread.toPx()) +
                max(abs(layer.offsetX.toPx()), abs(layer.offsetY.toPx())) +
                SeamExtraMarginPx
            if (extent > maxExtent) maxExtent = extent
        }
        return maxExtent
    }

    private fun fallback(): NinePatchShadowFallback =
        fallbackDrawer ?: NinePatchShadowFallback().also { fallbackDrawer = it }

    private fun ensureClipPath(w: Float, h: Float, tl: Float, tr: Float, br: Float, bl: Float): Path {
        val existing = clipPath
        if (existing != null && clipPathWidth == w && clipPathHeight == h &&
            clipTl == tl && clipTr == tr && clipBr == br && clipBl == bl
        ) {
            return existing
        }
        val path = existing ?: Path().also { clipPath = it }
        path.reset()
        path.addRoundRect(
            RoundRect(
                left = 0f, top = 0f, right = w, bottom = h,
                topLeftCornerRadius = CornerRadius(tl, tl),
                topRightCornerRadius = CornerRadius(tr, tr),
                bottomRightCornerRadius = CornerRadius(br, br),
                bottomLeftCornerRadius = CornerRadius(bl, bl),
            ),
        )
        clipPathWidth = w; clipPathHeight = h
        clipTl = tl; clipTr = tr; clipBr = br; clipBl = bl
        return path
    }
}

private fun buildTintFilters(layers: List<SurfaceShadowLayer>): Array<ColorFilter> =
    Array(layers.size) { idx -> ColorFilter.tint(layers[idx].color) }

private fun adjustSpreadCorner(radiusPx: Float, spreadPx: Float): Float =
    if (radiusPx > 0f) (radiusPx + spreadPx).coerceAtLeast(0f) else 0f
