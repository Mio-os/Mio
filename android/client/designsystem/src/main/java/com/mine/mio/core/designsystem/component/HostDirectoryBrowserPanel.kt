package com.mine.mio.core.designsystem.component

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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.mine.mio.core.designsystem.R
import com.mine.mio.core.designsystem.icon.LocalMioIconPack
import com.mine.mio.core.designsystem.icon.MioIconKey
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.mioBaselines
import com.mine.mio.core.designsystem.theme.mioBorders
import com.mine.mio.core.designsystem.theme.mioControls
import com.mine.mio.core.designsystem.theme.mioIcons
import com.mine.mio.core.designsystem.theme.mioSpacing
import com.mine.mio.core.designsystem.theme.styleColors
import com.mine.mio.core.designsystem.theme.textColors
import com.mine.mio.core.model.HostDirectoryEntry
import com.mine.mio.core.model.HostDirectoryListing
import com.mine.mio.core.model.HostDirectoryRoot
import com.mine.mio.core.model.HostDirectoryRoots

// 全应用统一的宿主机目录/文件浏览面板（B 类纯业务模板，零样式硬编码）。
@Composable
fun HostDirectoryBrowserPanel(
    title: String,
    loaded: Boolean,
    loading: Boolean,
    creating: Boolean,
    roots: HostDirectoryRoots,
    listing: HostDirectoryListing,
    errorText: String?,
    onBrowse: (String) -> Unit,
    onRefresh: () -> Unit,
    onCreateDirectory: (String, () -> Unit) -> Unit,
    modifier: Modifier = Modifier,
    panelWidth: Dp? = MaterialTheme.mioBaselines.dialogMinWidth + MaterialTheme.mioBaselines.avatarSize,
    listHeight: Dp = MaterialTheme.mioBaselines.dialogMinWidth - MaterialTheme.mioSpacing.l,
    emptyText: String = stringResource(R.string.common_empty),
    onBack: (() -> Unit)? = null,
    onFileClick: ((HostDirectoryEntry) -> Unit)? = null,
    isRemoteHost: Boolean = false,
    onRequestHostPermission: (() -> Unit)? = null,
    topContent: (@Composable () -> Unit)? = null,
    footer: (@Composable () -> Unit)? = null,
) {
    val context = LocalContext.current
    var showCreateDialog by rememberSaveable { mutableStateOf(false) }
    val canOpenLocalAndroidSettings = !isRemoteHost && roots.osName.equals("Android", ignoreCase = true)
    val grantAction: (() -> Unit)? = onRequestHostPermission
        ?: if (canOpenLocalAndroidSettings) ({ openAndroidAllFilesSettings(context) }) else null

    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        if (!roots.hostAccessGranted && canOpenLocalAndroidSettings) {
            onRefresh()
        }
    }

    val currentPath = listing.currentPath
    val switchableRoots = remember(roots.roots, currentPath) {
        filterSwitchableHostRoots(roots.roots, currentPath)
    }
    val slowLoading = rememberDelayedLoading(loading)
    val panelModifier = if (panelWidth != null) modifier.widthIn(max = panelWidth).fillMaxWidth() else modifier.fillMaxWidth()

    Column(modifier = panelModifier) {
        DirectoryBrowserHeader(
            title = title,
            canCreate = listing.canCreate && !creating && !slowLoading,
            onBack = onBack,
            onNewFolderClick = { showCreateDialog = true },
            onRefresh = onRefresh,
        )
        MioDivider()
        if (topContent != null) {
            topContent()
            MioDivider()
        }
        HostDirectoryBreadcrumbBar(
            currentPath = currentPath,
            onSelectPath = onBrowse,
        )
        if (switchableRoots.isNotEmpty()) {
            HostDirectoryRootSwitcher(
                roots = switchableRoots,
                currentPath = currentPath,
                onSelectRoot = { root ->
                    if (root.accessible) onBrowse(root.path) else grantAction?.invoke()
                },
            )
        }
        if (!roots.hostAccessGranted && !roots.permissionHint.isNullOrBlank()) {
            HostStoragePermissionBanner(
                hint = roots.permissionHint!!,
                onGrant = grantAction,
            )
        }
        MioDivider()
        DirectoryBrowserList(
            loaded = loaded,
            entries = listing.entries,
            errorText = errorText,
            emptyText = emptyText,
            listHeight = listHeight,
            onOpenDir = onBrowse,
            onOpenFile = onFileClick,
        )
        if (footer != null) {
            MioDivider()
            footer()
        }
    }

    if (showCreateDialog) {
        HostCreateFolderDialog(
            creating = creating,
            onConfirm = { name -> onCreateDirectory(name) { showCreateDialog = false } },
            onDismiss = { if (!creating) showCreateDialog = false },
        )
    }
}

@Composable
private fun DirectoryBrowserHeader(
    title: String,
    canCreate: Boolean,
    onBack: (() -> Unit)?,
    onNewFolderClick: () -> Unit,
    onRefresh: () -> Unit,
) {
    val iconPack = LocalMioIconPack.current
    val spacing = MaterialTheme.mioSpacing
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = MaterialTheme.mioBaselines.touchTargetMin)
            .padding(horizontal = spacing.s),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (onBack != null) {
            HeaderIconAction(
                icon = iconPack.resolve(MioIconKey.Back),
                contentDescription = stringResource(R.string.dir_browser_back),
                enabled = true,
                onClick = onBack,
            )
            Spacer(Modifier.width(spacing.xs))
        } else {
            Spacer(Modifier.width(spacing.s))
        }
        Text(
            text = title,
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.textColors.primary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        HeaderIconAction(
            icon = iconPack.resolve(MioIconKey.Add),
            contentDescription = stringResource(R.string.dir_browser_new_folder),
            enabled = canCreate,
            onClick = onNewFolderClick,
        )
        HeaderIconAction(
            icon = iconPack.resolve(MioIconKey.Refresh),
            contentDescription = stringResource(R.string.dir_browser_refresh),
            enabled = true,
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
    MioIconButton(
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier.size(MaterialTheme.mioControls.heightSm),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            modifier = Modifier.size(MaterialTheme.mioIcons.smMd),
        )
    }
}

@Composable
private fun DirectoryBrowserList(
    loaded: Boolean,
    entries: List<HostDirectoryEntry>,
    errorText: String?,
    emptyText: String,
    listHeight: Dp,
    onOpenDir: (String) -> Unit,
    onOpenFile: ((HostDirectoryEntry) -> Unit)?,
) {
    val spacing = MaterialTheme.mioSpacing
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .height(listHeight),
    ) {
        if (errorText != null && entries.isNotEmpty()) {
            Text(
                text = errorText,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.textColors.danger,
                modifier = Modifier.padding(horizontal = spacing.m, vertical = spacing.xs),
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
                emptyText = errorText ?: emptyText,
                modifier = Modifier.fillMaxSize(),
                skeleton = {
                    CenteredLoadingIndicator(
                        modifier = Modifier.fillMaxSize(),
                        size = MaterialTheme.mioIcons.lg,
                        strokeWidth = MaterialTheme.mioBorders.strong,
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
                                modifier = Modifier.padding(spacing.l),
                            )
                        } else {
                            EmptyStateHint(
                                text = emptyText,
                                modifier = Modifier.fillMaxWidth().padding(spacing.l),
                            )
                        }
                    }
                },
            ) {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(vertical = spacing.xs),
                ) {
                    items(entries, key = { it.path }) { entry ->
                        DirectoryBrowserEntryRow(
                            entry = entry,
                            onClick = {
                                if (entry.isDirectory) onOpenDir(entry.path)
                                else onOpenFile?.invoke(entry)
                            },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun DirectoryBrowserEntryRow(
    entry: HostDirectoryEntry,
    onClick: () -> Unit,
) {
    val iconPack = LocalMioIconPack.current
    val spacing = MaterialTheme.mioSpacing
    val icons = MaterialTheme.mioIcons
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = spacing.m, vertical = spacing.compact),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(spacing.m),
    ) {
        Icon(
            imageVector = iconPack.resolve(if (entry.isDirectory) MioIconKey.Folder else MioIconKey.File),
            contentDescription = null,
            tint = if (entry.isDirectory) MaterialTheme.styleColors.colorScheme.primary else MaterialTheme.styleColors.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(icons.smMd),
        )
        Text(
            text = entry.name,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.textColors.primary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        if (entry.isDirectory) {
            if (entry.hasProjectInstructions) {
                MioBadge(
                    text = stringResource(R.string.dir_browser_project_badge),
                    pill = true,
                )
            }
            Icon(
                imageVector = iconPack.resolve(MioIconKey.ChevronRight),
                contentDescription = null,
                tint = MaterialTheme.styleColors.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(icons.sm),
            )
        } else {
            Text(
                text = formatFileSize(entry.sizeBytes),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.textColors.secondary,
                maxLines = 1,
            )
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun HostDirectoryBrowserPanelPreview() {
    MioTheme {
        HostDirectoryBrowserPanel(
            title = "工作目录",
            loaded = true,
            loading = false,
            creating = false,
            roots = HostDirectoryRoots(
                osName = "Android",
                defaultPath = "/storage/emulated/0/Mio",
                roots = listOf(HostDirectoryRoot("default", "默认工作目录", "/storage/emulated/0/Mio", isDefault = true)),
                hostAccessGranted = true,
            ),
            listing = HostDirectoryListing(
                currentPath = "/storage/emulated/0/Mio",
                entries = listOf(
                    HostDirectoryEntry("demo-app", "/storage/emulated/0/Mio/demo-app", isDirectory = true, hasProjectInstructions = true),
                    HostDirectoryEntry("README.md", "/storage/emulated/0/Mio/README.md", isDirectory = false, sizeBytes = 4096),
                ),
            ),
            errorText = null,
            onBrowse = {},
            onRefresh = {},
            onCreateDirectory = { _, _ -> },
            onBack = {},
            onFileClick = {},
        )
    }
}
