package com.mine.mio.feature.datadetails.component

import android.os.Build
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CornerBasedShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.shape.ZeroCornerSize
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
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
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.component.ShimmerBox
import com.mine.mio.core.designsystem.icon.AppIcons
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.domain.repository.MediaImageEntry

import com.mine.mio.core.domain.repository.MediaRepository
import com.mine.mio.core.mediaview.MediaImageThumbnail
import com.mine.mio.core.mediaview.rememberMediaImage
import com.mine.mio.feature.datadetails.R
import com.mine.mio.feature.datadetails.GalleryImagePreviewSnapshot
import java.text.DateFormat
import java.util.Date

@Composable
internal fun galleryImageTileTopShape(): CornerBasedShape {
    val card = CardDefaults.shape as? CornerBasedShape ?: MaterialTheme.shapes.medium
    return remember(card) {
        RoundedCornerShape(
            topStart = card.topStart,
            topEnd = card.topEnd,
            bottomEnd = ZeroCornerSize,
            bottomStart = ZeroCornerSize,
        )
    }
}

private val MinTileAspect = 0.65f
private val MaxTileAspect = 1.85f
private val BottomBlurRadius = 14.dp

@Composable
internal fun ImageGalleryTile(
    entry: MediaImageEntry,
    repository: MediaRepository,
    imageModifier: Modifier,
    titleModifier: Modifier,
    selected: Boolean? = null,
    onLongPress: () -> Unit = {},
    onOpen: (GalleryImagePreviewSnapshot) -> Unit,
) {
    val reference = entry.reference
    val image = rememberMediaImage(repository, reference)
    val info = image.info
    var thumbnail by remember(image.source) { mutableStateOf<Painter?>(null) }
    var thumbnailFailed by remember(image.source) { mutableStateOf(false) }
    val failed = image.failed || thumbnailFailed
    val size = entry.size ?: info?.size
    val aspect by animateFloatAsState((size?.aspectRatio ?: 1f).coerceIn(MinTileAspect, MaxTileAspect))
    val title = info?.title ?: stringResource(R.string.datadetails_image)
    val cardShape = CardDefaults.shape
    Surface(
        shape = cardShape,
        color = MaterialTheme.colorScheme.surfaceContainerHighest,
        modifier = Modifier
            .fillMaxWidth()
            .clip(cardShape)
            .combinedClickable(
                onClick = { onOpen(GalleryImagePreviewSnapshot(reference, image, size, thumbnail)) },
                onLongClick = onLongPress,
            )
            .then(if (selected == null) Modifier else Modifier.semantics { this.selected = selected }),
    ) {
        Box(
            Modifier.fillMaxWidth().aspectRatio(aspect)
                .background(MaterialTheme.colorScheme.surfaceContainerHigh),
            contentAlignment = Alignment.Center,
        ) {
            if (thumbnail == null && !failed && !image.deleted) {
                val loading = stringResource(R.string.image_gallery_image_loading)
                ShimmerBox(
                    modifier = Modifier.matchParentSize().semantics { stateDescription = loading },
                    shape = RectangleShape,
                )
            }
            if (image.source != null && !failed) {
                MediaImageThumbnail(
                    image.source, title, Modifier.matchParentSize().then(imageModifier),
                    isolated = image.info?.hasCloudObject == true,
                    onFailure = { thumbnailFailed = true },
                    onPainter = { thumbnail = it },
                )
            }
            val loadedPainter = thumbnail
            if (loadedPainter != null && !failed && !image.deleted) {
                // 底部渐进模糊（Android 12+）+ 暗角渐隐蒙层，复用已解码 Painter 零重复解码
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    Image(
                        painter = loadedPainter,
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .matchParentSize()
                            .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
                            .drawWithContent {
                                drawContent()
                                drawRect(
                                    brush = Brush.verticalGradient(
                                        0.45f to Color.Transparent,
                                        0.78f to Color.Black,
                                        1.0f to Color.Black,
                                    ),
                                    blendMode = BlendMode.DstIn,
                                )
                            }
                            .blur(BottomBlurRadius),
                    )
                }
                Box(
                    modifier = Modifier
                        .matchParentSize()
                        .background(
                            Brush.verticalGradient(
                                0.42f to Color.Transparent,
                                0.75f to Color.Black.copy(alpha = 0.45f),
                                1.0f to Color.Black.copy(alpha = 0.78f),
                            ),
                        ),
                )
            }
            if (failed || image.deleted) {
                val description = if (failed) stringResource(R.string.image_gallery_image_load_failed) else null
                Icon(AppIcons.Composer_Image, description, Modifier.size(Dimens.iconMedium))
            }
            if (selected != null) {
                Checkbox(selected, onCheckedChange = null,
                    modifier = Modifier.align(Alignment.TopEnd).padding(Dimens.spacingM))
            }
            Column(
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .fillMaxWidth()
                    .padding(horizontal = Dimens.spacingM, vertical = Dimens.spacingS),
            ) {
                Text(
                    text = title,
                    modifier = titleModifier,
                    style = MaterialTheme.typography.titleSmall,
                    color = Color.White,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                (info?.time ?: entry.time)?.let { time ->
                    val date = remember(time) { DateFormat.getDateInstance(DateFormat.SHORT).format(Date(time)) }
                    Text(
                        text = date,
                        style = MaterialTheme.typography.bodySmall,
                        color = Color.White.copy(alpha = 0.78f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}
