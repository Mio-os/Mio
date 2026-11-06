package com.mine.minechat.feature.workenv.component

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.mine.minechat.core.designsystem.component.EmptyStateHint
import com.mine.minechat.core.designsystem.component.EntityCard
import com.mine.minechat.core.designsystem.icon.AppIcons
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.designsystem.theme.textColors
import com.mine.minechat.core.model.WorkEnvFileEntry
import com.mine.minechat.feature.workenv.R
import com.mine.minechat.feature.workenv.formatWorkEnvBytes

// 本文件私有尺寸（页面级不进 theme/Dimens）
private val entryIconSize = 20.dp

// 文件页签：面包屑（分段可点回跳，-1 = 根）+ 条目列表。
// 目录下钻 / 文件进预览 / 三点转动作弹层；空目录仍显示面包屑。
@Composable
internal fun WorkEnvFilesTab(
    breadcrumb: List<String>,
    entries: List<WorkEnvFileEntry>,
    onEntryClick: (WorkEnvFileEntry) -> Unit,
    onBreadcrumbClick: (Int) -> Unit,
    onEntryMore: (WorkEnvFileEntry) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier.fillMaxWidth()) {
        WorkEnvBreadcrumb(breadcrumb = breadcrumb, onBreadcrumbClick = onBreadcrumbClick)
        if (entries.isEmpty()) {
            EmptyStateHint(
                text = stringResource(R.string.workenv_files_empty),
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(bottom = Dimens.segmentTabClearance),
                verticalArrangement = Arrangement.spacedBy(Dimens.spacingS),
            ) {
                entries.forEach { entry ->
                    EntityCard(
                        title = entry.name,
                        subtitle = if (entry.isDirectory) null else formatWorkEnvBytes(entry.sizeBytes),
                        onClick = { onEntryClick(entry) },
                        onMore = { onEntryMore(entry) },
                        leading = {
                            Icon(
                                imageVector = if (entry.isDirectory) AppIcons.Workenv_Folder else AppIcons.Workenv_File,
                                contentDescription = null,
                                modifier = Modifier.size(entryIconSize),
                            )
                        },
                    )
                }
            }
        }
    }
}

// 面包屑 = 容器绝对路径，分段可点：根斜杠恒显示可点回根，末段为当前目录不可点。
@Composable
private fun WorkEnvBreadcrumb(
    breadcrumb: List<String>,
    onBreadcrumbClick: (Int) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(bottom = Dimens.spacingS),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // 根斜杠恒显示可点回根；子段不补前导斜杠，避免拼出「//」。
        Text(
            text = "/",
            style = MaterialTheme.typography.labelLarge,
            color = if (breadcrumb.isEmpty()) {
                MaterialTheme.colorScheme.onSurface
            } else {
                MaterialTheme.colorScheme.primary
            },
            modifier = Modifier.clickable(enabled = breadcrumb.isNotEmpty()) { onBreadcrumbClick(-1) },
        )
        // 子段：首段贴根斜杠，后续段各自前缀 `/`
        breadcrumb.forEachIndexed { index, name ->
            val isLast = index == breadcrumb.lastIndex
            if (index > 0) {
                Text(
                    text = "/",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.textColors.secondary,
                )
            }
            Text(
                text = name,
                style = MaterialTheme.typography.labelLarge,
                color = if (isLast) {
                    MaterialTheme.colorScheme.onSurface
                } else {
                    MaterialTheme.colorScheme.primary
                },
                modifier = Modifier.clickable(enabled = !isLast) { onBreadcrumbClick(index) },
            )
        }
    }
    }

@Preview(showBackground = true)
@Composable
private fun WorkEnvFilesTabPreview() {
    MineChatTheme {
        WorkEnvFilesTab(
            breadcrumb = listOf("docs"),
            entries = listOf(
                WorkEnvFileEntry(name = "设定", relPath = "docs/设定", isDirectory = true),
                WorkEnvFileEntry(name = "大纲.md", relPath = "docs/大纲.md", isDirectory = false, sizeBytes = 12 * 1024),
                WorkEnvFileEntry(name = "notes.txt", relPath = "docs/notes.txt", isDirectory = false, sizeBytes = 512),
            ),
            onEntryClick = {},
            onBreadcrumbClick = {},
            onEntryMore = {},
            modifier = Modifier
                .fillMaxWidth()
                .height(320.dp)
                .padding(Dimens.spacingL),
        )
    }
}
