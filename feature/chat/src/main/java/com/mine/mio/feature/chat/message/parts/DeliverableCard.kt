package com.mine.mio.feature.chat.message.parts

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.icon.AppIcons
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.textColors
import com.mine.mio.core.domain.attachment.AttachmentPaths
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.feature.chat.R
import com.mine.mio.feature.chat.attachments.rememberChatFileOpener

// 本文件私有尺寸（页面级不进 theme/Dimens）
private val iconSize = 22.dp

// 交付卡（#72 M4 present）：成品文件宣告卡——文件名 + 一句话说明 +「打开」按钮（统一经 NodeFileRepository 打开）。
@Composable
internal fun DeliverableCard(part: ChatMessagePart.Deliverable) {
    val fileName = remember(part.path) {
        (AttachmentPaths.localPathOf(part.path) ?: part.path.removePrefix("file://"))
            .substringAfterLast('/')
            .substringAfterLast('\\')
            .ifBlank { part.path }
    }
    val openFile = rememberChatFileOpener()

    Surface(
        shape = MaterialTheme.shapes.medium,
        tonalElevation = Dimens.snackbarElevation,
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = Dimens.spacingXs),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(Dimens.spacingM),
            verticalArrangement = Arrangement.spacedBy(Dimens.spacingXs),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Dimens.spacingS),
            ) {
                Icon(
                    imageVector = AppIcons.Settings_Mcp,
                    contentDescription = null,
                    modifier = Modifier.size(iconSize),
                )
                Text(
                    text = fileName,
                    style = MaterialTheme.typography.titleSmall,
                    modifier = Modifier.weight(1f),
                )
            }
            Text(
                text = part.description,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.textColors.secondary,
            )
            TextButton(onClick = { openFile(part.path, fileName) }) {
                Text(stringResource(R.string.chat_deliverable_open))
            }
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun DeliverableCardPreview() {
    MioTheme {
        DeliverableCard(
            ChatMessagePart.Deliverable(
                path = "file:///data/user/0/com.mine.mio/files/workenv/envs/e1/files/report.json",
                description = "本周统计报表，含日活与留存",
            ),
        )
    }
}
