package com.mine.mio.feature.chat.message.parts

import android.content.Intent
import android.webkit.MimeTypeMap
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import com.mine.mio.core.contentui.render.LocalMessageSurfaceVisible
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.domain.attachment.AttachmentPaths
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.feature.chat.attachments.AttachmentFileCard
import com.mine.mio.feature.chat.attachments.attachmentFileSubtitle
import com.mine.mio.feature.chat.attachments.rememberAttachmentMetadata
import java.io.File

// 交付栏：气泡下方、正文与操作行之间的横向文件双行薄卡带——
// 只装文件（不装图片）、多条左右滑动、点击系统查看器打开，与输入框/正文附件同款。
private val DeliverableCardMinWidth = 136.dp
private val DeliverableCardMaxWidth = 220.dp
private val DeliverableCardSpacing = 8.dp

// 交付栏：空集不渲染（零占位）；单行横排，超出可滑
@Composable
internal fun DeliverableBar(
    deliverables: List<ChatMessagePart.Deliverable>,
    modifier: Modifier = Modifier,
) {
    if (deliverables.isEmpty()) return
    LazyRow(
        horizontalArrangement = Arrangement.spacedBy(DeliverableCardSpacing),
        modifier = modifier,
    ) {
        items(deliverables, key = { it.path }) { item -> DeliverableThinCard(item) }
    }
}

// 交付双行薄卡：复用 AttachmentFileCard，点击 = FileProvider content:// + ACTION_VIEW
@Composable
private fun DeliverableThinCard(part: ChatMessagePart.Deliverable) {
    val context = LocalContext.current
    val localPath = remember(part.path) { AttachmentPaths.localPathOf(part.path) ?: part.path.removePrefix("file://") }
    val fileName = remember(localPath) { File(localPath).name }
    val sizeBytes = rememberAttachmentMetadata(part.path)?.sizeBytes
    val open: () -> Unit = remember(localPath) {
        {
            runCatching {
                val file = File(localPath)
                val uri = FileProvider.getUriForFile(context, context.packageName + ".fileprovider", file)
                val mime = MimeTypeMap.getSingleton().getMimeTypeFromExtension(file.extension) ?: "*/*"
                context.startActivity(
                    Intent(Intent.ACTION_VIEW).setDataAndType(uri, mime).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION),
                )
            }
        }
    }
    AttachmentFileCard(
        fileName = fileName,
        sizeBytes = sizeBytes,
        subtitle = attachmentFileSubtitle(fileName, sizeBytes, fallbackDetail = part.description),
        showBackground = LocalMessageSurfaceVisible.current,
        onClick = open,
        modifier = Modifier.widthIn(min = DeliverableCardMinWidth, max = DeliverableCardMaxWidth),
    )
}

@Preview(showBackground = true)
@Composable
private fun DeliverableBarPreview() {
    MioTheme {
        DeliverableBar(
            deliverables = listOf(
                ChatMessagePart.Deliverable(
                    path = "file:///data/user/0/com.mine.mio/files/workenv/envs/e1/files/report.json",
                    description = "本周统计报表",
                ),
                ChatMessagePart.Deliverable(
                    path = "file:///data/notes.md",
                    description = "会议纪要",
                ),
            ),
            modifier = Modifier.padding(12.dp),
        )
    }
}
