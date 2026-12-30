package com.mine.mio.feature.chat.attachments

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.component.ScrollableSingleLineText
import com.mine.mio.core.designsystem.component.formatFileSize
import com.mine.mio.core.designsystem.icon.LocalMioIconPack
import com.mine.mio.core.designsystem.icon.MioIconKey
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.style.LocalMioStyleKit
import com.mine.mio.core.designsystem.theme.style.surface
import com.mine.mio.core.designsystem.theme.styleColors
import com.mine.mio.core.designsystem.theme.textColors
import com.mine.mio.feature.chat.R
import java.util.Locale
import com.mine.mio.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.mio.core.designsystem.theme.style.SurfaceSlot

private val FileCardCorner = 12.dp
private val FileCardStartInset = 8.dp
private val FileCardEndInset = 12.dp
private val FileCardVerticalInset = 6.dp
private val FileCardActionEndInset = 4.dp
private val FileCardGap = 8.dp
private val FileCardTextGap = 1.dp
private val FileCardBadgeSize = 32.dp
private val FileCardBadgeCorner = 8.dp
private val FileCardIconSize = 18.dp

// 聊天统一文件双行薄卡（输入框待发附件 / 正文文档附件 / 助手交付栏共用）。
@Composable
internal fun AttachmentFileCard(
    fileName: String,
    sizeBytes: Long?,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    showBackground: Boolean = true,
    scrollableName: Boolean = false,
    onClick: (() -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null,
) {
    val shape = LocalMioStyleKit.current.shapes.shapeFor(FileCardCorner)
    val background = if (showBackground) Modifier.surface(LocalSurfaceEngine.current.surface(SurfaceSlot.ControlInset, null), shape)
    else Modifier
    val clickModifier = if (onClick != null) Modifier.clip(shape).clickable(role = Role.Button, onClick = onClick)
    else Modifier
    val actionLayout = if (trailing == null) Modifier else Modifier.width(IntrinsicSize.Max)
    Row(
        modifier = modifier.then(actionLayout).then(background).then(clickModifier).padding(
            start = FileCardStartInset,
            end = if (trailing == null) FileCardEndInset else FileCardActionEndInset,
            top = FileCardVerticalInset,
            bottom = FileCardVerticalInset,
        ),
        horizontalArrangement = Arrangement.spacedBy(FileCardGap),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AttachmentFileIcon()
        Column(
            modifier = Modifier.weight(1f, fill = trailing != null),
            verticalArrangement = Arrangement.spacedBy(FileCardTextGap),
        ) {
            if (scrollableName) {
                ScrollableSingleLineText(
                    text = fileName,
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.textColors.primary,
                )
            } else {
                Text(
                    text = fileName,
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.textColors.primary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Text(
                text = subtitle ?: attachmentFileSubtitle(fileName, sizeBytes),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.textColors.secondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        trailing?.invoke()
    }
}

@Composable
internal fun AttachmentFileIcon() {
    val badgeShape = LocalMioStyleKit.current.shapes.shapeFor(FileCardBadgeCorner)
    Box(
        modifier = Modifier
            .size(FileCardBadgeSize)
            .surface(LocalSurfaceEngine.current.surface(SurfaceSlot.ControlRaised, null), badgeShape),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = LocalMioIconPack.current.resolve(MioIconKey.AttachFile),
            contentDescription = null,
            modifier = Modifier.size(FileCardIconSize),
            tint = MaterialTheme.styleColors.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
internal fun attachmentFileSubtitle(
    fileName: String,
    sizeBytes: Long?,
    fallbackDetail: String? = null,
): String {
    val type = fileName.substringAfterLast('.', "").uppercase(Locale.ROOT)
        .ifBlank { stringResource(R.string.chat_attach_file) }
    val detail = sizeBytes?.let { formatFileSize(it) } ?: fallbackDetail?.takeIf { it.isNotBlank() }
    return if (detail == null) type else "$type · $detail"
}

@Preview(showBackground = true)
@Composable
private fun AttachmentFileCardPreview() {
    MioTheme { AttachmentFileCard("notes.txt", sizeBytes = 12_288) }
}
