package com.mine.minechat.core.mediaview

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.layout.ContentScale
import coil3.compose.AsyncImage

@Composable
fun MediaImageThumbnail(
    source: Any?,
    description: String?,
    modifier: Modifier = Modifier,
    isolated: Boolean = false,
    scale: ContentScale = ContentScale.Fit,
    onFailure: () -> Unit = {},
    onPainter: (Painter) -> Unit = {},
) {
    AsyncImage(
        model = rememberMediaImageRequest(source, isolated),
        imageLoader = mediaImageLoader(isolated),
        contentDescription = description,
        contentScale = scale,
        modifier = modifier,
        onSuccess = { onPainter(it.painter) },
        onError = { if (source != null) onFailure() },
    )
}
