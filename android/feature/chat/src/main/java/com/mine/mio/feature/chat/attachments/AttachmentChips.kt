package com.mine.mio.feature.chat.attachments

import android.graphics.BitmapFactory
import android.net.Uri
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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

import com.mine.mio.core.designsystem.component.sharedElementTransition
import com.mine.mio.core.designsystem.icon.LocalMioIconPack
import com.mine.mio.core.designsystem.icon.MioIconKey
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.extendColors
import com.mine.mio.core.designsystem.theme.style.mediaScrimSurface
import com.mine.mio.core.designsystem.theme.style.mioShapes
import com.mine.mio.core.designsystem.theme.style.surface
import com.mine.mio.core.designsystem.theme.styleColors
import com.mine.mio.core.designsystem.theme.textColors
import com.mine.mio.core.domain.attachment.AttachmentPaths
import com.mine.mio.core.domain.repository.LibraryImageReferencePrefix
import com.mine.mio.core.domain.repository.MediaImageSize
import com.mine.mio.core.domain.repository.MediaRepository
import com.mine.mio.core.mediaview.rememberMediaImage
import com.mine.mio.core.mediaview.MediaImageThumbnail
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import com.mine.mio.feature.chat.LocalChatRuntimeDeps
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.feature.chat.R
import com.mine.mio.feature.chat.navigation.DraftImagePreviewRoute
import java.io.File

private val AttachmentGap = 8.dp
private val DraftFileMinWidth = 140.dp
private val DraftFileMaxWidth = 220.dp
private val RemoveTouchSize = 48.dp
private val RemoveFileButtonSize = 32.dp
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
            verticalAlignment = Alignment.Bottom,
        ) {
            val seen = HashMap<ChatMessagePart, Int>(attachments.size)
            attachments.forEachIndexed { index, part ->
                val occurrence = seen[part] ?: 0
                seen[part] = occurrence + 1
                key(part, occurrence) {
                    when (part) {
                        is ChatMessagePart.Image -> DraftImage(part.url, sessionId, index) { onRemove(index) }
                        is ChatMessagePart.Document -> AttachmentFileCard(
                            fileName = part.fileName,
                            sizeBytes = rememberAttachmentMetadata(part.url)?.sizeBytes,
                            modifier = Modifier.widthIn(min = minOf(DraftFileMinWidth, fileMaxWidth), max = fileMaxWidth),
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
    val localDraft = remember(url, file, managed) { !managed && file.isFile }
    val media = LocalChatRuntimeDeps.current.media
    // 本地未发送草稿图严禁请求远端 MediaRepository（否则次帧被 Server 404 链接顶掉导致变黑）；
    // 仅已入库引用（mio-image://）或本地缺失的远端图走当前节点 MediaRepository。
    val image = if (localDraft) null else media?.let { rememberMediaImage(it, url) }
    val localSize = if (localDraft) rememberLocalImageSize(file) else null
    val route = remember(url, file, sessionId, index) {
        DraftImagePreviewRoute(if (managed) url else Uri.fromFile(file).toString(), sessionId, index)
    }
    val size = localSize ?: image?.info?.size
    val shape = MaterialTheme.mioShapes.control
    var thumbnail by remember(file) { mutableStateOf<Painter?>(null) }
    Box(Modifier.attachmentThumbnailSize { size?.aspectRatio ?: 1f }) {
        MediaImageThumbnail(
            source = when {
                localDraft -> file
                image?.deleted == true -> null
                else -> image?.source ?: file.takeUnless { managed }
            },
            description = stringResource(R.string.chat_attachment_preview_image),
            scale = ContentScale.Crop,
            isolated = !localDraft && image?.info?.hasCloudObject == true,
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
private fun rememberLocalImageSize(file: File): MediaImageSize? {
    var size by remember(file) { mutableStateOf<MediaImageSize?>(null) }
    LaunchedEffect(file) {
        size = withContext(Dispatchers.IO) {
            runCatching {
                val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFile(file.absolutePath, opts)
                MediaImageSize.from(opts.outWidth.takeIf { it > 0 }, opts.outHeight.takeIf { it > 0 })
            }.getOrNull()
        }
    }
    return size
}

@Composable
private fun RemoveImageButton(onClick: () -> Unit, modifier: Modifier = Modifier) {
    val badgeBg = MaterialTheme.styleColors.colorScheme.scrim.copy(alpha = 0.72f)
    val iconTint = MaterialTheme.extendColors.onScrim
    val pillShape = MaterialTheme.mioShapes.pill
    Box(
        modifier = modifier.size(RemoveTouchSize).clickable(role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.TopEnd,
    ) {
        Box(
            modifier = Modifier
                .padding(top = RemoveBadgeInset, end = RemoveBadgeInset)
                .size(RemoveBadgeSize)
                .surface(mediaScrimSurface(badgeBg), pillShape),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = LocalMioIconPack.current.resolve(MioIconKey.Close),
                contentDescription = stringResource(R.string.chat_attachment_remove_image),
                tint = iconTint,
                modifier = Modifier.size(RemoveIconSize),
            )
        }
    }
}

@Composable
private fun RemoveFileButton(onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .size(RemoveFileButtonSize)
            .clip(MaterialTheme.mioShapes.pill)
            .clickable(role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = LocalMioIconPack.current.resolve(MioIconKey.Close),
            contentDescription = stringResource(R.string.chat_attachment_remove_file),
            tint = MaterialTheme.textColors.secondary,
            modifier = Modifier.size(RemoveIconSize),
        )
    }
}

@Preview(showBackground = true, widthDp = 400)
@Composable
private fun AttachmentChipsPreview() {
    MioTheme {
        AttachmentChips(
            attachments = listOf(
                ChatMessagePart.Image("file:///demo/a.jpg"),
                ChatMessagePart.Document("file:///demo/b.txt", "readme.txt"),
            ),
            onRemove = {},
        )
    }
}
