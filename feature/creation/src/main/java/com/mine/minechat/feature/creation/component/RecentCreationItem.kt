package com.mine.minechat.feature.creation.component

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.mine.minechat.core.domain.repository.MediaImageEntry
import com.mine.minechat.core.domain.repository.MediaImageSize
import com.mine.minechat.core.domain.repository.MediaRepository
import com.mine.minechat.core.mediaview.MediaImageThumbnail
import com.mine.minechat.core.mediaview.rememberMediaImage
import com.mine.minechat.feature.creation.R

private const val minWorkAspect = 0.62f
private const val maxWorkAspect = 1.65f
private const val fallbackWorkAspect = 1f
private val workCardCorner = 18.dp
private val badgeInset = 8.dp
private val badgePadH = 8.dp
private val badgePadV = 3.dp
private val scrimPadH = 10.dp
private val scrimPadTop = 24.dp
private val scrimPadBottom = 9.dp
private const val badgeBgAlpha = 0.56f
private const val scrimEndAlpha = 0.78f

@Composable
internal fun RecentCreationItem(
    entry: MediaImageEntry,
    media: MediaRepository,
    sourceBadge: String,
    onOpen: () -> Unit,
) {
    val image = rememberMediaImage(media, entry.reference)
    var decodeFailed by remember(image.source) { mutableStateOf(false) }
    val aspect = remember(entry.size) { resolveAspect(entry.size) }
    val shape = RoundedCornerShape(workCardCorner)
    Surface(
        shape = shape,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(aspect)
                .clickable(onClick = onOpen),
            contentAlignment = Alignment.Center,
        ) {
            if (image.failed || image.deleted || decodeFailed) {
                Text(
                    text = stringResource(R.string.creation_thumbnail_unavailable),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else if (image.source != null) {
                MediaImageThumbnail(
                    source = image.source,
                    description = null,
                    modifier = Modifier.fillMaxSize(),
                    isolated = image.info?.hasCloudObject == true,
                    scale = ContentScale.Crop,
                    onFailure = { decodeFailed = true },
                )
            }
            WorkOverlay(sourceBadge = sourceBadge, prompt = requireNotNull(entry.creation).prompt)
        }
    }
}

@Composable
private fun BoxScope.WorkOverlay(sourceBadge: String, prompt: String) {
    Box(
        modifier = Modifier
            .align(Alignment.TopStart)
            .padding(badgeInset)
            .background(Color.Black.copy(alpha = badgeBgAlpha), CircleShape)
            .padding(horizontal = badgePadH, vertical = badgePadV),
    ) {
        Text(
            text = sourceBadge,
            style = MaterialTheme.typography.labelSmall,
            color = Color.White,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
    Box(
        modifier = Modifier
            .align(Alignment.BottomCenter)
            .fillMaxWidth()
            .background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = scrimEndAlpha))))
            .padding(start = scrimPadH, end = scrimPadH, top = scrimPadTop, bottom = scrimPadBottom),
    ) {
        Text(
            text = prompt,
            style = MaterialTheme.typography.bodySmall,
            color = Color.White,
            fontWeight = FontWeight.Medium,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

private fun resolveAspect(size: MediaImageSize?): Float {
    if (size == null || size.width <= 0 || size.height <= 0) return fallbackWorkAspect
    return (size.width.toFloat() / size.height.toFloat()).coerceIn(minWorkAspect, maxWorkAspect)
}
