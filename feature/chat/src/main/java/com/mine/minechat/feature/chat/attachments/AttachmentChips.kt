package com.mine.minechat.feature.chat.attachments

import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp

import com.mine.minechat.core.designsystem.component.sharedElementTransition
import com.mine.minechat.core.designsystem.icon.AppIcons
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.designsystem.theme.extendColors
import com.mine.minechat.core.domain.attachment.AttachmentPaths
import com.mine.minechat.core.domain.repository.LibraryImageReferencePrefix
import com.mine.minechat.core.domain.repository.MediaRepository
import com.mine.minechat.core.mediaview.rememberMediaImage
import com.mine.minechat.core.mediaview.MediaImageThumbnail
import org.koin.core.context.GlobalContext
import com.mine.minechat.core.model.ChatMessagePart
import com.mine.minechat.feature.chat.R
import com.mine.minechat.feature.chat.navigation.DraftImagePreviewRoute
import java.io.File

private val AttachmentGap = 8.dp
private val DraftImageHeight = 96.dp
private val DraftImageMinWidth = 56.dp
private val DraftImageMaxWidth = 96.dp
private val DraftImageCorner = 10.dp
private val DraftFileMinWidth = 148.dp
private val DraftFileMaxWidth = 224.dp
private val DraftFileMinHeight = 72.dp
private val RemoveTouchSize = 48.dp
private val RemoveBadgeSize = 24.dp
private val RemoveBadgeInset = 4.dp
private val RemoveIconSize = 16.dp

@Composable
internal fun AttachmentChips(
    attachments: List<ChatMessagePart>,
    onRemove: (Int) -> Unit,
    modifier: Modifier = Modifier,
    sessionId: String = "",
) {
    if (attachments.isEmpty()) return
    BoxWithConstraints(modifier.fillMaxWidth()) {
        val fileMaxWidth = (maxWidth - AttachmentGap * 2).coerceIn(0.dp, DraftFileMaxWidth)
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())
                .padding(horizontal = AttachmentGap),
            horizontalArrangement = Arrangement.spacedBy(AttachmentGap),
        ) {
            attachments.forEachIndexed { index, part ->
                key(index, part) {
                    when (part) {
                        is ChatMessagePart.Image -> DraftImage(part.url, sessionId, index) { onRemove(index) }
                        is ChatMessagePart.Document -> AttachmentFileCard(
                            fileName = part.fileName,
                            sizeBytes = rememberAttachmentMetadata(part.url)?.sizeBytes,
                            modifier = Modifier
                                .widthIn(min = minOf(DraftFileMinWidth, fileMaxWidth), max = fileMaxWidth)
                                .heightIn(min = DraftFileMinHeight),
                            trailing = { RemoveFileButton { onRemove(index) } },
                        )
                        else -> Unit
                    }
                }
            }
        }
    }
}

@Composable
private fun DraftImage(url: String, sessionId: String, index: Int, onRemove: () -> Unit) {
    val onPreview = LocalOpenDraftImagePreview.current
    val focus = LocalFocusManager.current
    val file = remember(url) { File(AttachmentPaths.localPathOf(url) ?: url) }
    val managed = url.startsWith(LibraryImageReferencePrefix)
    val media = remember { GlobalContext.getOrNull()?.getOrNull<MediaRepository>() }
    val image = media?.let { rememberMediaImage(it, url) }
    val route = remember(url, file, sessionId, index) {
        DraftImagePreviewRoute(if (managed) url else Uri.fromFile(file).toString(), sessionId, index)
    }
    val size = image?.info?.size
    val width = (DraftImageHeight * (size?.aspectRatio ?: 1f)).coerceIn(DraftImageMinWidth, DraftImageMaxWidth)
    val shape = RoundedCornerShape(DraftImageCorner)
    var thumbnail by remember(file) { mutableStateOf<Painter?>(null) }
    Box(Modifier.width(width).height(DraftImageHeight)) {
        MediaImageThumbnail(
            source = if (image?.deleted == true) null else image?.source ?: file.takeUnless { managed },
            description = stringResource(R.string.chat_attachment_preview_image),
            scale = ContentScale.Crop,
            isolated = image?.info?.hasCloudObject == true,
            onPainter = { thumbnail = it },
            modifier = Modifier.matchParentSize()
                .sharedElementTransition(route.sharedImageKey())
                .clip(shape)
                .clickable(enabled = onPreview != null, role = Role.Button) {
                    focus.clearFocus()
                    onPreview?.invoke(DraftImagePreviewSnapshot(route, size, thumbnail))
                },
        )
        RemoveImageButton(onRemove, Modifier.align(Alignment.TopEnd))
    }
}

@Composable
private fun RemoveImageButton(onClick: () -> Unit, modifier: Modifier = Modifier) {
    val badgeBg = MaterialTheme.colorScheme.scrim.copy(alpha = 0.72f)
    val iconTint = MaterialTheme.extendColors.onScrim
    Box(
        modifier = modifier.size(RemoveTouchSize).clickable(role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.TopEnd,
    ) {
        Box(
            modifier = Modifier.padding(top = RemoveBadgeInset, end = RemoveBadgeInset)
                .size(RemoveBadgeSize).background(badgeBg, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = AppIcons.Close,
                contentDescription = stringResource(R.string.chat_attachment_remove_image),
                tint = iconTint,
                modifier = Modifier.size(RemoveIconSize),
            )
        }
    }
}

@Composable
private fun RemoveFileButton(onClick: () -> Unit) {
    IconButton(onClick = onClick, modifier = Modifier.size(RemoveTouchSize)) {
        Icon(
            imageVector = AppIcons.Close,
            contentDescription = stringResource(R.string.chat_attachment_remove_file),
            modifier = Modifier.size(RemoveIconSize),
        )
    }
}

@Preview(showBackground = true, widthDp = 400)
@Composable
private fun AttachmentChipsPreview() {
    MineChatTheme {
        AttachmentChips(
            attachments = listOf(
                ChatMessagePart.Image("file:///demo/a.jpg"),
                ChatMessagePart.Document("file:///demo/b.txt", "readme.txt"),
            ),
            onRemove = {},
        )
    }
}
