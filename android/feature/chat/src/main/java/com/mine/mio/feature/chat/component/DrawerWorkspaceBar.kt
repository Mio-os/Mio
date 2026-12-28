package com.mine.mio.feature.chat.component

import android.content.Context
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.mine.mio.core.designsystem.component.AppDialogSurface
import com.mine.mio.core.designsystem.component.ConfirmDeleteDialog
import com.mine.mio.core.designsystem.component.EditorTextField
import com.mine.mio.core.designsystem.component.EntityActionSheet
import com.mine.mio.core.designsystem.component.EntityIcon
import com.mine.mio.core.designsystem.component.HostDirectoryBrowserPanel
import com.mine.mio.core.designsystem.component.LocalNavForeground
import com.mine.mio.core.designsystem.theme.style.mioShapes
import com.mine.mio.core.designsystem.component.ScrollableSingleLineText
import com.mine.mio.core.designsystem.component.SheetAction
import com.mine.mio.core.designsystem.component.TextInputDialog
import com.mine.mio.core.designsystem.component.entityAvatarStyle
import com.mine.mio.core.designsystem.icon.LocalMioIconPack
import com.mine.mio.core.designsystem.icon.MioIconKey
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.style.LocalMioStyleKit
import com.mine.mio.core.designsystem.theme.style.SurfaceFill
import com.mine.mio.core.designsystem.theme.style.SurfaceStyle
import com.mine.mio.core.designsystem.theme.style.surface
import com.mine.mio.core.designsystem.theme.textColors
import com.mine.mio.feature.chat.ChatDimens
import com.mine.mio.feature.chat.DrawerCreateWorkspaceState
import com.mine.mio.feature.chat.DrawerWorkspaceOption
import com.mine.mio.feature.chat.R
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.mine.mio.core.designsystem.component.MioButton
import com.mine.mio.core.designsystem.component.MioDivider
import com.mine.mio.core.designsystem.component.MioIconButton
import com.mine.mio.core.designsystem.component.MioOutlinedButton
import com.mine.mio.core.designsystem.component.MioAlertDialog
import com.mine.mio.core.designsystem.component.MioTextButton

private val HeaderChevronSize = 18.dp
private val DialogCorner = 20.dp
private val SwitcherDialogMaxWidth = 316.dp
private val SwitcherHeaderHeight = 52.dp
private val SwitcherListMaxHeight = 360.dp
private val SwitcherRowCorner = 14.dp
private val SwitcherAvatarSize = 44.dp
private val SwitcherMoreButtonSize = 36.dp
private val SwitcherMoreIconSize = 20.dp
private val SwitcherActiveDotSize = 8.dp
private val SwitcherActiveDotGap = 6.dp
private val CreateDialogMaxWidth = 344.dp
private val CreateDialogListHeight = 256.dp

// 侧边栏顶部工作区切换器：
// 40dp 头像 + 工作区名称 + 紧贴名称的下拉箭头（点击打开居中精致浮窗，右上角自带「+」新建工作区）。
@Composable
internal fun DrawerWorkspaceHeaderBar(
    workspaces: List<DrawerWorkspaceOption>,
    activeWorkspace: DrawerWorkspaceOption?,
    onSelectWorkspace: (String) -> Unit,
    onAddWorkspaceClick: () -> Unit,
    onRenameWorkspace: (String, String) -> Unit,
    onUpdateWorkspaceAvatar: (String, String) -> Unit,
    onDeleteWorkspace: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val isForeground = LocalNavForeground.current

    var showSwitcherDialog by remember { mutableStateOf(false) }
    var actionTarget by remember { mutableStateOf<DrawerWorkspaceOption?>(null) }
    var renameTarget by remember { mutableStateOf<DrawerWorkspaceOption?>(null) }
    var renameDraft by remember { mutableStateOf("") }
    var deleteTarget by remember { mutableStateOf<DrawerWorkspaceOption?>(null) }
    var avatarTarget by remember { mutableStateOf<DrawerWorkspaceOption?>(null) }
    var avatarUrlTarget by remember { mutableStateOf<DrawerWorkspaceOption?>(null) }
    var avatarUrlDraft by remember { mutableStateOf("") }
    var pendingGalleryWorkspaceId by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(isForeground) {
        if (!isForeground) {
            showSwitcherDialog = false
            actionTarget = null
            renameTarget = null
            deleteTarget = null
            avatarTarget = null
            avatarUrlTarget = null
        }
    }

    val galleryLauncher = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        val wsId = pendingGalleryWorkspaceId
        pendingGalleryWorkspaceId = null
        if (uri != null && !wsId.isNullOrBlank()) {
            scope.launch {
                copyWorkspaceAvatarToInternal(context, wsId, uri)?.let { saved ->
                    onUpdateWorkspaceAvatar(wsId, saved)
                }
            }
        }
    }

    Row(
        modifier = modifier
            .fillMaxWidth()
            .noRippleClickable { showSwitcherDialog = true }
            .padding(
                start = ChatDimens.drawerItemPadding,
                top = Dimens.spacingM,
                end = ChatDimens.drawerItemPadding,
                bottom = Dimens.spacingM,
            ),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        EntityIcon(
            name = activeWorkspace?.name?.trim()?.take(1)?.ifEmpty { "W" } ?: "W",
            image = activeWorkspace?.avatar?.takeIf { it.isNotBlank() },
            style = entityAvatarStyle(ChatDimens.drawerAssistantAvatarSize),
        )
        Spacer(modifier = Modifier.width(Dimens.spacingM))
        Text(
            text = activeWorkspace?.name.orEmpty().ifBlank { stringResource(R.string.drawer_workspace_switch_title) },
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.textColors.primary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        Spacer(modifier = Modifier.width(Dimens.spacingS))
        Icon(
            imageVector = LocalMioIconPack.current.resolve(MioIconKey.ChevronRight),
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier
                .size(HeaderChevronSize)
                .rotate(90f),
        )
    }

    if (showSwitcherDialog) {
        DrawerWorkspaceSwitcherDialog(
            workspaces = workspaces,
            activeWorkspaceId = activeWorkspace?.id,
            onSelectWorkspace = { id ->
                onSelectWorkspace(id)
                showSwitcherDialog = false
            },
            onAddWorkspace = {
                showSwitcherDialog = false
                onAddWorkspaceClick()
            },
            onOpenActions = { ws ->
                showSwitcherDialog = false
                actionTarget = ws
            },
            onDismiss = { showSwitcherDialog = false },
        )
    }

    actionTarget?.let { target ->
        val iconPack = LocalMioIconPack.current
        EntityActionSheet(
            title = target.name,
            avatarText = target.name.trim().take(1).ifEmpty { "W" },
            avatarImage = target.avatar.takeIf { it.isNotBlank() },
            onAvatarClick = {
                actionTarget = null
                avatarTarget = target
            },
            actions = buildList {
                add(
                    SheetAction(
                        icon = iconPack.resolve(MioIconKey.SettingsEdit),
                        label = stringResource(R.string.drawer_workspace_rename),
                        onClick = {
                            actionTarget = null
                            renameDraft = target.name
                            renameTarget = target
                        },
                    ),
                )
                if (workspaces.size > 1) {
                    add(
                        SheetAction(
                            icon = iconPack.resolve(MioIconKey.Delete),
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

    avatarTarget?.let { target ->
        DrawerWorkspaceAvatarDialog(
            hasAvatar = target.avatar.isNotBlank(),
            onPickGallery = {
                avatarTarget = null
                pendingGalleryWorkspaceId = target.id
                galleryLauncher.launch("image/*")
            },
            onPickUrl = {
                avatarTarget = null
                avatarUrlDraft = target.avatar.takeIf { it.startsWith("http", ignoreCase = true) }.orEmpty()
                avatarUrlTarget = target
            },
            onClear = {
                avatarTarget = null
                onUpdateWorkspaceAvatar(target.id, "")
            },
            onDismiss = { avatarTarget = null },
        )
    }

    avatarUrlTarget?.let { target ->
        TextInputDialog(
            title = stringResource(R.string.drawer_workspace_avatar_url),
            value = avatarUrlDraft,
            onValueChange = { avatarUrlDraft = it },
            placeholder = stringResource(R.string.drawer_workspace_avatar_url_hint),
            confirmLabel = stringResource(R.string.drawer_rename_confirm),
            confirmEnabled = avatarUrlDraft.isNotBlank(),
            onConfirm = {
                onUpdateWorkspaceAvatar(target.id, avatarUrlDraft.trim())
                avatarUrlTarget = null
            },
            onDismiss = { avatarUrlTarget = null },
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

// 居中圆角工作区切换浮窗（与「+」新建工作区同款弹层）：适中宽度 + 右上角「+」+ 44dp 大头像单列对齐。
@Composable
private fun DrawerWorkspaceSwitcherDialog(
    workspaces: List<DrawerWorkspaceOption>,
    activeWorkspaceId: String?,
    onSelectWorkspace: (String) -> Unit,
    onAddWorkspace: () -> Unit,
    onOpenActions: (DrawerWorkspaceOption) -> Unit,
    onDismiss: () -> Unit,
) {
    if (!LocalNavForeground.current) return
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        AppDialogSurface(
            modifier = Modifier
                .padding(horizontal = Dimens.spacingXl)
                .widthIn(max = SwitcherDialogMaxWidth)
                .fillMaxWidth(),
            shape = MaterialTheme.mioShapes.shapeFor(DialogCorner),
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(SwitcherHeaderHeight)
                        .padding(start = Dimens.spacingL, end = Dimens.spacingS),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = stringResource(R.string.drawer_workspace_switch_title),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.textColors.primary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    MioIconButton(onClick = onAddWorkspace) {
                        Icon(
                            imageVector = LocalMioIconPack.current.resolve(MioIconKey.Add),
                            contentDescription = stringResource(R.string.drawer_workspace_create),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                MioDivider()
                val pillShape = LocalMioStyleKit.current.tokens.shapes.pill
                val moreIcon = LocalMioIconPack.current.resolve(MioIconKey.MoreVertical)
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = SwitcherListMaxHeight),
                    contentPadding = PaddingValues(Dimens.spacingS),
                    verticalArrangement = Arrangement.spacedBy(Dimens.spacingXs),
                ) {
                    items(workspaces, key = { it.id }) { ws ->
                        val selected = ws.id == activeWorkspaceId
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(MaterialTheme.mioShapes.shapeFor(SwitcherRowCorner))
                                .clickable { onSelectWorkspace(ws.id) }
                                .padding(horizontal = Dimens.spacingS, vertical = Dimens.spacingS),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            EntityIcon(
                                name = ws.name.trim().take(1).ifEmpty { "W" },
                                image = ws.avatar.takeIf { it.isNotBlank() },
                                style = entityAvatarStyle(SwitcherAvatarSize),
                            )
                            Spacer(modifier = Modifier.width(Dimens.spacingM))
                            Column(modifier = Modifier.weight(1f)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        text = ws.name,
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.Medium,
                                        color = MaterialTheme.textColors.primary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f, fill = false),
                                    )
                                    if (selected) {
                                        Spacer(modifier = Modifier.width(SwitcherActiveDotGap))
                                        Box(
                                            modifier = Modifier
                                                .size(SwitcherActiveDotSize)
                                                .surface(SurfaceStyle(fill = SurfaceFill.Solid(MaterialTheme.textColors.success)), pillShape),
                                        )
                                    }
                                }
                                if (ws.path.isNotBlank()) {
                                    ScrollableSingleLineText(
                                        text = ws.path,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.textColors.secondary,
                                        modifier = Modifier.fillMaxWidth(),
                                    )
                                }
                            }
                            Spacer(modifier = Modifier.width(Dimens.spacingXs))
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier
                                    .size(SwitcherMoreButtonSize)
                                    .clip(pillShape)
                                    .clickable { onOpenActions(ws) },
                            ) {
                                Icon(
                                    imageVector = moreIcon,
                                    contentDescription = stringResource(R.string.drawer_workspace_more),
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(SwitcherMoreIconSize),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DrawerWorkspaceAvatarDialog(
    hasAvatar: Boolean,
    onPickGallery: () -> Unit,
    onPickUrl: () -> Unit,
    onClear: () -> Unit,
    onDismiss: () -> Unit,
) {
    MioAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.drawer_workspace_avatar_title)) },
        text = {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(Dimens.spacingS),
            ) {
                MioButton(
                    onClick = onPickGallery,
                    modifier = Modifier.weight(1f),
                ) {
                    Text(
                        text = stringResource(R.string.drawer_workspace_avatar_gallery),
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                MioOutlinedButton(
                    onClick = onPickUrl,
                    modifier = Modifier.weight(1f),
                ) {
                    Text(
                        text = stringResource(R.string.drawer_workspace_avatar_url),
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        },
        confirmButton = {
            MioTextButton(onClick = onDismiss) {
                Text(stringResource(R.string.drawer_rename_cancel))
            }
        },
        dismissButton = if (hasAvatar) {
            {
                MioTextButton(onClick = onClear) {
                    Text(
                        text = stringResource(R.string.drawer_workspace_avatar_clear),
                        color = MaterialTheme.textColors.danger,
                    )
                }
            }
        } else {
            null
        },
    )
}

// 侧边栏「+」新建工作区居中浮窗：复用 HostDirectoryBrowserPanel，支持任意宿主机可读目录创建工作区。
@Composable
internal fun DrawerCreateWorkspaceDialog(
    state: DrawerCreateWorkspaceState,
    onNameChange: (String) -> Unit,
    onBrowseDirectory: (String) -> Unit,
    onRefreshDirectory: () -> Unit,
    onCreateSubdirectory: (String, () -> Unit) -> Unit,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    if (!LocalNavForeground.current) return
    Dialog(
        onDismissRequest = { if (!state.creating) onDismiss() },
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        AppDialogSurface(
            modifier = Modifier
                .padding(horizontal = Dimens.pageSideInset)
                .widthIn(max = CreateDialogMaxWidth)
                .fillMaxWidth(),
            shape = MaterialTheme.mioShapes.shapeFor(DialogCorner),
        ) {
            HostDirectoryBrowserPanel(
                title = stringResource(R.string.drawer_workspace_create),
                loaded = state.loaded,
                loading = state.loading,
                creating = state.creatingDir,
                roots = state.roots,
                listing = state.listing,
                isRemoteHost = state.isRemoteHost,
                errorText = state.error ?: state.listing.error,
                onBrowse = onBrowseDirectory,
                onRefresh = onRefreshDirectory,
                onCreateDirectory = onCreateSubdirectory,
                panelWidth = null,
                listHeight = CreateDialogListHeight,
                topContent = {
                    Box(modifier = Modifier.padding(horizontal = Dimens.spacingM, vertical = Dimens.spacingS)) {
                        EditorTextField(
                            label = stringResource(R.string.drawer_workspace_name_label),
                            value = state.name,
                            onValueChange = onNameChange,
                            enabled = !state.creating,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                },
                footer = {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = Dimens.spacingM, vertical = Dimens.spacingS),
                        horizontalArrangement = Arrangement.End,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        MioTextButton(onClick = onDismiss, enabled = !state.creating) {
                            Text(stringResource(R.string.drawer_rename_cancel))
                        }
                        Spacer(Modifier.width(Dimens.spacingS))
                        MioButton(onClick = onConfirm, enabled = state.canConfirm) {
                            Text(stringResource(R.string.drawer_workspace_create_confirm))
                        }
                    }
                },
            )
        }
    }
}

private const val MAX_WORKSPACE_AVATAR_BYTES = 10L * 1024L * 1024L

private suspend fun copyWorkspaceAvatarToInternal(
    context: Context,
    workspaceId: String,
    uri: Uri,
): String? = withContext(Dispatchers.IO) {
    try {
        val dir = File(context.filesDir, "workspace-avatars").apply { mkdirs() }
        val safeWsId = com.mine.mio.core.model.sanitizeSingleFileName(workspaceId, "ws")
        val dest = File(dir, "${safeWsId}_${System.currentTimeMillis()}.jpg")
        // 先写新头像成功后再清旧文件，避免复制失败同时弄丢已有头像并留残片
        context.contentResolver.openInputStream(uri)?.use { input ->
            com.mine.mio.core.model.copyStreamBoundedToFile(input, dest, MAX_WORKSPACE_AVATAR_BYTES, "工作区头像")
        } ?: return@withContext null
        dir.listFiles()?.filter { it.name.startsWith("${safeWsId}_") && it.name != dest.name }?.forEach { it.delete() }
        dest.absolutePath
    } catch (ce: kotlinx.coroutines.CancellationException) {
        throw ce
    } catch (e: Exception) {
        com.mine.mio.core.model.log.MineLog.w("DrawerWorkspaceBar", "复制工作区头像失败: ws=$workspaceId", e)
        null
    }
}
