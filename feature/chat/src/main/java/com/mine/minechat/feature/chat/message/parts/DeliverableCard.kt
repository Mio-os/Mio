package com.mine.minechat.feature.chat.message.parts

import android.content.Intent
import android.webkit.MimeTypeMap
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import com.mine.minechat.core.designsystem.icon.AppIcons
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.designsystem.theme.textColors
import com.mine.minechat.core.model.ChatMessagePart
import com.mine.minechat.feature.chat.R
import java.io.File

// 本文件私有尺寸（页面级不进 theme/Dimens）
private val cardCorner = 16.dp
private val iconSize = 22.dp

// 交付卡（#72 M4 present）：成品文件宣告卡——文件名 + 一句话说明 +「打开」按钮（系统查看器）。
// 打开 = FileProvider content:// + ACTION_VIEW；失败静默（无查看器的文件类型由系统提示）。
@Composable
internal fun DeliverableCard(part: ChatMessagePart.Deliverable) {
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
            TextButton(onClick = open) {
                Text(stringResource(R.string.chat_deliverable_open))
            }
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun DeliverableCardPreview() {
    MineChatTheme {
        DeliverableCard(
            ChatMessagePart.Deliverable(
                path = "file:///data/user/0/com.mine.minechat/files/workenv/envs/e1/files/report.json",
                description = "本周统计报表，含日活与留存",
            ),
        )
    }
}