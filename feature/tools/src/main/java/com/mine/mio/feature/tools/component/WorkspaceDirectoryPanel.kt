package com.mine.mio.feature.tools.component

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.mine.mio.core.designsystem.component.CenteredLoadingIndicator
import com.mine.mio.core.designsystem.component.EmptyStateHint
import com.mine.mio.core.designsystem.component.LoadableListContent
import com.mine.mio.core.designsystem.component.rememberDelayedLoading
import com.mine.mio.core.designsystem.icon.AppIcons
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.textColors
import com.mine.mio.core.model.HostDirectoryEntry
import com.mine.mio.core.model.HostDirectoryListing
import com.mine.mio.core.model.HostDirectoryRoot
import com.mine.mio.core.model.HostDirectoryRoots
import com.mine.mio.feature.tools.R
import com.mine.mio.feature.tools.SessionLocalToolsViewModel.DirectoryPickerState

private val PanelWidth = 328.dp
private val HeaderHeight = 46.dp
private val HeaderButtonSize = 32.dp
private val HeaderIconSize = 18.dp
private val ListFixedHeight = 256.dp
private val RowHorizontal = 14.dp
private val RowVertical = 10.dp
private val RowIconSize = 18.dp
private val RowChevronSize = 16.dp
private val BadgeCorner = 999.dp
private val BadgeHorizontal = 7.dp
private val BadgeVertical = 2.dp
private val FooterHorizontal = 12.dp
private val FooterVertical = 8.dp
private val FooterButtonHeight = 36.dp
private val ProgressSize = 22.dp
private val ProgressStroke = 2.dp
private const val DividerAlpha = 0.45f
private const val DisabledIconAlpha = 0.38f

@Composable
internal fun WorkspaceDirectoryPanel(
    state: DirectoryPickerState,
    changing: Boolean,
    rejected: Boolean,
    onBack: () -> Unit,
    onBrowse: (String) -> Unit,
    onRefresh: () -> Unit,
    onCreateDirectory: (String, () -> Unit) -> Unit,
    onSelect: (String) -> Unit,
    onResetDefault: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    var showCreateDialog by rememberSaveable { mutableStateOf(false) }

    // Android 跳转系统全文件访问设置页返回时自动刷新根列表与当前目录
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        if (!state.roots.hostAccessGranted && state.roots.osName.equals("Android", ignoreCase = true)) {
            onRefresh()
        }
    }

    WorkspaceDirectoryPanelContent(
        state = state,
        changing = changing,
        rejected = rejected,
        onBack = onBack,
        onBrowse = onBrowse,
        onRefresh = onRefresh,
        onNewFolderClick = { showCreateDialog = true },
        onGrantStorage = { openAndroidStorageSettings(context) },
        onSelect = onSelect,
        onResetDefault = onResetDefault,
        modifier = modifier,
    )

    if (showCreateDialog) {
        CreateFolderDialog(
            creating = state.creating,
            onConfirm = { name -> onCreateDirectory(name) { showCreateDialog = false } },
            onDismiss = { if (!state.creating) showCreateDialog = false },
        )
    }
}

@Composable
private fun WorkspaceDirectoryPanelContent(
    state: DirectoryPickerState,
    changing: Boolean,
    rejected: Boolean,
    onBack: () -> Unit,
    onBrowse: (String) -> Unit,
    onRefresh: () -> Unit,
    onNewFolderClick: () -> Unit,
    onGrantStorage: () -> Unit,
    onSelect: (String) -> Unit,
    onResetDefault: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val currentPath = state.listing.currentPath
    val switchableRoots = remember(state.roots.roots, currentPath) {
        filterSwitchableRoots(state.roots.roots, currentPath)
    }
    val dividerColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = DividerAlpha)
    val slowLoading = rememberDelayedLoading(state.loading)

    Column(modifier = modifier.width(PanelWidth)) {
        DirectoryPanelHeader(
            canCreate = state.listing.canCreate && !changing && !slowLoading,
            changing = changing,
            onBack = onBack,
            onNewFolderClick = onNewFolderClick,
            onRefresh = onRefresh,
        )
        HorizontalDivider(color = dividerColor)
        DirectoryBreadcrumbBar(
            currentPath = currentPath,
            onSelectPath = onBrowse,
        )
        if (switchableRoots.isNotEmpty()) {
            DirectoryRootSwitcher(
                roots = switchableRoots,
                currentPath = currentPath,
                onSelectRoot = { root ->
                    if (root.accessible) onBrowse(root.path) else onGrantStorage()
                },
            )
        }
        if (!state.roots.hostAccessGranted && !state.roots.permissionHint.isNullOrBlank()) {
            StoragePermissionBanner(
                hint = state.roots.permissionHint!!,
                onGrant = onGrantStorage,
            )
        }
        val errorText = when {
            rejected -> stringResource(R.string.tools_workspace_directory_invalid)
            !state.error.isNullOrBlank() -> state.error
            else -> null
        }
        HorizontalDivider(color = dividerColor)
        DirectoryEntryList(
            loaded = state.loaded,
            entries = state.listing.entries,
            errorText = errorText,
            onOpen = onBrowse,
        )
        HorizontalDivider(color = dividerColor)
        DirectoryPanelFooter(
            changing = changing,
            canSelect = !changing && !slowLoading && currentPath.isNotBlank() && state.error == null,
            onResetDefault = onResetDefault,
            onSelectHere = { onSelect(currentPath) },
        )
    }
}

@Composable
private fun DirectoryPanelHeader(
    canCreate: Boolean,
    changing: Boolean,
    onBack: () -> Unit,
    onNewFolderClick: () -> Unit,
    onRefresh: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(HeaderHeight)
            .padding(horizontal = Dimens.spacingS),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        HeaderIconAction(
            icon = AppIcons.Back,
            contentDescription = stringResource(R.string.settings_back),
            enabled = !changing,
            onClick = onBack,
        )
        Spacer(Modifier.width(Dimens.spacingXs))
        Text(
            text = stringResource(R.string.tools_workspace_directory),
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.textColors.primary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        HeaderIconAction(
            icon = AppIcons.Add,
            contentDescription = stringResource(R.string.tools_workspace_directory_new_folder),
            enabled = canCreate,
            onClick = onNewFolderClick,
        )
        HeaderIconAction(
            icon = AppIcons.Refresh,
            contentDescription = stringResource(R.string.tools_workspace_directory_refresh),
            enabled = !changing,
            onClick = onRefresh,
        )
    }
}

@Composable
private fun HeaderIconAction(
    icon: ImageVector,
    contentDescription: String,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .size(HeaderButtonSize)
            .clip(CircleShape)
            .clickable(enabled = enabled, onClick = onClick),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = if (enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurface.copy(alpha = DisabledIconAlpha),
            modifier = Modifier.size(HeaderIconSize),
        )
    }
}

// 固定高度内容区（ListFixedHeight）：报错文案直接收进固定盒内渲染，
// 无论在有内容/空目录/无权限目录间怎么切换，底栏按钮 0px 跳动。
@Composable
private fun DirectoryEntryList(
    loaded: Boolean,
    entries: List<HostDirectoryEntry>,
    errorText: String?,
    onOpen: (String) -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .height(ListFixedHeight),
    ) {
        if (errorText != null && entries.isNotEmpty()) {
            Text(
                text = errorText,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.textColors.danger,
                modifier = Modifier.padding(horizontal = RowHorizontal, vertical = Dimens.spacingXs),
            )
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
            contentAlignment = Alignment.TopCenter,
        ) {
            LoadableListContent(
                loaded = loaded,
                isEmpty = entries.isEmpty(),
                emptyText = errorText ?: stringResource(R.string.tools_workspace_directory_empty),
                modifier = Modifier.fillMaxSize(),
                skeleton = {
                    CenteredLoadingIndicator(
                        modifier = Modifier.fillMaxSize(),
                        size = ProgressSize,
                        strokeWidth = ProgressStroke,
                    )
                },
                emptyContent = {
                    Box(
                        modifier = Modifier.fillMaxSize(),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (errorText != null) {
                            Text(
                                text = errorText,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.textColors.danger,
                                modifier = Modifier.padding(Dimens.spacingL),
                            )
                        } else {
                            EmptyStateHint(
                                text = stringResource(R.string.tools_workspace_directory_empty),
                                modifier = Modifier.fillMaxWidth().padding(Dimens.spacingL),
                            )
                        }
                    }
                },
            ) {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(vertical = Dimens.spacingXs),
                ) {
                    items(entries, key = { it.path }) { entry ->
                        DirectoryEntryRow(entry = entry, onOpen = { onOpen(entry.path) })
                    }
                }
            }
        }
    }
}

@Composable
private fun DirectoryEntryRow(
    entry: HostDirectoryEntry,
    onOpen: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onOpen)
            .padding(horizontal = RowHorizontal, vertical = RowVertical),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Dimens.spacingM),
    ) {
        Icon(
            imageVector = AppIcons.Workenv_Folder,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(RowIconSize),
        )
        Text(
            text = entry.name,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.textColors.primary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        if (entry.hasProjectInstructions) {
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(BadgeCorner))
                    .background(MaterialTheme.colorScheme.primaryContainer)
                    .padding(horizontal = BadgeHorizontal, vertical = BadgeVertical),
            ) {
                Text(
                    text = stringResource(R.string.tools_workspace_directory_project_badge),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                )
            }
        }
        Icon(
            imageVector = AppIcons.Chevron_Right,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(RowChevronSize),
        )
    }
}

@Composable
private fun DirectoryPanelFooter(
    changing: Boolean,
    canSelect: Boolean,
    onResetDefault: () -> Unit,
    onSelectHere: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = FooterHorizontal, vertical = FooterVertical),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        TextButton(onClick = onResetDefault, enabled = !changing) {
            Text(
                text = stringResource(R.string.tools_workspace_directory_reset),
                color = MaterialTheme.textColors.secondary,
            )
        }
        Button(
            onClick = onSelectHere,
            enabled = canSelect,
            modifier = Modifier.height(FooterButtonHeight),
            contentPadding = PaddingValues(horizontal = Dimens.spacingL),
        ) {
            Text(
                text = stringResource(
                    if (changing) R.string.tools_workspace_changing
                    else R.string.tools_workspace_directory_select_here,
                ),
                style = MaterialTheme.typography.labelLarge,
            )
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun WorkspaceDirectoryPanelPreview() {
    MioTheme {
        WorkspaceDirectoryPanelContent(
            state = DirectoryPickerState(
                loaded = true,
                roots = HostDirectoryRoots(
                    osName = "Linux",
                    defaultPath = "/home/ubuntu/workspace",
                    roots = listOf(
                        HostDirectoryRoot("default", "默认工作目录", "/home/ubuntu/workspace", isDefault = true),
                    ),
                    hostAccessGranted = true,
                ),
                listing = HostDirectoryListing(
                    currentPath = "/home/ubuntu/workspace",
                    parentPath = "/home/ubuntu",
                    entries = listOf(
                        HostDirectoryEntry("demo-app", "/home/ubuntu/workspace/demo-app", hasProjectInstructions = true),
                        HostDirectoryEntry("notes", "/home/ubuntu/workspace/notes"),
                    ),
                ),
            ),
            changing = false,
            rejected = false,
            onBack = {},
            onBrowse = {},
            onRefresh = {},
            onNewFolderClick = {},
            onGrantStorage = {},
            onSelect = {},
            onResetDefault = {},
        )
    }
}
