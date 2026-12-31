package com.mine.mio.core.contentui.render

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import coil3.size.Size
import com.mine.mio.core.contentui.document.DocumentBlock
import java.security.MessageDigest
import kotlin.math.roundToInt

private val SvgBlockVerticalPadding = 4.dp
private val SvgDefaultHeight = 160.dp
private val SvgMaxHeight = 420.dp

// 原生内联 <svg> 矢量块：复用全局 Coil SingletonImageLoader（已内置 SvgDecoder），
// 经纯测量期 Modifier.layout 计算等比约束尺寸（零 BoxWithConstraints 子组合、零 WebView 开销）。
@Composable
internal fun MarkdownSvgBlock(
    block: DocumentBlock.SvgBlock,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val svgBytes = remember(block.svgXml) { block.svgXml.toByteArray(Charsets.UTF_8) }
    val cacheKey = remember(block.svgXml) { "inline-svg:${svgHash(block.svgXml)}" }
    val request = remember(context, svgBytes, cacheKey) {
        ImageRequest.Builder(context)
            .data(svgBytes)
            .memoryCacheKey(cacheKey)
            .size(Size.ORIGINAL)
            .build()
    }
    AsyncImage(
        model = request,
        contentDescription = "SVG",
        contentScale = ContentScale.Fit,
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = SvgBlockVerticalPadding)
            .layout { measurable, constraints ->
                val maxW = if (constraints.hasBoundedWidth) constraints.maxWidth.coerceAtLeast(1) else SvgDefaultHeight.roundToPx()
                val maxH = SvgMaxHeight.roundToPx()
                val rawW = if (block.widthDp > 0f) block.widthDp.dp.toPx() else 0f
                val rawH = if (block.heightDp > 0f) block.heightDp.dp.toPx() else 0f
                val (targetW, targetH) = when {
                    rawW > 0f && rawH > 0f -> {
                        val scale = minOf(1f, maxW / rawW, maxH / rawH)
                        (rawW * scale).roundToInt().coerceAtLeast(1) to (rawH * scale).roundToInt().coerceAtLeast(1)
                    }
                    rawW > 0f -> minOf(maxW, rawW.roundToInt()).coerceAtLeast(1) to SvgDefaultHeight.roundToPx()
                    rawH > 0f -> maxW to minOf(maxH, rawH.roundToInt()).coerceAtLeast(1)
                    else -> maxW to (maxW * 9f / 16f).roundToInt().coerceIn(1, maxH)
                }
                val placeable = measurable.measure(Constraints.fixed(targetW, targetH))
                val layoutW = if (constraints.hasBoundedWidth) constraints.maxWidth else targetW
                layout(layoutW, targetH) {
                    placeable.placeRelative(((layoutW - targetW) / 2).coerceAtLeast(0), 0)
                }
            },
    )
}

private fun svgHash(xml: String): String {
    val digest = MessageDigest.getInstance("SHA-256").digest(xml.toByteArray(Charsets.UTF_8))
    return digest.take(12).joinToString("") { "%02x".format(it) }
}
