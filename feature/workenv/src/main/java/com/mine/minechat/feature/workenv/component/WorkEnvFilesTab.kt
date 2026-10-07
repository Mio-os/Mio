package com.mine.minechat.feature.workenv.component

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.FilledTonalButton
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
import com.mine.minechat.core.model.WorkEnvFileEntry
import com.mine.minechat.feature.workenv.R
import com.mine.minechat.feature.workenv.formatWorkEnvBytes

// 本文件私有尺寸（页面级不进 theme/Dimens）
private val entryIconSize = 20.dp
private val importIconSize = 18.dp
private val importTextGap = 4.dp

/**
 * 文件页签：区块头（左面包屑 + 右「导入文件」钮，CustomThemeHeaderRow 同构——2026-10-07
 * 用户拍板；原底部通栏钮与悬浮页签药丸 Z 轴重叠，随迁退役）+ 条目列表。
 * 面包屑横向滚动、点击回跳（-1 = 根）；导入作用于面包屑所示当前目录（同行 = 同作用域）。
 * 目录下钻 / 文件点击进预览 / 三点转删除确认；空目录仍显示区块头（能退得回去、能导入）。
 * [modifier] 由宿主给 weight(1f) 有界高度，空态 EmptyStateHint 在其中双轴居中。
 */
@Composable
internal fun WorkEnvFilesTab(
    breadcrumb: List<String>,
    entries: List<WorkEnvFileEntry>,
    onEntryClick: (WorkEnvFileEntry) -> Unit,
    onBreadcrumbClick: (Int) -> Unit,
    onDeleteRequest: (WorkEnvFileEntry) -> Unit,
    onImportClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = Dimens.spacingS),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Dimens.spacingS),
        ) {
            WorkEnvBreadcrumb(
                breadcrumb = breadcrumb,
                onBreadcrumbClick = onBreadcrumbClick,
                modifier = Modifier.weight(1f),
            )
            FilledTonalButton(onClick = onImportClick) {
                Icon(
                    imageVector = AppIcons.Add,
                    contentDescription = null,
                    modifier = Modifier.size(importIconSize),
                )
                Spacer(Modifier.width(importTextGap))
                Text(stringResource(R.string.workenv_import_files))
            }
        }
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
                        onMore = { onDeleteRequest(entry) },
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

/** 面包屑：「工作区 / a / b」，末段 = 当前目录（onSurface 不可点），祖先段 primary 可点回跳；
 *  宽度约束归宿主（区块头里 weight(1f)），横向滚动自持。 */
@Composable
private fun WorkEnvBreadcrumb(
    breadcrumb: List<String>,
    onBreadcrumbClick: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier.horizontalScroll(rememberScrollState()),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = stringResource(R.string.workenv_breadcrumb_root),
            style = MaterialTheme.typography.labelLarge,
            color = if (breadcrumb.isEmpty()) {
                MaterialTheme.colorScheme.onSurface
            } else {
                MaterialTheme.colorScheme.primary
            },
            modifier = Modifier.clickable(enabled = breadcrumb.isNotEmpty()) { onBreadcrumbClick(-1) },
        )
        breadcrumb.forEachIndexed { index, name ->
            Text(
                text = " / ",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                text = name,
                style = MaterialTheme.typography.labelLarge,
                color = if (index == breadcrumb.lastIndex) {
                    MaterialTheme.colorScheme.onSurface
                } else {
                    MaterialTheme.colorScheme.primary
                },
                modifier = Modifier.clickable(enabled = index != breadcrumb.lastIndex) { onBreadcrumbClick(index) },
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
            onDeleteRequest = {},
            onImportClick = {},
            modifier = Modifier
                .fillMaxWidth()
                .height(320.dp)
                .padding(Dimens.spacingL),
        )
    }
}
