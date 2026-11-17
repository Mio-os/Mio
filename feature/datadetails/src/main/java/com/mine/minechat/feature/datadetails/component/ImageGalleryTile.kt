package com.mine.minechat.feature.datadetails.component

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import com.mine.minechat.core.designsystem.icon.AppIcons
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.domain.repository.MediaImageEntry

import com.mine.minechat.core.domain.repository.MediaRepository
import com.mine.minechat.core.mediaview.MediaImageThumbnail
import com.mine.minechat.core.mediaview.rememberMediaImage
import com.mine.minechat.feature.datadetails.R
import com.mine.minechat.feature.datadetails.GalleryImagePreviewSnapshot
import java.text.DateFormat
import java.util.Date

@Composable
internal fun ImageGalleryTile(
    entry: MediaImageEntry,
    repository: MediaRepository,
    imageModifier: Modifier,
    selected: Boolean? = null,
    onOpen: (GalleryImagePreviewSnapshot) -> Unit,
) {
    val reference = entry.reference
    val image = rememberMediaImage(repository, reference)
    val info = image.info
    var thumbnail by remember(image.source) { mutableStateOf<Painter?>(null) }
    // 图库路由在全屏预览期间会离开组合。返回时按上次比例直接布局。
    var savedAspectRatio by rememberSaveable(reference) { mutableStateOf<Float?>(null) }
    val metadataRatio = info?.aspectRatio?.takeIf { it.isFinite() && it > 0f }
    val imageRatio = savedAspectRatio ?: metadataRatio
    SideEffect {
        if (savedAspectRatio == null && metadataRatio != null) savedAspectRatio = metadataRatio
    }
    val aspect by animateFloatAsState(imageRatio ?: 1f)
    val title = info?.title ?: stringResource(R.string.datadetails_image)
    Card(
        onClick = { onOpen(GalleryImagePreviewSnapshot(reference, image, imageRatio, thumbnail)) },
        modifier = Modifier.fillMaxWidth().then(
            if (selected == null) Modifier else Modifier.semantics { this.selected = selected },
        ),
    ) {
        Box(
            Modifier.fillMaxWidth().aspectRatio(aspect)
                .background(MaterialTheme.colorScheme.surfaceContainerHigh),
            contentAlignment = Alignment.Center,
        ) {
            if (image.source == null) Icon(AppIcons.Composer_Image, null, Modifier.size(Dimens.iconMedium))
            else MediaImageThumbnail(
                image.source, title, Modifier.matchParentSize().then(imageModifier),
                isolated = image.info?.hasCloudObject == true,
                onRatio = { savedAspectRatio = it },
                onPainter = { thumbnail = it },
            )
            if (selected != null) {
                Checkbox(selected, onCheckedChange = null,
                    modifier = Modifier.align(Alignment.TopEnd).padding(Dimens.spacingM))
            }
        }
        Column(Modifier.padding(Dimens.spacingM)) {
            Text(title, style = MaterialTheme.typography.titleSmall,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
            (info?.time ?: entry.time)?.let { time ->
                val date = remember(time) { DateFormat.getDateInstance(DateFormat.SHORT).format(Date(time)) }
                Text(date, style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}
