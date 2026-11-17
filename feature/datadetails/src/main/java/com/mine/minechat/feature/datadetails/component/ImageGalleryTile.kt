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
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import com.mine.minechat.core.designsystem.icon.AppIcons
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.domain.repository.MediaImageEntry
import com.mine.minechat.core.domain.repository.MediaReferencePrefix
import com.mine.minechat.core.domain.repository.MediaRepository
import com.mine.minechat.core.mediaview.MediaImageThumbnail
import com.mine.minechat.core.mediaview.formatImageTime
import com.mine.minechat.core.mediaview.rememberLinkValidity
import com.mine.minechat.core.mediaview.rememberMediaImage
import com.mine.minechat.feature.datadetails.R

@Composable
internal fun ImageGalleryTile(entry: MediaImageEntry, repository: MediaRepository, onOpen: () -> Unit) {
    val reference = entry.reference
    val image by rememberMediaImage(repository, reference)
    val link by remember(repository, reference) { repository.imageLink(reference) }.collectAsState(null)
    val valid = rememberLinkValidity(link)
    val info = image.info
    var decodedRatio by remember(reference) { mutableFloatStateOf(0f) }
    val aspect by animateFloatAsState(decodedRatio.takeIf { it > 0 } ?: info?.aspectRatio ?: 1f)
    val title = info?.title ?: stringResource(R.string.datadetails_image)
    Card(onClick = onOpen, modifier = Modifier.fillMaxWidth()) {
        Box(
            Modifier.fillMaxWidth().aspectRatio(aspect)
                .background(MaterialTheme.colorScheme.surfaceContainerHigh),
            contentAlignment = Alignment.Center,
        ) {
            if (image.source == null) Icon(AppIcons.Composer_Image, null, Modifier.size(Dimens.iconMedium))
            else MediaImageThumbnail(
                image.source, title, Modifier.matchParentSize(),
                isolated = reference.startsWith(MediaReferencePrefix),
                onRatio = { decodedRatio = it },
            )
        }
        Column(Modifier.padding(Dimens.spacingM)) {
            Text(info?.description ?: title, style = MaterialTheme.typography.titleSmall,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
            (info?.time ?: entry.time)?.let { TileCaption(formatImageTime(it)) }
            info?.sha256?.let { TileCaption("SHA-256 ${it.take(12)}…") }
            val status = when {
                link != null && !valid -> R.string.image_gallery_link_expired
                link != null || info?.sourceUrl != null -> R.string.image_gallery_link_present
                info?.hasCloudObject == true -> R.string.image_gallery_cloud
                else -> R.string.image_gallery_link_none
            }
            TileCaption(stringResource(status))
        }
    }
}

@Composable
private fun TileCaption(text: String) {
    Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        maxLines = 1, overflow = TextOverflow.Ellipsis)
}
