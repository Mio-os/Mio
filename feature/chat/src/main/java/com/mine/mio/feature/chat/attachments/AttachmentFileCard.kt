package com.mine.mio.feature.chat.attachments

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.component.ScrollableSingleLineText
import com.mine.mio.core.designsystem.component.formatFileSize
import com.mine.mio.core.designsystem.icon.AppIcons
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.style.SchemeColorSlot
import com.mine.mio.core.designsystem.theme.style.solidStyle
import com.mine.mio.core.designsystem.theme.style.surface
import com.mine.mio.core.designsystem.theme.textColors
import com.mine.mio.feature.chat.R
import java.util.Locale

private val FileCardCorner = 12.dp
private val FileCardInset = 12.dp
private val FileCardVerticalInset = 8.dp
private val FileCardActionEndInset = 4.dp
private val FileCardGap = 8.dp
private val FileCardIconSize = 20.dp

@Composable
internal fun AttachmentFileCard(
    fileName: String,
    sizeBytes: Long?,
    modifier: Modifier = Modifier,
    showBackground: Boolean = true,
    scrollableName: Boolean = false,
    trailing: (@Composable () -> Unit)? = null,
) {
    val shape = RoundedCornerShape(FileCardCorner)
    val background = if (showBackground) Modifier.surface(solidStyle(SchemeColorSlot.SurfaceContainerHigh), shape)
    else Modifier
    val actionLayout = if (trailing == null) Modifier else Modifier.width(IntrinsicSize.Max)
    Row(
        modifier = modifier.then(actionLayout).then(background).padding(
            start = FileCardInset,
            end = if (trailing == null) FileCardInset else FileCardActionEndInset,
            top = FileCardVerticalInset,
            bottom = FileCardVerticalInset,
        ),
        horizontalArrangement = Arrangement.spacedBy(FileCardGap),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AttachmentFileIcon()
        Column(Modifier.weight(1f, fill = trailing != null)) {
            if (scrollableName) {
                ScrollableSingleLineText(
                    text = fileName,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.textColors.primary,
                )
            } else {
                Text(
                    text = fileName,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.textColors.primary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Text(
                text = attachmentFileSubtitle(fileName, sizeBytes),
                style = MaterialTheme.typography.bodySmall,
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
    Icon(
        imageVector = AppIcons.Composer_File,
        contentDescription = null,
        modifier = Modifier.size(FileCardIconSize),
        tint = MaterialTheme.textColors.secondary,
    )
}

@Composable
internal fun attachmentFileSubtitle(fileName: String, sizeBytes: Long?): String {
    val type = fileName.substringAfterLast('.', "").uppercase(Locale.ROOT)
        .ifBlank { stringResource(R.string.chat_attach_file) }
    return if (sizeBytes == null) type else "$type · ${formatFileSize(sizeBytes)}"
}

@Preview(showBackground = true)
@Composable
private fun AttachmentFileCardPreview() {
    MioTheme { AttachmentFileCard("notes.txt", sizeBytes = 12_288) }
}
