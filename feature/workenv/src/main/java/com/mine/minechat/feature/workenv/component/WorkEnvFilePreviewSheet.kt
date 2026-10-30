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
import androidx.compose.runtime.remember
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

/** 交给 `Text` 排版的字符硬上限（约 200K 字符）：再长也不排，防止主线程爆算。 */
private const val PREVIEW_RENDER_MAX_CHARS = 200_000

/**
 * 文件文本预览弹层（≤512K 头部截断；truncated 时标题下挂提示条报全量大小）。
 * 正文等宽字体 + SelectionContainer 可长按复制；[preview] = null 不渲染。
 *
 * **二进制防线（2026-10-30 用户报障 `bin/arch` 卡死闪退）**：二进制文件现在走「导出 + 系统打开」，
 * 根本不会进本弹层；这里再兜一道——万一有漏网的长文本，**渲染前硬截断**，
 * 因为单个 `Text` 排版超长无换行内容会让主线程爆算（这是当时卡死的直接原因）。
 */
@Composable
internal fun WorkEnvFilePreviewSheet(
    preview: WorkEnvPreview?,
    onDismiss: () -> Unit,
) {
    if (preview == null) return
    // 渲染硬上限：只排前面这一截，其余不交给 Text（防止任何路径的超长串再次拖死主线程）
    val shownText = remember(preview.text) {
        if (preview.text.length <= PREVIEW_RENDER_MAX_CHARS) {
            preview.text
        } else {
            preview.text.substring(0, PREVIEW_RENDER_MAX_CHARS)
        }
    }
    val clipped = preview.text.length > PREVIEW_RENDER_MAX_CHARS
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = Dimens.spacingL)
                .padding(bottom = Dimens.spacingL),
        ) {
            Text(text = preview.fileName, style = MaterialTheme.typography.titleMedium)
            if (clipped) {
                Text(
                    text = stringResource(R.string.workenv_preview_clipped, PREVIEW_RENDER_MAX_CHARS),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(top = Dimens.spacingXs),
                )
            }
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
                    text = shownText,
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
