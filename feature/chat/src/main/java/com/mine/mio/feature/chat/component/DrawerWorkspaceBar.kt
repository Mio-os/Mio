package com.mine.mio.feature.chat.component

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import com.mine.mio.core.designsystem.component.EditorTextField
import com.mine.mio.core.designsystem.component.EntityIcon
import com.mine.mio.core.designsystem.component.TextInputDialog
import com.mine.mio.core.designsystem.component.entityAvatarStyle
import com.mine.mio.core.designsystem.icon.AppIcons
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.mio.core.designsystem.theme.style.SurfaceSlot
import com.mine.mio.core.designsystem.theme.style.surface
import com.mine.mio.core.designsystem.theme.textColors
import com.mine.mio.feature.chat.DrawerCreateWorkspaceState
import com.mine.mio.feature.chat.DrawerWorkspaceOption
import com.mine.mio.feature.chat.R

// 与 ChatTopBar 对齐的顶栏双胶囊尺寸（40dp 高 / 20dp 全圆角 / 20dp 图标）
private val DrawerPillHeight = 40.dp
private val DrawerPillCorner = 20.dp
private val DrawerPillIconSize = 20.dp
private val DrawerChevronSize = 16.dp
private val DrawerPillAvatarSize = 24.dp
private val DrawerSwitcherAvatarSize = 32.dp
private val DrawerSwitcherPanelCorner = 20.dp
private val DrawerSwitcherListMaxHeight = 320.dp
private val DrawerCreateDirListMaxHeight = 200.dp

// 侧边栏顶部双胶囊栏（对齐主聊天顶栏风格）：
// 左胶囊 = 当前工作区切换器（左图标/头像 + 右名称与会话数）；右胶囊 =「+」新建工作区。
@Composable
internal fun DrawerWorkspaceHeaderBar(
    activeWorkspace: DrawerWorkspaceOption,
    onSwitcherClick: () -> Unit,
    onAddWorkspaceClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val surfaceStyle = LocalSurfaceEngine.current.surface(SurfaceSlot.Composer)
    val pillShape = RoundedCornerShape(DrawerPillCorner)
    val activeTitle = if (activeWorkspace.isDaily) {
        stringResource(R.string.drawer_workspace_daily)
    } else {
        activeWorkspace.name
    }

    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = Dimens.spacingM, vertical = Dimens.spacingS),
        horizontalArrangement = Arrangement.spacedBy(Dimens.spacingS),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            modifier = Modifier
                .weight(1f)
                .height(DrawerPillHeight)
                .surface(surfaceStyle, pillShape)
                .clip(pillShape)
                .clickable(onClick = onSwitcherClick)
                .padding(horizontal = Dimens.spacingM),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Dimens.spacingS),
        ) {
            WorkspacePillAvatar(option = activeWorkspace, size = DrawerPillAvatarSize)
            Text(
                text = activeTitle,
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.textColors.primary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = activeWorkspace.sessionCount.toString(),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.textColors.secondary,
            )
            Icon(
                imageVector = AppIcons.Chevron_Right,
                contentDescription = null,
                tint = MaterialTheme.textColors.secondary,
                modifier = Modifier.size(DrawerChevronSize),
            )
        }
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(DrawerPillHeight)
                .surface(surfaceStyle, pillShape)
                .clip(pillShape)
                .clickable(onClick = onAddWorkspaceClick),
        ) {
            Icon(
                imageVector = AppIcons.Add,
                contentDescription = stringResource(R.string.drawer_workspace_create),
                tint = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.size(DrawerPillIconSize),
            )
        }
    }
}

// 工作区切换面板（样式对齐主聊天目录选择面板：左头像/图标 + 右名称与目录路径 + 会话数）。
@Composable
internal fun DrawerWorkspaceSwitcherDialog(
    workspaces: List<DrawerWorkspaceOption>,
    activeWorkspaceId: String,
    onSelect: (String) -> Unit,
    onAddNew: () -> Unit,
    onDismiss: () -> Unit,
) {
    Dialog(onDismissRequest = onDismiss) {
        Surface(
            shape = RoundedCornerShape(DrawerSwitcherPanelCorner),
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            tonalElevation = Dimens.spacingXs,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = Dimens.spacingL, vertical = Dimens.spacingM),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = stringResource(R.string.drawer_workspace_switch_title),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = onAddNew) {
                        Text(stringResource(R.string.drawer_workspace_create_short))
                    }
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = DrawerSwitcherListMaxHeight),
                ) {
                    items(workspaces, key = { it.id.ifBlank { "__daily__" } }) { option ->
                        val selected = option.id == activeWorkspaceId
                        val title = if (option.isDaily) {
                            stringResource(R.string.drawer_workspace_daily)
                        } else {
                            option.name
                        }
                        val subtitle = when {
                            option.isDaily -> stringResource(R.string.drawer_workspace_daily_desc)
                            option.hostPath.isNotBlank() -> option.hostPath
                            else -> stringResource(R.string.drawer_workspace_private_dir)
                        }
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onSelect(option.id) }
                                .background(
                                    if (selected) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f)
                                    else MaterialTheme.colorScheme.surfaceContainerHigh,
                                )
                                .padding(horizontal = Dimens.spacingL, vertical = Dimens.spacingM),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(Dimens.spacingM),
                        ) {
                            WorkspacePillAvatar(option = option, size = DrawerSwitcherAvatarSize)
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = title,
                                    style = MaterialTheme.typography.bodyLarge,
                                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                    color = MaterialTheme.textColors.primary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = subtitle,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.textColors.secondary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            Text(
                                text = option.sessionCount.toString(),
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.textColors.secondary,
                            )
                            if (selected) {
                                Icon(
                                    imageVector = AppIcons.Settings_Check,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(Dimens.iconMedium),
                                )
                            }
                        }
                    }
                }
                Spacer(Modifier.height(Dimens.spacingS))
            }
        }
    }
}

// 侧边栏「+」新建工作区弹窗：输入名称 + 浏览并选定真实目录（或改用私有目录），创建后自动切入。
@Composable
internal fun DrawerCreateWorkspaceDialog(
    state: DrawerCreateWorkspaceState,
    onNameChange: (String) -> Unit,
    onBrowseDirectory: (String) -> Unit,
    onUsePrivateDirectory: () -> Unit,
    onCreateSubdirectory: (String) -> Unit,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    var showNewFolderDialog by remember { mutableStateOf(false) }
    var newFolderName by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.drawer_workspace_create)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(Dimens.spacingS)) {
                EditorTextField(
                    label = stringResource(R.string.drawer_workspace_name_label),
                    value = state.name,
                    onValueChange = onNameChange,
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = state.selectedPath.ifBlank { stringResource(R.string.drawer_workspace_private_dir) },
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.textColors.secondary,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    if (state.listing?.canCreate == true) {
                        TextButton(onClick = { newFolderName = ""; showNewFolderDialog = true }) {
                            Text(stringResource(R.string.drawer_workspace_new_folder))
                        }
                    }
                }
                if (state.roots.roots.isNotEmpty()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(Dimens.spacingXs),
                    ) {
                        FilterChip(
                            selected = state.selectedPath.isBlank(),
                            onClick = onUsePrivateDirectory,
                            label = { Text(stringResource(R.string.drawer_workspace_private_short), maxLines = 1) },
                        )
                        state.roots.roots.forEach { root ->
                            FilterChip(
                                selected = state.selectedPath == root.path,
                                onClick = { onBrowseDirectory(root.path) },
                                label = { Text(root.label, maxLines = 1) },
                            )
                        }
                    }
                }
                if (state.loading) {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                }
                val errorText = state.error ?: state.listing?.error
                if (!errorText.isNullOrBlank()) {
                    Text(
                        text = errorText,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.textColors.danger,
                    )
                }
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = DrawerCreateDirListMaxHeight),
                    verticalArrangement = Arrangement.spacedBy(Dimens.spacingXs),
                ) {
                    state.listing?.parentPath?.let { parent ->
                        item(key = "__parent__") {
                            DrawerDirEntryRow(
                                label = stringResource(R.string.drawer_workspace_parent_dir),
                                isParent = true,
                                onClick = { onBrowseDirectory(parent) },
                            )
                        }
                    }
                    items(state.listing?.entries.orEmpty(), key = { it.path }) { entry ->
                        DrawerDirEntryRow(
                            label = entry.name,
                            isParent = false,
                            onClick = { onBrowseDirectory(entry.path) },
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onConfirm, enabled = state.canConfirm) {
                Text(stringResource(R.string.drawer_workspace_create_confirm))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.drawer_rename_cancel))
            }
        },
    )

    if (showNewFolderDialog) {
        TextInputDialog(
            title = stringResource(R.string.drawer_workspace_new_folder),
            value = newFolderName,
            onValueChange = { newFolderName = it },
            placeholder = stringResource(R.string.drawer_workspace_new_folder_hint),
            confirmLabel = stringResource(R.string.drawer_rename_confirm),
            confirmEnabled = newFolderName.isNotBlank(),
            onConfirm = {
                onCreateSubdirectory(newFolderName.trim())
                showNewFolderDialog = false
            },
            onDismiss = { showNewFolderDialog = false },
        )
    }
}

@Composable
private fun DrawerDirEntryRow(
    label: String,
    isParent: Boolean,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(vertical = Dimens.spacingS, horizontal = Dimens.spacingXs),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Dimens.spacingS),
    ) {
        Icon(
            imageVector = if (isParent) AppIcons.Back else AppIcons.Workenv_Folder,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(Dimens.iconMedium),
        )
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.textColors.primary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun WorkspacePillAvatar(
    option: DrawerWorkspaceOption,
    size: androidx.compose.ui.unit.Dp,
) {
    if (option.isDaily) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(size)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.primaryContainer),
        ) {
            Icon(
                imageVector = AppIcons.Chat_Text,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onPrimaryContainer,
                modifier = Modifier.size(size * 0.6f),
            )
        }
    } else {
        EntityIcon(
            name = option.name.trim().take(1).ifBlank { "W" },
            style = entityAvatarStyle(size),
        )
    }
}
