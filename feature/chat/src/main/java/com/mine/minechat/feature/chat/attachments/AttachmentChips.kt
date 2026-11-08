package com.mine.minechat.feature.chat.attachments

import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.graphics.Color
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.mine.minechat.core.designsystem.component.rememberVibrator
import com.mine.minechat.core.designsystem.icon.AppIcons
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.designsystem.theme.textColors
import com.mine.minechat.core.designsystem.theme.style.SchemeColorSlot
import com.mine.minechat.core.designsystem.theme.style.solidStyle
import com.mine.minechat.core.designsystem.theme.style.surface
import com.mine.minechat.core.domain.attachment.AttachmentPaths
import com.mine.minechat.core.model.ChatMessagePart
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File

// 图片缩略图尺寸（图片 chip 的高度来源；文件 chip 高度由图标槽那对常量管）
private val AttachmentChipThumbSize = 40.dp
// 文件图标尺寸：跟本行文字走（bodySmall 12sp → 16dp）
private val AttachmentChipFileIconSize = 16.dp
// 文件图标槽纵向内边距：把文件 chip 撑到 ≈32dp（M3 chip 标准高）
private val AttachmentChipFileIconPadding = 8.dp
private val AttachmentChipCorner = 8.dp
private val AttachmentChipGap = 8.dp
// 长按移除时长：按住满 0.6s 未松手即移除该附件
private const val AttachmentLongPressMs = 600L
// 长按移除成功时的震动时长
private const val AttachmentRemoveHapticMs = 30L

// 输入区待发送附件行：图片显示缩略图、文件显示图标 + 名称，超一行横向滚动；长按 0.6s 移除（无 X 号）
@Composable
internal fun AttachmentChips(
    attachments: List<ChatMessagePart>,
    onRemove: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (attachments.isEmpty()) return
    Row(
        modifier = modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = AttachmentChipGap),
        horizontalArrangement = Arrangement.spacedBy(AttachmentChipGap),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        attachments.forEachIndexed { index, part ->
            when (part) {
                is ChatMessagePart.Image -> AttachmentChip(
                    thumb = { ImageThumb(part.url) },
                    label = null,
                    onRemove = { onRemove(index) },
                )
                is ChatMessagePart.Document -> AttachmentChip(
                    thumb = { FileIcon() },
                    label = part.fileName,
                    onRemove = { onRemove(index) },
                )
                else -> Unit
            }
        }
    }
}

@Composable
private fun AttachmentChip(
    thumb: @Composable () -> Unit,
    label: String?,
    onRemove: () -> Unit,
) {
    val vibrate = rememberVibrator()
    val chipShape = RoundedCornerShape(AttachmentChipCorner)
    // 填充归 surface 收口（surfaceContainerHigh 纯色槽）
    Surface(
        shape = chipShape,
        color = Color.Transparent,
        modifier = Modifier
            .surface(solidStyle(SchemeColorSlot.SurfaceContainerHigh), chipShape)
            .pointerInput(Unit) {
            detectTapGestures(
                onPress = {
                    // 按住满 0.6s 未松手 → 震动并移除；提前松手不动作
                    val longPressed = withTimeoutOrNull(AttachmentLongPressMs) { tryAwaitRelease() } == null
                    if (longPressed) {
                        vibrate(AttachmentRemoveHapticMs)
                        onRemove()
                    }
                },
            )
        },
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(horizontal = 8.dp),
        ) {
            thumb()
            if (label != null) {
                Text(
                    text = label,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.textColors.primary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .padding(start = 6.dp)
                        .widthIn(max = 120.dp),
                )
            }
        }
    }
}

@Composable
private fun ImageThumb(url: String) {
    AsyncImage(
        // 经 localPathOf 解码：落库 url 是百分号转义形态，裸剥前缀会裂图
        model = File(AttachmentPaths.localPathOf(url) ?: url),
        contentDescription = null,
        contentScale = ContentScale.Crop,
        modifier = Modifier
            .size(AttachmentChipThumbSize)
            .clip(RoundedCornerShape(6.dp)),
    )
}

@Composable
private fun FileIcon() {
    Icon(
        imageVector = AppIcons.Composer_File,
        contentDescription = null,
        tint = MaterialTheme.colorScheme.onSurfaceVariant,
        // padding 在前 = 图标槽 32dp（16 图标 + 上下各 8），文件 chip 高由它定
        modifier = Modifier
            .padding(vertical = AttachmentChipFileIconPadding)
            .size(AttachmentChipFileIconSize),
    )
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