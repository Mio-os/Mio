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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.mine.mio.core.designsystem.R
import com.mine.mio.core.designsystem.icon.LocalMioIconPack
import com.mine.mio.core.designsystem.icon.MioIconKey
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.style.LocalMioStyleKit
import com.mine.mio.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.mio.core.designsystem.theme.style.SurfaceSlot
import com.mine.mio.core.designsystem.theme.style.surface
import com.mine.mio.core.designsystem.theme.textColors
import com.mine.mio.core.model.HostDirectoryEntry
import com.mine.mio.core.model.HostDirectoryListing
import com.mine.mio.core.model.HostDirectoryRoot
import com.mine.mio.core.model.HostDirectoryRoots

private val DefaultPanelWidth = 328.dp
private val HeaderHeight = 46.dp
private val HeaderButtonSize = 32.dp
private val HeaderIconSize = 18.dp
private val DefaultListHeight = 264.dp
private val RowHorizontal = 14.dp
private val RowVertical = 10.dp
private val RowIconSize = 18.dp
private val RowChevronSize = 16.dp
private val BadgeHorizontal = 7.dp
private val BadgeVertical = 2.dp
private val ProgressSize = 22.dp
private val ProgressStroke = 2.dp
private const val DividerAlpha = 0.45f
private const val DisabledIconAlpha = 0.38f

// 全应用统一的宿主机目录/文件浏览面板（供主聊天左上角「工作目录」文件浏览与侧边栏「新建工作区」选目录共用）。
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
    panelWidth: Dp? = DefaultPanelWidth,
    listHeight: Dp = DefaultListHeight,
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

    // 本机 Android 跳转系统全文件访问设置页返回时自动刷新根列表与当前目录（远端节点不误触本机设置）
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        if (!roots.hostAccessGranted && canOpenLocalAndroidSettings) {
            onRefresh()
        }
    }

    val currentPath = listing.currentPath
    val switchableRoots = remember(roots.roots, currentPath) {
        filterSwitchableHostRoots(roots.roots, currentPath)
    }
    val dividerColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = DividerAlpha)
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
        MioDivider(color = dividerColor)
        if (topContent != null) {
            topContent()
            MioDivider(color = dividerColor)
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
        MioDivider(color = dividerColor)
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
            MioDivider(color = dividerColor)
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
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = HeaderHeight)
            .padding(horizontal = Dimens.spacingS),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (onBack != null) {
            HeaderIconAction(
                icon = iconPack.resolve(MioIconKey.Back),
                contentDescription = stringResource(R.string.dir_browser_back),
                enabled = true,
                onClick = onBack,
            )
            Spacer(Modifier.width(Dimens.spacingXs))
        } else {
            Spacer(Modifier.width(Dimens.spacingS))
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
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .size(HeaderButtonSize)
            .clip(LocalMioStyleKit.current.tokens.shapes.pill)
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
private fun DirectoryBrowserList(
    loaded: Boolean,
    entries: List<HostDirectoryEntry>,
    errorText: String?,
    emptyText: String,
    listHeight: Dp,
    onOpenDir: (String) -> Unit,
    onOpenFile: ((HostDirectoryEntry) -> Unit)?,
) {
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
                emptyText = errorText ?: emptyText,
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
                                text = emptyText,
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
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = RowHorizontal, vertical = RowVertical),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Dimens.spacingM),
    ) {
        Icon(
            imageVector = iconPack.resolve(if (entry.isDirectory) MioIconKey.Folder else MioIconKey.File),
            contentDescription = null,
            tint = if (entry.isDirectory) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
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
        if (entry.isDirectory) {
            if (entry.hasProjectInstructions) {
                val engine = LocalSurfaceEngine.current
                val badgeShape = LocalMioStyleKit.current.tokens.shapes.pill
                Box(
                    modifier = Modifier
                        .surface(engine.surface(SurfaceSlot.Badge, null), badgeShape)
                        .padding(horizontal = BadgeHorizontal, vertical = BadgeVertical),
                ) {
                    Text(
                        text = stringResource(R.string.dir_browser_project_badge),
                        style = MaterialTheme.typography.labelSmall,
                        color = engine.badgeContentColor(MaterialTheme.colorScheme.onPrimaryContainer),
                    )
                }
            }
            Icon(
                imageVector = iconPack.resolve(MioIconKey.ChevronRight),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(RowChevronSize),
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
