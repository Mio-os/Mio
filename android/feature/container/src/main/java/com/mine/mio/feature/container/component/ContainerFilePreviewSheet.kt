package com.mine.mio.feature.container.component

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.style.mioCodeFontFamily
import com.mine.mio.core.designsystem.theme.textColors
import com.mine.mio.feature.container.R
import com.mine.mio.feature.container.ContainerPreview
import com.mine.mio.core.designsystem.component.formatFileSize
import com.mine.mio.core.designsystem.component.MioModalBottomSheet
import com.mine.mio.core.designsystem.theme.mioSpacing

// 正文视口封顶：sheet 内容再长也不顶满全屏（超出内滚）
private val previewBodyMaxHeight = 400.dp

// 交给 Text 排版的字符硬上限（约 200K）：再长也不排，防止主线程爆算。
private const val PREVIEW_RENDER_MAX_CHARS = 200_000

// 文件文本预览弹层（头部截断 + truncated 提示条），等宽字体可长按复制；preview = null 不渲染。
// 渲染前再硬截断一道，防超长文本拖死主线程。
@Composable
internal fun ContainerFilePreviewSheet(
    preview: ContainerPreview?,
    onDismiss: () -> Unit,
) {
    if (preview == null) return
    // 渲染硬上限：只排前面这一截，其余不交给 Text
    val shownText = remember(preview.text) {
        if (preview.text.length <= PREVIEW_RENDER_MAX_CHARS) {
            preview.text
        } else {
            preview.text.substring(0, PREVIEW_RENDER_MAX_CHARS)
        }
    }
    val clipped = preview.text.length > PREVIEW_RENDER_MAX_CHARS
    MioModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = MaterialTheme.mioSpacing.l)
                .padding(bottom = MaterialTheme.mioSpacing.l),
        ) {
            Text(text = preview.fileName, style = MaterialTheme.typography.titleMedium)
            if (clipped) {
                Text(
                    text = stringResource(R.string.container_preview_clipped, PREVIEW_RENDER_MAX_CHARS),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.textColors.danger,
                    modifier = Modifier.padding(top = MaterialTheme.mioSpacing.xs),
                )
            }
            if (preview.truncated) {
                Text(
                    text = stringResource(
                        R.string.container_preview_truncated,
                        formatFileSize(preview.totalBytes),
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.textColors.secondary,
                    modifier = Modifier.padding(top = MaterialTheme.mioSpacing.xs),
                )
            }
            SelectionContainer {
                Text(
                    text = shownText,
                    style = MaterialTheme.typography.bodyMedium,
                    fontFamily = MaterialTheme.mioCodeFontFamily,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = previewBodyMaxHeight)
                        .verticalScroll(rememberScrollState())
                        .padding(top = MaterialTheme.mioSpacing.m),
                )
            }
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun ContainerFilePreviewSheetPreview() {
    MioTheme {
        ContainerFilePreviewSheet(
            preview = ContainerPreview(
                fileName = "大纲.md",
                text = "# 第一章\n雨夜，码头仓库。\n\n他推开门，看见……",
                truncated = true,
                totalBytes = 768 * 1024,
            ),
            onDismiss = {},
        )
    }
}
