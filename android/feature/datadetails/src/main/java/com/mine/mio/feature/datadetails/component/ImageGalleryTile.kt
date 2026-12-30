package com.mine.mio.feature.datadetails.component

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CornerBasedShape
import androidx.compose.material3.Icon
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.component.MioCheckbox
import com.mine.mio.core.designsystem.component.ShimmerBox
import com.mine.mio.core.designsystem.icon.LocalMioIconPack
import com.mine.mio.core.designsystem.icon.MioIconKey
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.extendColors
import com.mine.mio.core.designsystem.theme.styleColors
import com.mine.mio.core.designsystem.theme.textColors
import com.mine.mio.core.designsystem.theme.style.LocalMioStyleKit
import com.mine.mio.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.mio.core.designsystem.theme.style.SurfaceSlot
import com.mine.mio.core.designsystem.theme.style.mioShapes
import com.mine.mio.core.designsystem.theme.style.mioSpring
import com.mine.mio.core.designsystem.theme.style.surface
import com.mine.mio.core.domain.repository.MediaImageEntry

import com.mine.mio.core.domain.repository.MediaRepository
import com.mine.mio.core.mediaview.MediaImageThumbnail
import com.mine.mio.core.mediaview.rememberMediaImage
import com.mine.mio.feature.datadetails.R
import com.mine.mio.feature.datadetails.GalleryImagePreviewSnapshot
import java.text.DateFormat
import java.util.Date

@Composable
internal fun galleryImageTileShape(): CornerBasedShape =
    MaterialTheme.mioShapes.shapeFor(MaterialTheme.mioShapes.mediumCorner)

private val MinTileAspect = 0.65f
private val MaxTileAspect = 1.85f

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
    val aspect by animateFloatAsState(
        targetValue = (size?.aspectRatio ?: 1f).coerceIn(MinTileAspect, MaxTileAspect),
        animationSpec = mioSpring(),
        label = "galleryTileAspect",
    )
    val title = info?.title ?: stringResource(R.string.datadetails_image)
    val shapes = LocalMioStyleKit.current.shapes
    val cardShape = shapes.shapeFor(shapes.mediumCorner)
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .surface(LocalSurfaceEngine.current.surface(SurfaceSlot.Card), cardShape),
    ) {
        Box(
            Modifier
                .fillMaxWidth()
                .aspectRatio(aspect)
                .clip(cardShape)
                .combinedClickable(
                    onClick = { onOpen(GalleryImagePreviewSnapshot(reference, image, size, thumbnail)) },
                    onLongClick = onLongPress,
                )
                .then(if (selected == null) Modifier else Modifier.semantics { this.selected = selected }),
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
                    scale = ContentScale.Crop,
                    onFailure = { thumbnailFailed = true },
                    onPainter = { thumbnail = it },
                )
            }
            val loadedPainter = thumbnail
            val hasImageScrim = loadedPainter != null && !failed && !image.deleted
            if (hasImageScrim) {
                // 单层轻量暗角渐隐蒙层（替代每张图块叠加 CompositingStrategy.Offscreen + RenderEffect.blur，
                // 杜绝瀑布流滚动时同时创建数十个离屏模糊层导致的掉帧）
                val scrimColor = MaterialTheme.styleColors.colorScheme.scrim
                Box(
                    modifier = Modifier
                        .matchParentSize()
                        .background(
                            Brush.verticalGradient(
                                0.40f to Color.Transparent,
                                0.72f to scrimColor.copy(alpha = 0.50f),
                                1.0f to scrimColor.copy(alpha = 0.82f),
                            ),
                        ),
                )
            }
            if (failed || image.deleted) {
                val description = if (failed) stringResource(R.string.image_gallery_image_load_failed) else null
                Icon(
                    LocalMioIconPack.current.resolve(MioIconKey.AttachImage),
                    description,
                    Modifier.size(Dimens.iconMedium),
                )
            }
            if (selected != null) {
                MioCheckbox(
                    checked = selected,
                    onCheckedChange = null,
                    modifier = Modifier.align(Alignment.TopEnd).padding(Dimens.spacingM),
                )
            }
            val titleColor = if (hasImageScrim) MaterialTheme.extendColors.onScrim else MaterialTheme.textColors.primary
            val dateColor = if (hasImageScrim) {
                MaterialTheme.extendColors.onScrim.copy(alpha = 0.78f)
            } else {
                MaterialTheme.textColors.secondary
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
                    color = titleColor,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                (info?.time ?: entry.time)?.let { time ->
                    val date = remember(time) { DateFormat.getDateInstance(DateFormat.SHORT).format(Date(time)) }
                    Text(
                        text = date,
                        style = MaterialTheme.typography.bodySmall,
                        color = dateColor,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}
