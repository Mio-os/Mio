package com.mine.minechat.feature.chat.message.parts

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.mine.minechat.core.designsystem.icon.AppIcons
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.domain.attachment.AttachmentPaths
import java.io.File

// 消息内附件渲染尺寸（私有，仅本文件用）
private val AttachmentImageMaxWidthFraction = 0.72f
private val AttachmentImageCorner = 16.dp
private val AttachmentFileIconSize = 20.dp
private val AttachmentFileCorner = 12.dp

/** 消息气泡里的图片附件：随宽度等比铺开、圆角裁切（用户消息靠右、助手靠左对齐）。 */
@Composable
internal fun ImageAttachment(url: String, modifier: Modifier = Modifier) {
    AsyncImage(
        // ⚠ 经 localPathOf 解码（2026-09-26 #18）：落库 url 是百分号转义形态，裸剥前缀 ⇒ 气泡图裂图
        model = File(AttachmentPaths.localPathOf(url) ?: url),
        contentDescription = null,
        contentScale = ContentScale.FillWidth,
        modifier = modifier
            .fillMaxWidth(AttachmentImageMaxWidthFraction)
            .clip(RoundedCornerShape(AttachmentImageCorner)),
    )
}

/** 消息气泡里的文件附件：图标 + 文件名的小卡片（对齐 MR 文档附件，仅占位非交互）。 */
@Composable
internal fun DocumentAttachment(fileName: String, modifier: Modifier = Modifier) {
    Surface(
        shape = RoundedCornerShape(AttachmentFileCorner),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier = modifier,
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
        ) {
            Icon(
                imageVector = AppIcons.Composer_File,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(AttachmentFileIconSize),
            )
            Text(
                text = fileName,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(start = 8.dp),
            )
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun AttachmentContentPreview() {
    MineChatTheme {
        DocumentAttachment("年度总结.docx")
    }
}