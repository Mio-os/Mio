package com.mine.mio.feature.chat.message.parts

import com.mine.mio.core.contentui.render.LocalMessageSurfaceVisible
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.ui.Alignment
import com.mine.mio.core.domain.repository.MediaRepository
import com.mine.mio.core.mediaview.rememberMediaImage
import com.mine.mio.core.mediaview.MediaImageThumbnail
import org.koin.core.context.GlobalContext
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.layout
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.domain.attachment.AttachmentPaths
import com.mine.mio.core.domain.repository.MediaImageSize
import com.mine.mio.core.domain.repository.MediaReferencePrefix
import com.mine.mio.feature.chat.R
import com.mine.mio.feature.chat.attachments.AttachmentFileCard
import com.mine.mio.feature.chat.attachments.rememberAttachmentMetadata
import com.mine.mio.feature.chat.message.parts.richtext.ImagePreviewDialog
import java.io.File
import kotlin.math.roundToInt

private const val ReplyImageWidthFraction = 0.72f
private const val UserAttachmentWidthFraction = 0.8f
private const val PlaceholderImageAspect = 4f / 3f
private const val ImageAspectTransitionMs = 360
private val UserImageMaxEdge = 96.dp
private val ImageCorner = 16.dp
private val FileMaxWidth = 280.dp
private val FileMinHeight = 64.dp

internal val LocalSentImageSizes = compositionLocalOf<Map<String, MediaImageSize>> { emptyMap() }

@Composable
internal fun ImageAttachment(
    url: String,
    modifier: Modifier = Modifier,
    widthScale: Float = 1f,
    userAttachment: Boolean = false,
) {
    val savedSize = if (userAttachment) LocalSentImageSizes.current[url] else null
    if (url.startsWith(MediaReferencePrefix)) {
        CloudImageAttachment(url, modifier, userAttachment = userAttachment, savedSize = savedSize)
        return
    }
    val reference = remember(url) { if (url.startsWith("/")) Uri.fromFile(File(url)).toString() else url }
    val media = remember { GlobalContext.getOrNull()?.getOrNull<MediaRepository>() }
    val image = media?.let { rememberMediaImage(it, reference) }
    if (image?.deleted == true) {
        DeletedChatImage(modifier)
        return
    }
    val fallback = remember(url) {
        AttachmentPaths.localPathOf(url)?.let(::File)
            ?: if (url.startsWith("/")) File(url) else url
    }
    val source = if (media == null) fallback else image?.source
    val size = image?.info?.size ?: savedSize
    val presentation = rememberImagePresentation(reference)
    val aspect = size?.aspectRatio ?: presentation.decodedAspect ?: PlaceholderImageAspect
    val displayAspect by rememberImageAspect(aspect, animate = savedSize == null)
    presentation.ReportExpansion(reference, hasDimensions = size != null,
        failed = image?.failed == true, geometrySettled = displayAspect == aspect)
    var previewVisible by remember(url) { mutableStateOf(false) }

    val imageSize = if (userAttachment) {
        Modifier.userImageSize { displayAspect }
    } else {
        Modifier.fillMaxWidth(ReplyImageWidthFraction * widthScale).aspectRatio(displayAspect)
    }
    MediaImageThumbnail(
        source = source,
        description = stringResource(R.string.chat_attachment_preview_image),
        scale = if (userAttachment) ContentScale.Fit else ContentScale.FillWidth,
        isolated = image?.info?.hasCloudObject == true,
        modifier = modifier.clip(RoundedCornerShape(ImageCorner)).then(imageSize)
            .clickable(role = Role.Button) { previewVisible = true },
        onPainter = presentation::loaded,
        onFailure = presentation::failed,
    )
    if (previewVisible) {
        ImagePreviewDialog(src = reference, onDismiss = { previewVisible = false }, initialImageSize = size)
    }
}

@Composable
internal fun DeletedChatImage(modifier: Modifier = Modifier) {
    Box(
        modifier.clip(RoundedCornerShape(ImageCorner)).background(MaterialTheme.colorScheme.surfaceContainerHigh)
            .padding(com.mine.mio.core.designsystem.theme.Dimens.spacingM),
        contentAlignment = Alignment.Center,
    ) {
        Text(stringResource(com.mine.mio.core.mediaview.R.string.media_image_deleted),
            style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
internal fun rememberImageAspect(aspect: Float, animate: Boolean) =
    if (animate) animateFloatAsState(aspect, tween(ImageAspectTransitionMs, easing = LinearEasing))
    else rememberUpdatedState(aspect)

internal fun Modifier.userImageSize(aspect: () -> Float): Modifier = layout { measurable, constraints ->
    val ratio = aspect()
    val maxEdge = UserImageMaxEdge.toPx()
    val maxHeight = minOf(maxEdge, constraints.maxHeight.toFloat())
    val maxWidth = minOf(constraints.maxWidth * UserAttachmentWidthFraction, maxEdge, maxHeight * ratio)
    val width = maxWidth.roundToInt().coerceAtLeast(1).coerceIn(constraints.minWidth, constraints.maxWidth)
    val height = (maxWidth / ratio).coerceAtMost(maxHeight).roundToInt().coerceAtLeast(1)
        .coerceIn(constraints.minHeight, constraints.maxHeight)
    val placeable = measurable.measure(Constraints.fixed(width, height))
    layout(width, height) { placeable.placeRelative(0, 0) }
}

@Composable
internal fun DocumentAttachment(url: String, fileName: String) {
    val size = rememberAttachmentMetadata(url)?.sizeBytes
    AttachmentFileCard(
        fileName = fileName,
        sizeBytes = size,
        showBackground = LocalMessageSurfaceVisible.current,
        scrollableName = true,
        modifier = Modifier.layout { measurable, constraints ->
            val maxWidth = minOf(
                (constraints.maxWidth * UserAttachmentWidthFraction).roundToInt(),
                FileMaxWidth.roundToPx(),
            ).coerceAtLeast(constraints.minWidth)
            val placeable = measurable.measure(constraints.copy(maxWidth = maxWidth))
            layout(placeable.width, placeable.height) { placeable.placeRelative(0, 0) }
        }.heightIn(min = FileMinHeight),
    )
}

@Preview(showBackground = true)
@Composable
private fun AttachmentContentPreview() {
    MioTheme {
        DocumentAttachment("file:///demo/summary.docx", "年度总结.docx")
    }
}
