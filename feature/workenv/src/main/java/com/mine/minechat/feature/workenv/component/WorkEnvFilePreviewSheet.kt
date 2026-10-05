package com.mine.minechat.feature.workenv.component

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.feature.workenv.R
import com.mine.minechat.feature.workenv.WorkEnvPreview
import com.mine.minechat.feature.workenv.formatWorkEnvBytes

// 正文视口封顶：sheet 内容再长也不顶满全屏（超出内滚）
private val previewBodyMaxHeight = 400.dp

/**
 * 文件文本预览弹层（≤512K 头部截断；truncated 时标题下挂提示条报全量大小）。
 * 正文等宽字体 + SelectionContainer 可长按复制；[preview] = null 不渲染。
 */
@Composable
internal fun WorkEnvFilePreviewSheet(
    preview: WorkEnvPreview?,
    onDismiss: () -> Unit,
) {
    if (preview == null) return
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = Dimens.spacingL)
                .padding(bottom = Dimens.spacingL),
        ) {
            Text(text = preview.fileName, style = MaterialTheme.typography.titleMedium)
            if (preview.truncated) {
                Text(
                    text = stringResource(
                        R.string.workenv_preview_truncated,
                        formatWorkEnvBytes(preview.totalBytes),
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = Dimens.spacingXs),
                )
            }
            SelectionContainer {
                Text(
                    text = preview.text,
                    style = MaterialTheme.typography.bodyMedium,
                    fontFamily = FontFamily.Monospace,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = previewBodyMaxHeight)
                        .verticalScroll(rememberScrollState())
                        .padding(top = Dimens.spacingM),
                )
            }
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun WorkEnvFilePreviewSheetPreview() {
    MineChatTheme {
        WorkEnvFilePreviewSheet(
            preview = WorkEnvPreview(
                fileName = "大纲.md",
                text = "# 第一章\n雨夜，码头仓库。\n\n他推开门，看见……",
                truncated = true,
                totalBytes = 768 * 1024,
            ),
            onDismiss = {},
        )
    }
}
