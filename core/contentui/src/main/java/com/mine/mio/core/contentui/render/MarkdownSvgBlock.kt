package com.mine.mio.core.contentui.render

import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import coil3.size.Size
import com.mine.mio.core.contentui.document.DocumentBlock
import java.security.MessageDigest

private val SvgBlockVerticalPadding = 4.dp
private val SvgDefaultHeight = 160.dp
private val SvgMaxHeight = 420.dp

// 原生内联 <svg> 矢量块：直接复用全局共享 Coil SingletonImageLoader（已内置 SvgDecoder），
// 零 WebView 开销、跨回收命中共享内存缓存，按声明宽高/viewBox 保自然比例且不超气泡宽。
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
    BoxWithConstraints(
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = SvgBlockVerticalPadding),
        contentAlignment = Alignment.Center,
    ) {
        val targetModifier = when {
            block.widthDp > 0f && block.heightDp > 0f -> {
                val maxW = maxWidth.value.coerceAtLeast(1f)
                val scale = minOf(1f, maxW / block.widthDp, SvgMaxHeight.value / block.heightDp)
                Modifier
                    .width((block.widthDp * scale).dp)
                    .height((block.heightDp * scale).dp)
            }
            block.widthDp > 0f -> {
                Modifier
                    .width(minOf(maxWidth.value, block.widthDp).dp)
                    .height(SvgDefaultHeight)
            }
            block.heightDp > 0f -> {
                Modifier
                    .fillMaxWidth()
                    .height(minOf(SvgMaxHeight.value, block.heightDp).dp)
            }
            else -> {
                Modifier
                    .fillMaxWidth()
                    .aspectRatio(16f / 9f)
            }
        }
        AsyncImage(
            model = request,
            contentDescription = "SVG",
            contentScale = ContentScale.Fit,
            modifier = targetModifier,
        )
    }
}

private fun svgHash(xml: String): String {
    val digest = MessageDigest.getInstance("SHA-256").digest(xml.toByteArray(Charsets.UTF_8))
    return digest.take(12).joinToString("") { "%02x".format(it) }
}
