package com.mine.mio.feature.chat.attachments

import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

// 全局统一的聊天图片缩略图规格（输入框草稿图 & 消息附件缩略图共用）：
// 最高 96dp、最宽 160dp；正常比例按原图动态等比缩放，极端长宽比保底 56dp 后由 ContentScale.Crop 居中裁剪。
internal val AttachmentThumbnailMaxHeight = 96.dp
internal val AttachmentThumbnailMaxWidth = 160.dp
internal val AttachmentThumbnailMinWidth = 56.dp
internal val AttachmentThumbnailMinHeight = 56.dp
internal val AttachmentThumbnailCorner = 12.dp

internal fun resolveAttachmentThumbnailSize(
    aspectRatio: Float,
    maxWidthPx: Float,
    maxHeightPx: Float,
    minWidthPx: Float,
    minHeightPx: Float,
): IntSize {
    val safeAspect = aspectRatio.takeIf { it.isFinite() && it > 0f } ?: 1f
    val capW = maxWidthPx.coerceAtLeast(1f)
    val capH = maxHeightPx.coerceAtLeast(1f)
    val floorW = minOf(minWidthPx, capW, capH)
    val floorH = minOf(minHeightPx, capH, capW)

    val fitW: Float
    val fitH: Float
    if (capH * safeAspect <= capW) {
        fitH = capH
        fitW = capH * safeAspect
    } else {
        fitW = capW
        fitH = capW / safeAspect
    }

    val width = fitW.coerceIn(floorW, capW).roundToInt().coerceAtLeast(1)
    val height = fitH.coerceIn(floorH, capH).roundToInt().coerceAtLeast(1)
    return IntSize(width, height)
}

internal fun Modifier.attachmentThumbnailSize(
    maxWidthFraction: Float = 1f,
    aspect: () -> Float,
): Modifier = layout { measurable, constraints ->
    val maxW = if (constraints.hasBoundedWidth) {
        minOf(AttachmentThumbnailMaxWidth.toPx(), constraints.maxWidth * maxWidthFraction)
    } else {
        AttachmentThumbnailMaxWidth.toPx()
    }
    val maxH = if (constraints.hasBoundedHeight) {
        minOf(AttachmentThumbnailMaxHeight.toPx(), constraints.maxHeight.toFloat())
    } else {
        AttachmentThumbnailMaxHeight.toPx()
    }
    val resolved = resolveAttachmentThumbnailSize(
        aspectRatio = aspect(),
        maxWidthPx = maxW,
        maxHeightPx = maxH,
        minWidthPx = AttachmentThumbnailMinWidth.toPx(),
        minHeightPx = AttachmentThumbnailMinHeight.toPx(),
    )
    val width = resolved.width.coerceIn(constraints.minWidth, constraints.maxWidth)
    val height = resolved.height.coerceIn(constraints.minHeight, constraints.maxHeight)
    val placeable = measurable.measure(Constraints.fixed(width, height))
    layout(width, height) { placeable.placeRelative(0, 0) }
}
