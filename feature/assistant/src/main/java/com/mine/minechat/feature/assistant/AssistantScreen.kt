package com.mine.minechat.feature.assistant

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.minechat.feature.assistant.R
import com.mine.minechat.core.designsystem.component.AppSnackbarHost
import com.mine.minechat.core.designsystem.component.AppSnackbarState
import com.mine.minechat.core.designsystem.component.AppSnackbarType
import com.mine.minechat.core.designsystem.component.rememberAppSnackbarState
import com.mine.minechat.core.designsystem.component.ConfirmDeleteDialog
import com.mine.minechat.core.designsystem.component.EmptyStateHint
import com.mine.minechat.core.designsystem.component.EntityCard
import com.mine.minechat.core.designsystem.component.SettingsPage
import com.mine.minechat.core.designsystem.component.sharedBoundsTransition
import com.mine.minechat.core.designsystem.component.sharedElementTransition
import com.mine.minechat.core.designsystem.icon.AppIcons
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.feature.assistant.navigation.assistantAvatarSharedKey
import com.mine.minechat.feature.assistant.navigation.assistantNameSharedKey
import org.koin.androidx.compose.koinViewModel

@Composable
fun AssistantScreen(
    viewModel: AssistantViewModel = koinViewModel(),
    onBack: () -> Unit = {},
    onCreateClick: () -> Unit = {},
    onAssistantClick: (String) -> Unit = {},
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()

    // 新建弹窗状态：名称（直建）；导入选完文件解析即建（文件选择器回调是唯一入口）
    var showCreateDialog by remember { mutableStateOf(false) }
    var createName by remember { mutableStateOf("") }

    val context = LocalContext.current
    val snackbarState = rememberAppSnackbarState()
    // 导入成功/失败均走底部提示条：成功后直接建助手（含内嵌书/正则落库）并跳详情，
    // 本页随导航退出组合，成功提示在转场期间可见；失败留在本页，提示完整展示 3 秒
    val launchCardImport = rememberCardImportLauncher(
        onParsed = { parsed ->
            snackbarState.show(context.getString(R.string.assistant_import_success))
            viewModel.onCreateFromCard(parsed) { onAssistantClick(it) }
            showCreateDialog = false
        },
        onFailed = {
            snackbarState.show(context.getString(R.string.assistant_import_failed), AppSnackbarType.Error)
        },
    )

    // 角色卡导出两段式（同预设模板）：VM 聚合序列化暂存 → CreateDocument 拉起 SAF →
    // 回调写入；成功/失败双回音（成功 Notice / 失败 Error 竖条，2026-10-02 回音统一）
    val exportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json"),
    ) { uri ->
        if (uri != null) {
            val ok = runCatching { viewModel.writePendingExport(context.contentResolver, uri) }
                .getOrDefault(false)
            if (ok) {
                snackbarState.show(context.getString(R.string.assistant_export_success))
            } else {
                snackbarState.show(context.getString(R.string.assistant_export_failed), AppSnackbarType.Error)
            }
        }
    }

    AssistantScreenContent(
        uiState = uiState,
        snackbarState = snackbarState,
        onBack = onBack,
        onCreateClick = { showCreateDialog = true },
        onAssistantClick = onAssistantClick,
        onCopy = viewModel::onCopy,
        onExport = { id ->
            viewModel.onExport(id) { fileName -> exportLauncher.launch(fileName) }
        },
        onDelete = viewModel::onDelete,
    )

    if (showCreateDialog) {
        AssistantCreateDialog(
            name = createName,
            onNameChange = { createName = it },
            // 对齐 MR AssistantImporter：PNG 只选图片，JSON 只选 json（解析器本身自动识别格式）
            onImportClick = { mime -> launchCardImport(mime) },
            onDismiss = {
                showCreateDialog = false
                createName = ""
            },
            onConfirm = {
                val name = createName
                showCreateDialog = false
                createName = ""
                viewModel.onCreate(name) { onAssistantClick(it) }
            },
        )
    }
}

/**
 * 列表页无状态骨架（2026-09-26 ④ A批拆包）：主件只留弹层目标态 + 挂载顺序；
 * 菜单弹层 / 删除确认各自内聚为私有子件。
 * 2026-10-02 空态统一批：手搭 Scaffold 迁回 SettingsPage 骨架（吃新增 snackbarHost 槽），
 * 空态改 EmptyStateHint 双轴居中（contentScrollable 随列表空/非空切换；此前列表为空整页空白）。
 */
@Composable
private fun AssistantScreenContent(
    uiState: AssistantUiState,
    snackbarState: AppSnackbarState,
    onBack: () -> Unit,
    onCreateClick: () -> Unit,
    onAssistantClick: (String) -> Unit,
    onCopy: (String) -> Unit,
    onExport: (String) -> Unit,
    onDelete: (String) -> Unit,
) {
    var menuFor by remember { mutableStateOf<AssistantListItem?>(null) }
    var deleteFor by remember { mutableStateOf<AssistantListItem?>(null) }

    SettingsPage(
        title = stringResource(R.string.assistant_title),
        onBack = onBack,
        topBarActions = {
            IconButton(onClick = onCreateClick) {
                Icon(
                    imageVector = AppIcons.Add,
                    contentDescription = stringResource(R.string.assistant_create),
                )
            }
        },
        snackbarHost = { AppSnackbarHost(snackbarState) },
        contentScrollable = uiState.assistants.isNotEmpty(),
    ) {
        if (uiState.assistants.isEmpty()) {
            EmptyStateHint(
                text = stringResource(R.string.assistant_empty),
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            // 卡片间距 spacingS（骨架默认档 spacingL 是分组间距，列表气泡间要紧一档）
            Column(verticalArrangement = Arrangement.spacedBy(Dimens.spacingS)) {
                uiState.assistants.forEach { a ->
                    EntityCard(
                        title = a.name,
                        // 名称与头像同挂共享 key：点进详情页时两元素配对飞过去
                        titleModifier = Modifier.sharedBoundsTransition(assistantNameSharedKey(a.id)),
                        onClick = { onAssistantClick(a.id) },
                        iconImage = a.avatar.takeIf { it.isNotBlank() },
                        iconModifier = Modifier.sharedElementTransition(assistantAvatarSharedKey(a.id)),
                        onMore = { menuFor = a },
                    )
                }
            }
        }
    }

    AssistantMenuSheet(
        menuFor = menuFor,
        onCopy = onCopy,
        onExport = onExport,
        onDeleteRequest = { deleteFor = it },
        onDismiss = { menuFor = null },
    )
    AssistantDeleteDialog(
        deleteFor = deleteFor,
        onDismiss = { deleteFor = null },
        onDelete = onDelete,
    )
}

/** 三点操作弹层：复制 / 导出 / 删除（导出拉起 SAF 即收起；删除转确认弹窗）。 */
@Composable
private fun AssistantMenuSheet(
    menuFor: AssistantListItem?,
    onCopy: (String) -> Unit,
    onExport: (String) -> Unit,
    onDeleteRequest: (AssistantListItem) -> Unit,
    onDismiss: () -> Unit,
) {
    menuFor ?: return
    AssistantActionSheet(
        assistant = menuFor,
        onCopy = {
            onCopy(menuFor.id)
            onDismiss()
        },
        onExport = {
            onExport(menuFor.id)
            onDismiss() // 拉起文件选择器即收起弹层（同预设）
        },
        onDelete = {
            onDeleteRequest(menuFor)
            onDismiss()
        },
        onDismiss = onDismiss,
    )
}

/** 删除确认弹窗（公共 ConfirmDeleteDialog）。 */
@Composable
private fun AssistantDeleteDialog(
    deleteFor: AssistantListItem?,
    onDismiss: () -> Unit,
    onDelete: (String) -> Unit,
) {
    deleteFor ?: return
    ConfirmDeleteDialog(
        title = stringResource(R.string.assistant_delete_title),
        message = stringResource(R.string.assistant_delete_message, deleteFor.name),
        onDismiss = onDismiss,
        onConfirm = {
            onDelete(deleteFor.id)
            onDismiss()
        },
    )
}

@Preview(showBackground = true)
@Composable
private fun AssistantScreenPreview() {
    MineChatTheme {
        AssistantScreenContent(
            uiState = AssistantUiState(
                assistants = listOf(
                    AssistantListItem("a1", "默认助手", "默", "Claude Sonnet 5", isDefault = true),
                    AssistantListItem("a2", "默认助手（副本）", "默", "Claude Sonnet 5"),
                )
            ),
            snackbarState = rememberAppSnackbarState(),
            onBack = {},
            onCreateClick = {},
            onAssistantClick = {},
            onCopy = {},
            onExport = {},
            onDelete = {},
        )
    }
}
