package com.mine.minechat.feature.chat.message.parts

import android.net.Uri
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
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
import coil3.compose.AsyncImage
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.domain.attachment.AttachmentPaths
import com.mine.minechat.core.domain.attachment.writeMediaBase64
import com.mine.minechat.core.domain.repository.MediaReferencePrefix
import com.mine.minechat.feature.chat.R
import com.mine.minechat.feature.chat.attachments.AttachmentFileCard
import com.mine.minechat.feature.chat.attachments.rememberAttachmentMetadata
import com.mine.minechat.feature.chat.message.parts.richtext.ImagePreviewDialog
import java.io.File
import kotlin.math.roundToInt

private const val ReplyImageWidthFraction = 0.72f
private const val UserAttachmentWidthFraction = 0.8f
private const val MinimumUserImageAspect = 0.5f
private const val MaximumUserImageAspect = 2f
private const val PlaceholderImageAspect = 4f / 3f
private const val ImageAspectTransitionMs = 360
private val UserImageMaxEdge = 243.dp
private val ImageCorner = 16.dp
private val FileMaxWidth = 280.dp
private val FileMinHeight = 64.dp

@Composable
internal fun ImageAttachment(
    url: String,
    modifier: Modifier = Modifier,
    widthScale: Float = 1f,
    userAttachment: Boolean = false,
) {
    if (url.startsWith(MediaReferencePrefix)) {
        CloudImageAttachment(url, modifier)
        return
    }
    val file = remember(url) { File(AttachmentPaths.localPathOf(url) ?: url) }
    val aspect = rememberAttachmentMetadata(url, image = true)?.aspectRatio ?: PlaceholderImageAspect
    val target = if (userAttachment) aspect.coerceIn(MinimumUserImageAspect, MaximumUserImageAspect) else aspect
    val displayAspect by animateFloatAsState(target, tween(ImageAspectTransitionMs, easing = LinearEasing))
    var previewVisible by remember(url) { mutableStateOf(false) }

    val imageSize = if (userAttachment) {
        Modifier.userImageSize { displayAspect }
    } else {
        Modifier.fillMaxWidth(ReplyImageWidthFraction * widthScale).aspectRatio(displayAspect)
    }
    AsyncImage(
        model = file,
        contentDescription = stringResource(R.string.chat_attachment_preview_image),
        contentScale = if (userAttachment) ContentScale.Crop else ContentScale.FillWidth,
        modifier = modifier.clip(RoundedCornerShape(ImageCorner)).then(imageSize)
            .clickable(role = Role.Button) { previewVisible = true },
    )
    if (previewVisible) {
        ImagePreviewDialog(src = Uri.fromFile(file).toString(), onDismiss = { previewVisible = false }) {
            ImageBase64Export(file.nameWithoutExtension) { targetStream ->
                file.inputStream().use { writeMediaBase64(it, targetStream) }
            }
        }
    }
}

private fun Modifier.userImageSize(aspect: () -> Float): Modifier = layout { measurable, constraints ->
    val ratio = aspect()
    val maxEdge = UserImageMaxEdge.toPx()
    val maxWidth = minOf(constraints.maxWidth * UserAttachmentWidthFraction, maxEdge, maxEdge * ratio)
    val width = maxWidth.roundToInt().coerceIn(constraints.minWidth, constraints.maxWidth)
    val height = (maxWidth / ratio).coerceAtMost(maxEdge).roundToInt()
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
    MineChatTheme {
        DocumentAttachment("file:///demo/summary.docx", "年度总结.docx")
    }
}
