package com.mine.mio.feature.tools.component

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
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
import com.mine.mio.core.designsystem.component.EmptyStateHint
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
private val ListMinHeight = 160.dp
private val ListMaxHeight = 256.dp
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
    val switchableRoots = remember(state.roots.roots) { filterSwitchableRoots(state.roots.roots) }
    val dividerColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = DividerAlpha)

    Column(modifier = modifier.width(PanelWidth)) {
        DirectoryPanelHeader(
            canCreate = state.listing.canCreate && !changing && !state.loading,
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
        if (errorText != null) {
            Text(
                text = errorText,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.textColors.danger,
                modifier = Modifier.padding(horizontal = RowHorizontal, vertical = Dimens.spacingXs),
            )
        }
        HorizontalDivider(color = dividerColor)
        DirectoryEntryList(
            loading = state.loading,
            entries = state.listing.entries,
            onOpen = onBrowse,
        )
        HorizontalDivider(color = dividerColor)
        DirectoryPanelFooter(
            changing = changing,
            canSelect = !changing && !state.loading && currentPath.isNotBlank() && state.error == null,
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

@Composable
private fun DirectoryEntryList(
    loading: Boolean,
    entries: List<HostDirectoryEntry>,
    onOpen: (String) -> Unit,
) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = ListMinHeight, max = ListMaxHeight),
        contentAlignment = Alignment.Center,
    ) {
        when {
            loading && entries.isEmpty() -> {
                CircularProgressIndicator(
                    modifier = Modifier.size(ProgressSize),
                    strokeWidth = ProgressStroke,
                )
            }
            entries.isEmpty() -> {
                EmptyStateHint(
                    text = stringResource(R.string.tools_workspace_directory_empty),
                    modifier = Modifier.fillMaxWidth().padding(Dimens.spacingL),
                )
            }
            else -> {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .align(Alignment.TopCenter),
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
