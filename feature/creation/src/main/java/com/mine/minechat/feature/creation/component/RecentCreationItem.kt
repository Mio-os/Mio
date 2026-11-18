package com.mine.minechat.feature.creation.component

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.domain.repository.MediaImageEntry
import com.mine.minechat.core.domain.repository.MediaRepository
import com.mine.minechat.core.mediaview.MediaImageThumbnail
import com.mine.minechat.core.mediaview.rememberMediaImage
import com.mine.minechat.feature.creation.R

private const val thumbnailAspect = 2f

@Composable
internal fun RecentCreationItem(entry: MediaImageEntry, media: MediaRepository, onOpen: () -> Unit) {
    val image = rememberMediaImage(media, entry.reference)
    var decodeFailed by remember(image.source) { mutableStateOf(false) }
    Column(
        Modifier.clip(MaterialTheme.shapes.medium).clickable(onClick = onOpen),
        verticalArrangement = Arrangement.spacedBy(Dimens.spacingXs),
    ) {
        Box(
            Modifier.fillMaxWidth().aspectRatio(thumbnailAspect).clip(MaterialTheme.shapes.medium)
                .background(MaterialTheme.colorScheme.surfaceContainerHigh),
            contentAlignment = Alignment.Center,
        ) {
            if (image.failed || image.deleted || decodeFailed) {
                Text(stringResource(R.string.creation_thumbnail_unavailable), style = MaterialTheme.typography.labelSmall)
            } else if (image.source != null) {
                MediaImageThumbnail(source = image.source, description = null, modifier = Modifier.fillMaxSize(),
                    isolated = image.info?.hasCloudObject == true, scale = ContentScale.Crop, onFailure = { decodeFailed = true })
            }
        }
        Text(requireNotNull(entry.creation).prompt, style = MaterialTheme.typography.titleSmall,
            maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}
