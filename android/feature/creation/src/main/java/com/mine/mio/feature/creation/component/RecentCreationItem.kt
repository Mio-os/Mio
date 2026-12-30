package com.mine.mio.feature.creation.component

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.theme.extendColors
import com.mine.mio.core.designsystem.theme.style.mioShapes
import com.mine.mio.core.designsystem.theme.style.LocalMioStyleKit
import com.mine.mio.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.mio.core.designsystem.theme.style.SurfaceSlot
import com.mine.mio.core.designsystem.theme.style.mediaScrimSurface
import com.mine.mio.core.designsystem.theme.style.surface
import com.mine.mio.core.designsystem.theme.styleColors
import com.mine.mio.core.domain.repository.MediaImageEntry
import com.mine.mio.core.domain.repository.MediaImageSize
import com.mine.mio.core.domain.repository.MediaRepository
import com.mine.mio.core.mediaview.MediaImageThumbnail
import com.mine.mio.core.mediaview.rememberMediaImage
import com.mine.mio.feature.creation.R

private const val minWorkAspect = 0.62f
private const val maxWorkAspect = 1.65f
private const val fallbackWorkAspect = 1f
internal val creationWorkCardCorner = 18.dp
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
    val shape = MaterialTheme.mioShapes.shapeFor(creationWorkCardCorner)
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .surface(LocalSurfaceEngine.current.surface(SurfaceSlot.Card, null), shape)
            .clip(shape),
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
                    color = MaterialTheme.styleColors.colorScheme.onSurfaceVariant,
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
            WorkOverlay(sourceBadge = sourceBadge, prompt = entry.creation?.prompt.orEmpty())
        }
    }
}

@Composable
internal fun BoxScope.WorkOverlay(
    sourceBadge: String,
    prompt: String,
    trailingBadge: String? = null,
) {
    val scrim = MaterialTheme.styleColors.colorScheme.scrim
    val onScrim = MaterialTheme.extendColors.onScrim
    val pillShape = LocalMioStyleKit.current.tokens.shapes.pill
    val badgeSurface = mediaScrimSurface(scrim.copy(alpha = badgeBgAlpha))
    Box(
        modifier = Modifier
            .align(Alignment.TopStart)
            .padding(badgeInset)
            .surface(badgeSurface, pillShape)
            .padding(horizontal = badgePadH, vertical = badgePadV),
    ) {
        Text(
            text = sourceBadge,
            style = MaterialTheme.typography.labelSmall,
            color = onScrim,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
    if (!trailingBadge.isNullOrBlank()) {
        Box(
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(badgeInset)
                .surface(badgeSurface, pillShape)
                .padding(horizontal = badgePadH, vertical = badgePadV),
        ) {
            Text(
                text = trailingBadge,
                style = MaterialTheme.typography.labelSmall,
                color = onScrim,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
            )
        }
    }
    if (prompt.isNotBlank()) {
        val scrimGradient = Brush.verticalGradient(listOf(Color.Transparent, scrim.copy(alpha = scrimEndAlpha)))
        Box(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .drawBehind { drawRect(scrimGradient) }
                .padding(start = scrimPadH, end = scrimPadH, top = scrimPadTop, bottom = scrimPadBottom),
        ) {
            Text(
                text = prompt,
                style = MaterialTheme.typography.bodySmall,
                color = onScrim,
                fontWeight = FontWeight.Medium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

internal fun resolveCreationAspect(width: Int, height: Int, fallback: Float = fallbackWorkAspect): Float {
    if (width <= 0 || height <= 0) return fallback
    return (width.toFloat() / height.toFloat()).coerceIn(minWorkAspect, maxWorkAspect)
}

private fun resolveAspect(size: MediaImageSize?): Float =
    resolveCreationAspect(size?.width ?: 0, size?.height ?: 0, fallbackWorkAspect)
