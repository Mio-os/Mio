package com.mine.mio.feature.tools.component

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.mine.mio.core.designsystem.component.EditorTextField
import com.mine.mio.core.designsystem.component.EntityCard
import com.mine.mio.core.designsystem.icon.AppIcons
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.model.HostDirectoryEntry
import com.mine.mio.core.model.HostDirectoryListing
import com.mine.mio.core.model.HostDirectoryRoot
import com.mine.mio.core.model.HostDirectoryRoots
import com.mine.mio.feature.tools.R
import com.mine.mio.feature.tools.SessionLocalToolsViewModel.DirectoryPickerState

private val SheetListMinHeight = 200.dp
private val SheetListMaxHeight = 360.dp
private val ActionIconSize = 20.dp
private val FolderIconSize = 22.dp
private val ChevronIconSize = 18.dp
private val ProgressSize = 24.dp
private val ItemGroupSpacing = 2.dp
private val BannerCorner = 14.dp

@Composable
internal fun WorkspaceDirectorySheet(
    state: DirectoryPickerState,
    changing: Boolean,
    rejected: Boolean,
    onBrowse: (String) -> Unit,
    onUp: () -> Unit,
    onRefresh: () -> Unit,
    onCreateDirectory: (String, () -> Unit) -> Unit,
    onSelect: (String) -> Unit,
    onResetDefault: () -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var showCreateDialog by rememberSaveable { mutableStateOf(false) }

    // Android 跳转系统全文件访问设置页返回时自动刷新根列表与当前目录
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        if (!state.roots.hostAccessGranted && state.roots.osName.equals("Android", ignoreCase = true)) {
            onRefresh()
        }
    }

    ModalBottomSheet(
        onDismissRequest = { if (!changing) onDismiss() },
        sheetState = sheetState,
    ) {
        WorkspaceDirectorySheetContent(
            state = state,
            changing = changing,
            rejected = rejected,
            onBrowse = onBrowse,
            onUp = onUp,
            onRefresh = onRefresh,
            onNewFolderClick = { showCreateDialog = true },
            onGrantStorage = { openAndroidStorageSettings(context) },
            onSelect = onSelect,
            onResetDefault = onResetDefault,
            onDismiss = onDismiss,
        )
    }

    if (showCreateDialog) {
        CreateFolderDialog(
            creating = state.creating,
            onConfirm = { name -> onCreateDirectory(name) { showCreateDialog = false } },
            onDismiss = { if (!state.creating) showCreateDialog = false },
        )
    }
}

@Composable
private fun WorkspaceDirectorySheetContent(
    state: DirectoryPickerState,
    changing: Boolean,
    rejected: Boolean,
    onBrowse: (String) -> Unit,
    onUp: () -> Unit,
    onRefresh: () -> Unit,
    onNewFolderClick: () -> Unit,
    onGrantStorage: () -> Unit,
    onSelect: (String) -> Unit,
    onResetDefault: () -> Unit,
    onDismiss: () -> Unit,
) {
    val currentPath = state.listing.currentPath
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(horizontal = Dimens.spacingL)
            .padding(bottom = Dimens.spacingL),
        verticalArrangement = Arrangement.spacedBy(Dimens.spacingM),
    ) {
        DirectorySheetHeader(
            osName = state.roots.osName,
            changing = changing,
            onDismiss = onDismiss,
        )
        if (state.roots.roots.isNotEmpty()) {
            DirectoryRootChips(
                roots = state.roots.roots,
                currentPath = currentPath,
                onSelectRoot = { root ->
                    if (root.accessible) onBrowse(root.path) else onGrantStorage()
                },
            )
        }
        DirectoryPathBar(
            currentPath = currentPath,
            canGoUp = state.listing.parentPath != null,
            canCreate = state.listing.canCreate && !changing && !state.loading,
            onUp = onUp,
            onRefresh = onRefresh,
            onNewFolderClick = onNewFolderClick,
        )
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
                color = MaterialTheme.colorScheme.error,
            )
        }
        DirectoryEntryList(
            loading = state.loading,
            entries = state.listing.entries,
            onOpen = onBrowse,
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TextButton(onClick = onResetDefault, enabled = !changing) {
                Text(stringResource(R.string.tools_workspace_directory_reset))
            }
            Button(
                onClick = { onSelect(currentPath) },
                enabled = !changing && !state.loading && currentPath.isNotBlank() && state.error == null,
            ) {
                Text(
                    stringResource(
                        if (changing) R.string.tools_workspace_changing
                        else R.string.tools_workspace_directory_select_here,
                    ),
                )
            }
        }
    }
}

@Composable
private fun DirectorySheetHeader(
    osName: String,
    changing: Boolean,
    onDismiss: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = stringResource(R.string.tools_workspace_directory),
            style = MaterialTheme.typography.titleMedium,
        )
        if (osName.isNotBlank()) {
            Spacer(Modifier.width(Dimens.spacingS))
            Surface(
                shape = MaterialTheme.shapes.small,
                color = MaterialTheme.colorScheme.secondaryContainer,
            ) {
                Text(
                    text = osName,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                    modifier = Modifier.padding(horizontal = Dimens.spacingS, vertical = Dimens.spacingXs),
                )
            }
        }
        Spacer(Modifier.weight(1f))
        IconButton(onClick = onDismiss, enabled = !changing) {
            Icon(
                imageVector = AppIcons.Close,
                contentDescription = stringResource(R.string.tools_workspace_directory_close),
                modifier = Modifier.size(ActionIconSize),
            )
        }
    }
}

@Composable
private fun DirectoryRootChips(
    roots: List<HostDirectoryRoot>,
    currentPath: String,
    onSelectRoot: (HostDirectoryRoot) -> Unit,
) {
    LazyRow(
        horizontalArrangement = Arrangement.spacedBy(Dimens.spacingS),
        contentPadding = PaddingValues(vertical = Dimens.spacingXs),
    ) {
        items(roots, key = { "${it.id}:${it.path}" }) { root ->
            val selected = currentPath.equals(root.path, ignoreCase = true) ||
                currentPath.startsWith(root.path.trimEnd('/') + "/", ignoreCase = true)
            FilterChip(
                selected = selected && root.accessible,
                onClick = { onSelectRoot(root) },
                label = { Text(root.label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
            )
        }
    }
}

@Composable
private fun DirectoryPathBar(
    currentPath: String,
    canGoUp: Boolean,
    canCreate: Boolean,
    onUp: () -> Unit,
    onRefresh: () -> Unit,
    onNewFolderClick: () -> Unit,
) {
    Surface(
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = Dimens.spacingS, vertical = Dimens.spacingXs),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onUp, enabled = canGoUp) {
                Icon(
                    imageVector = AppIcons.Back,
                    contentDescription = stringResource(R.string.tools_workspace_directory_up),
                    modifier = Modifier.size(ActionIconSize),
                )
            }
            Text(
                text = currentPath.ifBlank { "/" },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            IconButton(onClick = onRefresh) {
                Icon(
                    imageVector = AppIcons.Refresh,
                    contentDescription = stringResource(R.string.tools_workspace_directory_refresh),
                    modifier = Modifier.size(ActionIconSize),
                )
            }
            IconButton(onClick = onNewFolderClick, enabled = canCreate) {
                Icon(
                    imageVector = AppIcons.Add,
                    contentDescription = stringResource(R.string.tools_workspace_directory_new_folder),
                    modifier = Modifier.size(ActionIconSize),
                )
            }
        }
    }
}

@Composable
private fun StoragePermissionBanner(
    hint: String,
    onGrant: () -> Unit,
) {
    Surface(
        shape = androidx.compose.foundation.shape.RoundedCornerShape(BannerCorner),
        color = MaterialTheme.colorScheme.tertiaryContainer,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = Dimens.spacingM, vertical = Dimens.spacingS),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Dimens.spacingS),
        ) {
            Text(
                text = hint,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onTertiaryContainer,
                modifier = Modifier.weight(1f),
            )
            TextButton(onClick = onGrant) {
                Text(stringResource(R.string.tools_workspace_directory_grant_storage))
            }
        }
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
            .heightIn(min = SheetListMinHeight, max = SheetListMaxHeight),
    ) {
        when {
            loading -> CircularProgressIndicator(
                modifier = Modifier
                    .size(ProgressSize)
                    .align(Alignment.Center),
            )
            entries.isEmpty() -> Text(
                text = stringResource(R.string.tools_workspace_directory_empty),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.align(Alignment.Center),
            )
            else -> LazyColumn(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(ItemGroupSpacing),
            ) {
                itemsIndexed(entries, key = { _, e -> e.path }) { index, entry ->
                    EntityCard(
                        title = entry.name,
                        badge = if (entry.hasProjectInstructions) {
                            stringResource(R.string.tools_workspace_directory_project_badge)
                        } else null,
                        leading = {
                            Icon(
                                imageVector = AppIcons.Workenv_Folder,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(FolderIconSize),
                            )
                        },
                        trailing = {
                            Icon(
                                imageVector = AppIcons.Chevron_Right,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(ChevronIconSize),
                            )
                        },
                        grouped = true,
                        isFirst = index == 0,
                        isLast = index == entries.lastIndex,
                        onClick = { onOpen(entry.path) },
                    )
                }
            }
        }
    }
}

@Composable
private fun CreateFolderDialog(
    creating: Boolean,
    onConfirm: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var name by rememberSaveable { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.tools_workspace_directory_new_folder)) },
        text = {
            EditorTextField(
                value = name,
                onValueChange = { name = it },
                label = stringResource(R.string.tools_workspace_directory_new_folder_label),
                enabled = !creating,
            )
        },
        confirmButton = {
            TextButton(
                onClick = { onConfirm(name) },
                enabled = !creating && name.trim().isNotEmpty(),
            ) {
                Text(stringResource(R.string.tools_workspace_apply))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !creating) {
                Text(stringResource(android.R.string.cancel))
            }
        },
    )
}

private fun openAndroidStorageSettings(context: Context) {
    val packageUri = Uri.parse("package:${context.packageName}")
    val candidates = buildList {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            add(Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, packageUri))
            add(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION))
        }
        add(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, packageUri))
    }
    val pm = context.packageManager
    val target = candidates.firstOrNull { it.resolveActivity(pm) != null } ?: candidates.last()
    runCatching { context.startActivity(target) }
}

@Preview(showBackground = true)
@Composable
private fun WorkspaceDirectorySheetPreview() {
    MioTheme {
        WorkspaceDirectorySheetContent(
            state = DirectoryPickerState(
                roots = HostDirectoryRoots(
                    osName = "Linux",
                    defaultPath = "/home/ubuntu/workspace",
                    roots = listOf(
                        HostDirectoryRoot("default", "默认工作目录", "/home/ubuntu/workspace", isDefault = true),
                        HostDirectoryRoot("home", "主目录", "/home/ubuntu"),
                        HostDirectoryRoot("root", "根目录 (/)", "/"),
                    ),
                ),
                listing = HostDirectoryListing(
                    currentPath = "/home/ubuntu/workspace",
                    parentPath = "/home/ubuntu",
                    entries = listOf(
                        HostDirectoryEntry("MineChat", "/home/ubuntu/workspace/MineChat", hasProjectInstructions = true),
                        HostDirectoryEntry("scripts", "/home/ubuntu/workspace/scripts"),
                    ),
                ),
            ),
            changing = false,
            rejected = false,
            onBrowse = {},
            onUp = {},
            onRefresh = {},
            onNewFolderClick = {},
            onGrantStorage = {},
            onSelect = {},
            onResetDefault = {},
            onDismiss = {},
        )
    }
}
