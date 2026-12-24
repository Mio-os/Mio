package com.mine.mio.feature.chat.message.parts

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.mine.mio.core.domain.repository.MediaImageSize
import com.mine.mio.core.domain.repository.MediaRepository
import com.mine.mio.core.mediaview.MediaImageThumbnail
import com.mine.mio.core.mediaview.rememberMediaImage
import com.mine.mio.feature.chat.LocalChatRuntimeDeps
import com.mine.mio.feature.chat.R
import com.mine.mio.feature.chat.attachments.AttachmentThumbnailCorner
import com.mine.mio.feature.chat.message.parts.richtext.ImagePreviewDialog
import org.koin.compose.koinInject

private const val CloudImageWidthFraction = 0.72f
private val CloudImageCorner = 16.dp

@Composable
internal fun CloudImageAttachment(
    reference: String,
    modifier: Modifier,
    userAttachment: Boolean,
    savedSize: MediaImageSize?,
    media: MediaRepository = LocalChatRuntimeDeps.current.media
        ?: koinInject<com.mine.mio.core.domain.api.MioApi>().media.library,
) {
    var revision by remember(reference) { mutableIntStateOf(0) }
    var preview by remember(reference) { mutableStateOf(false) }
    val image = rememberMediaImage(media, reference, revision)
    if (image.deleted) {
        DeletedChatImage(modifier)
        return
    }
    var loadFailed by remember(image.source) { mutableStateOf(false) }
    val size = image.info?.size ?: savedSize
    val presentation = rememberImagePresentation(reference)
    val aspect = size?.aspectRatio ?: presentation.decodedAspect ?: 1f
    val displayAspect by rememberImageAspect(aspect, animate = userAttachment && savedSize == null)
    val corner = if (userAttachment) AttachmentThumbnailCorner else CloudImageCorner
    val imageSize = if (userAttachment) {
        Modifier.userImageSize { displayAspect }
    } else {
        Modifier.fillMaxWidth(CloudImageWidthFraction).aspectRatio(aspect)
    }
    Column(modifier) {
        MediaImageThumbnail(
            source = image.source,
            description = stringResource(R.string.chat_attachment_preview_image),
            scale = if (userAttachment) ContentScale.Crop else ContentScale.Fit,
            modifier = imageSize
                .clip(com.mine.mio.core.designsystem.theme.style.LocalMioStyleKit.current.shapes.shapeFor(corner))
                .clickable(role = Role.Button) { preview = true },
            isolated = true,
            onPainter = presentation::loaded,
            onFailure = { if (revision == 0) revision++ else loadFailed = true },
        )
        if (image.failed || loadFailed) {
            TextButton(onClick = { revision++ }) { Text(stringResource(R.string.image_cloud_retry)) }
        }
    }
    if (preview) ImagePreviewDialog(reference, onDismiss = { preview = false; revision++ },
        repository = media, initialImageSize = size)
}
