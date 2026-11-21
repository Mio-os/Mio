package com.mine.minechat.core.designsystem.component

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
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.mine.minechat.core.designsystem.icon.AppIcons
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.designsystem.theme.textColors

private val entryIconSize = 20.dp
private val noListBottomPadding = 0.dp

// entrySizeBytes 返回 null 表示目录。面包屑回调的 -1 表示根目录。
@Composable
fun <T> FileBrowser(
    rootLabel: String,
    breadcrumb: List<String>,
    entries: List<T>,
    entryName: (T) -> String,
    entrySizeBytes: (T) -> Long?,
    emptyText: String,
    onBreadcrumbClick: (Int) -> Unit,
    onEntryClick: (T) -> Unit,
    onEntryMore: (T) -> Unit,
    modifier: Modifier = Modifier,
    listBottomPadding: Dp = noListBottomPadding,
) {
    Column(modifier = modifier.fillMaxWidth()) {
        FileBreadcrumb(rootLabel, breadcrumb, onBreadcrumbClick)
        if (entries.isEmpty()) {
            EmptyStateHint(text = emptyText, modifier = Modifier.fillMaxSize())
        } else {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(bottom = listBottomPadding),
                verticalArrangement = Arrangement.spacedBy(Dimens.spacingS),
            ) {
                entries.forEach { entry ->
                    FileBrowserCard(
                        name = entryName(entry),
                        sizeBytes = entrySizeBytes(entry),
                        onClick = { onEntryClick(entry) },
                        onMore = { onEntryMore(entry) },
                    )
                }
            }
        }
    }
}

@Composable
private fun FileBreadcrumb(
    rootLabel: String,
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
        BreadcrumbSegment(rootLabel, isCurrent = breadcrumb.isEmpty()) { onBreadcrumbClick(-1) }
        breadcrumb.forEachIndexed { index, name ->
            if (index > 0 || rootLabel != "/") {
                Text(
                    text = "/",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.textColors.secondary,
                )
            }
            BreadcrumbSegment(name, isCurrent = index == breadcrumb.lastIndex) { onBreadcrumbClick(index) }
        }
    }
}

@Composable
private fun BreadcrumbSegment(label: String, isCurrent: Boolean, onClick: () -> Unit) {
    Text(
        text = label,
        style = MaterialTheme.typography.labelLarge,
        color = if (isCurrent) MaterialTheme.textColors.primary else MaterialTheme.textColors.link,
        modifier = Modifier.clickable(enabled = !isCurrent, onClick = onClick),
    )
}

@Composable
private fun FileBrowserCard(name: String, sizeBytes: Long?, onClick: () -> Unit, onMore: () -> Unit) {
    EntityCard(
        title = name,
        subtitle = sizeBytes?.let(::formatFileSize),
        onClick = onClick,
        onMore = onMore,
        leading = {
            Icon(
                imageVector = if (sizeBytes == null) AppIcons.Workenv_Folder else AppIcons.Workenv_File,
                contentDescription = null,
                modifier = Modifier.size(entryIconSize),
            )
        },
    )
}

fun formatFileSize(bytes: Long): String = when {
    bytes < 1024 -> "$bytes B"
    bytes < 1024 * 1024 -> "${bytes / 1024} KB"
    else -> String.format("%.1f MB", bytes / (1024.0 * 1024.0))
}

@Preview(showBackground = true)
@Composable
private fun FileBrowserPreview() {
    MineChatTheme {
        FileBrowser(
            rootLabel = "技能",
            breadcrumb = listOf("references"),
            entries = listOf("examples" to null, "notes.md" to 512L),
            entryName = { it.first },
            entrySizeBytes = { it.second },
            emptyText = "此文件夹为空",
            onBreadcrumbClick = {},
            onEntryClick = {},
            onEntryMore = {},
            modifier = Modifier.height(240.dp).padding(Dimens.spacingL),
        )
    }
}
