package com.mine.mio.feature.chat.message.parts

import com.mine.mio.core.contentui.render.LocalMessageSurfaceVisible
import android.content.Intent
import android.webkit.MimeTypeMap
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import com.mine.mio.core.designsystem.icon.AppIcons
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.style.SchemeColorSlot
import com.mine.mio.core.designsystem.theme.style.solidStyle
import com.mine.mio.core.designsystem.theme.style.surface
import com.mine.mio.core.model.ChatMessagePart
import java.io.File

// 交付栏（2026-11-08 用户拍板）：气泡下方、正文与操作行之间的单行胶囊带——
// 只装文件（不装图片）、仅一行不换行、多条左右滑动、点击系统查看器打开。
// 旧消息流交付卡保留待观感确认后统一退役。

// 胶囊私有尺寸
private val PillCorner = 16.dp
private val PillIconSize = 14.dp
private val PillIconGap = 6.dp
private val PillHorizontalPadding = 12.dp
private val PillVerticalPadding = 6.dp
private val PillFileNameMaxWidth = 160.dp
private val PillSpacing = 8.dp

// 交付栏：空集不渲染（零占位）；单行横排，超出可滑
@Composable
internal fun DeliverableBar(
    deliverables: List<ChatMessagePart.Deliverable>,
    modifier: Modifier = Modifier,
) {
    if (deliverables.isEmpty()) return
    LazyRow(
        horizontalArrangement = Arrangement.spacedBy(PillSpacing),
        modifier = modifier,
    ) {
        items(deliverables, key = { it.path }) { item -> DeliverablePill(item) }
    }
}

// 交付胶囊：文件图标 + 文件名，点击 = FileProvider content:// + ACTION_VIEW（失败静默由系统提示）
@Composable
private fun DeliverablePill(part: ChatMessagePart.Deliverable) {
    val context = LocalContext.current
    val fileName = remember(part.path) { File(part.path.removePrefix("file://")).name }
    val open: () -> Unit = remember(part.path) {
        {
            runCatching {
                val file = File(part.path.removePrefix("file://"))
                val uri = FileProvider.getUriForFile(context, context.packageName + ".fileprovider", file)
                val mime = MimeTypeMap.getSingleton().getMimeTypeFromExtension(file.extension) ?: "*/*"
                context.startActivity(
                    Intent(Intent.ACTION_VIEW).setDataAndType(uri, mime).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION),
                )
            }
        }
    }
    // 表面随「显示消息气泡」门：关 = 与气泡一致地裸浮
    val visible = LocalMessageSurfaceVisible.current
    // 填充归 surface 收口：门开 = surfaceContainerHigh 纯色槽，门关 = 裸浮
    val pillShape = RoundedCornerShape(PillCorner)
    Surface(
        shape = pillShape,
        color = Color.Transparent,
        modifier = Modifier
            .then(if (visible) Modifier.surface(solidStyle(SchemeColorSlot.SurfaceContainerHigh), pillShape) else Modifier)
            .clickable(onClick = open),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(PillIconGap),
            modifier = Modifier.padding(horizontal = PillHorizontalPadding, vertical = PillVerticalPadding),
        ) {
            Icon(
                imageVector = AppIcons.Composer_File,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(PillIconSize),
            )
            Text(
                text = fileName,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.widthIn(max = PillFileNameMaxWidth),
            )
        }
    }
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
