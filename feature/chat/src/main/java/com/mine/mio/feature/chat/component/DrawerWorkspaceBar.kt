package com.mine.mio.feature.chat.component

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.PopupProperties
import com.mine.mio.core.designsystem.component.AppPopover
import com.mine.mio.core.designsystem.component.ConfirmDeleteDialog
import com.mine.mio.core.designsystem.component.EditorTextField
import com.mine.mio.core.designsystem.component.EntityActionSheet
import com.mine.mio.core.designsystem.component.EntityIcon
import com.mine.mio.core.designsystem.component.SheetAction
import com.mine.mio.core.designsystem.component.TextInputDialog
import com.mine.mio.core.designsystem.component.entityAvatarStyle
import com.mine.mio.core.designsystem.component.rememberAppPopoverState
import com.mine.mio.core.designsystem.icon.AppIcons
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.textColors
import com.mine.mio.feature.chat.ChatDimens
import com.mine.mio.feature.chat.DrawerCreateWorkspaceState
import com.mine.mio.feature.chat.DrawerWorkspaceOption
import com.mine.mio.feature.chat.R

private val DrawerMenuAvatarSize = 32.dp
private val DrawerMenuItemHorizontalPadding = 12.dp
private val DrawerMenuItemVerticalPadding = 8.dp
private val DrawerMenuItemGap = 12.dp
private val DrawerCreateDirListMaxHeight = 280.dp

// 侧边栏顶部工作区切换器（回归经典极简风格）：
// 左侧 = 40dp 大头像 + 工作区名称 + 下拉箭头（点击展开等宽下拉列表）；右侧 = 「+」新建工作区。
// 下拉每行 = 32dp 头像 + 名称 + 路径副标题 + 右侧三点（重命名 / 工作区记忆 / 删除）。
@Composable
internal fun DrawerWorkspaceHeaderBar(
    workspaces: List<DrawerWorkspaceOption>,
    activeWorkspace: DrawerWorkspaceOption?,
    onSelectWorkspace: (String) -> Unit,
    onAddWorkspaceClick: () -> Unit,
    onRenameWorkspace: (String, String) -> Unit,
    onOpenWorkspaceMemory: (String) -> Unit,
    onDeleteWorkspace: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    var headerWidth by remember { mutableIntStateOf(0) }
    val density = LocalDensity.current
    val popover = rememberAppPopoverState()

    var actionTarget by remember { mutableStateOf<DrawerWorkspaceOption?>(null) }
    var renameTarget by remember { mutableStateOf<DrawerWorkspaceOption?>(null) }
    var renameDraft by remember { mutableStateOf("") }
    var deleteTarget by remember { mutableStateOf<DrawerWorkspaceOption?>(null) }

    AppPopover(state = popover, modifier = modifier) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .onSizeChanged { headerWidth = it.width }
                .padding(
                    start = ChatDimens.drawerItemPadding,
                    top = Dimens.spacingM,
                    end = Dimens.spacingS,
                    bottom = Dimens.spacingM,
                ),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                modifier = Modifier
                    .weight(1f)
                    .noRippleClickable { popover.toggle() },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                EntityIcon(
                    name = activeWorkspace?.name?.trim()?.take(1)?.ifEmpty { "W" } ?: "W",
                    style = entityAvatarStyle(ChatDimens.drawerAssistantAvatarSize),
                )
                Text(
                    text = activeWorkspace?.name.orEmpty().ifBlank { stringResource(R.string.drawer_workspace_switch_title) },
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.textColors.primary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .weight(1f)
                        .padding(start = Dimens.spacingM),
                )
                Icon(
                    imageVector = AppIcons.Chevron_Right,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.rotate(90f),
                )
            }
            IconButton(onClick = onAddWorkspaceClick) {
                Icon(
                    imageVector = AppIcons.Add,
                    contentDescription = stringResource(R.string.drawer_workspace_create),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        DropdownMenu(
            expanded = popover.expanded,
            onDismissRequest = popover::dismiss,
            modifier = Modifier.width(with(density) { headerWidth.toDp() }),
            shape = MaterialTheme.shapes.large,
            properties = PopupProperties(focusable = false, dismissOnClickOutside = false, dismissOnBackPress = false),
        ) {
            workspaces.forEach { ws ->
                val selected = ws.id == activeWorkspace?.id
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable {
                            onSelectWorkspace(ws.id)
                            popover.dismiss()
                        }
                        .padding(
                            start = DrawerMenuItemHorizontalPadding,
                            top = DrawerMenuItemVerticalPadding,
                            end = Dimens.spacingXs,
                            bottom = DrawerMenuItemVerticalPadding,
                        ),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    EntityIcon(
                        name = ws.name.trim().take(1).ifEmpty { "W" },
                        style = entityAvatarStyle(DrawerMenuAvatarSize),
                    )
                    Spacer(modifier = Modifier.width(DrawerMenuItemGap))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = ws.name,
                            style = MaterialTheme.typography.bodyLarge,
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                            color = MaterialTheme.textColors.primary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (ws.path.isNotBlank()) {
                            Text(
                                text = ws.path,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.textColors.secondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    IconButton(
                        onClick = {
                            popover.dismiss()
                            actionTarget = ws
                        },
                    ) {
                        Icon(
                            imageVector = AppIcons.More_Vertical,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(Dimens.iconMedium),
                        )
                    }
                }
            }
        }
    }

    actionTarget?.let { target ->
        EntityActionSheet(
            title = target.name,
            avatarText = target.name.trim().take(1).ifEmpty { "W" },
            actions = buildList {
                add(
                    SheetAction(
                        icon = AppIcons.Settings_Edit,
                        label = stringResource(R.string.drawer_workspace_rename),
                        onClick = {
                            actionTarget = null
                            renameDraft = target.name
                            renameTarget = target
                        },
                    ),
                )
                add(
                    SheetAction(
                        icon = AppIcons.Settings_Memory,
                        label = stringResource(R.string.drawer_workspace_memory),
                        onClick = {
                            actionTarget = null
                            onOpenWorkspaceMemory(target.id)
                        },
                    ),
                )
                if (workspaces.size > 1) {
                    add(
                        SheetAction(
                            icon = AppIcons.Settings_Delete,
                            label = stringResource(R.string.drawer_delete),
                            destructive = true,
                            onClick = {
                                actionTarget = null
                                deleteTarget = target
                            },
                        ),
                    )
                }
            },
            onDismiss = { actionTarget = null },
        )
    }

    renameTarget?.let { target ->
        TextInputDialog(
            title = stringResource(R.string.drawer_workspace_rename),
            value = renameDraft,
            onValueChange = { renameDraft = it },
            placeholder = stringResource(R.string.drawer_workspace_name_label),
            confirmLabel = stringResource(R.string.drawer_rename_confirm),
            confirmEnabled = renameDraft.isNotBlank(),
            onConfirm = {
                onRenameWorkspace(target.id, renameDraft.trim())
                renameTarget = null
            },
            onDismiss = { renameTarget = null },
        )
    }

    deleteTarget?.let { target ->
        ConfirmDeleteDialog(
            title = stringResource(R.string.drawer_workspace_delete_title),
            message = stringResource(R.string.drawer_workspace_delete_message, target.name),
            onDismiss = { deleteTarget = null },
            onConfirm = {
                onDeleteWorkspace(target.id)
                deleteTarget = null
            },
        )
    }
}

// 侧边栏「+」新建工作区底部弹层（宽敞舒展布局）：输入名称 + 浏览并选定真实目录，创建后立即切入。
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun DrawerCreateWorkspaceSheet(
    state: DrawerCreateWorkspaceState,
    onNameChange: (String) -> Unit,
    onBrowseDirectory: (String) -> Unit,
    onCreateSubdirectory: (String) -> Unit,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var showNewFolderDialog by remember { mutableStateOf(false) }
    var newFolderName by remember { mutableStateOf("") }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = Dimens.pageSideInset, vertical = Dimens.spacingS),
            verticalArrangement = Arrangement.spacedBy(Dimens.spacingM),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = stringResource(R.string.drawer_workspace_create),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                )
                if (state.listing?.canCreate == true) {
                    TextButton(onClick = { newFolderName = ""; showNewFolderDialog = true }) {
                        Text(stringResource(R.string.drawer_workspace_new_folder))
                    }
                }
            }

            EditorTextField(
                label = stringResource(R.string.drawer_workspace_name_label),
                value = state.name,
                onValueChange = onNameChange,
            )

            if (state.roots.roots.isNotEmpty()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(Dimens.spacingXs),
                ) {
                    state.roots.roots.forEach { root ->
                        FilterChip(
                            selected = state.selectedPath == root.path,
                            onClick = { onBrowseDirectory(root.path) },
                            label = { Text(root.label, maxLines = 1) },
                        )
                    }
                }
            }

            Text(
                text = state.selectedPath.ifBlank { "-" },
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.textColors.secondary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )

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

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))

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

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TextButton(onClick = onDismiss) {
                    Text(stringResource(R.string.drawer_rename_cancel))
                }
                Spacer(Modifier.width(Dimens.spacingS))
                Button(onClick = onConfirm, enabled = state.canConfirm) {
                    Text(stringResource(R.string.drawer_workspace_create_confirm))
                }
            }
            Spacer(Modifier.height(Dimens.spacingS))
        }
    }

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
