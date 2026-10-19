package com.mine.minechat.feature.memory

import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.minechat.core.designsystem.component.AppSnackbarHost
import com.mine.minechat.core.designsystem.component.AppSnackbarState
import com.mine.minechat.core.designsystem.component.CardGroup
import com.mine.minechat.core.designsystem.component.EntityIcon
import com.mine.minechat.core.designsystem.component.SettingsTabsPage
import com.mine.minechat.core.designsystem.icon.AppIcons
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.model.MemoryConsolidationStatus
import com.mine.minechat.core.model.MemoryFile
import com.mine.minechat.feature.memory.component.MemoryConsolidationSection
import org.koin.androidx.compose.koinViewModel
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * 设置页·全局记忆（M3方案 §1 M3-5）：底部两页签「用户画像（默认）/ 综合记忆」（知识库详情页同款骨架）；
 * 顶栏右上「+」= 新建当前页签前缀的记忆文件；其左重试形按钮 = 手动沉淀（全局路手动档，任何页签可用）；
 * 页尾 = 沉淀状态区 + 导出全局记忆 zip（SAF 落盘）。
 */
@Composable
fun MemoryScreen(
    viewModel: MemoryViewModel = koinViewModel(),
    onBack: () -> Unit = {},
    onFileClick: (path: String) -> Unit,
) {
    val files by viewModel.files.collectAsStateWithLifecycle()
    val tab by viewModel.tab.collectAsStateWithLifecycle()
    val status by viewModel.consolidationStatus.collectAsStateWithLifecycle()
    val message by viewModel.message.collectAsStateWithLifecycle()

    val context = LocalContext.current
    val snackbarState = remember { AppSnackbarState() }
    val exportLauncher = androidx.activity.compose.rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/zip"),
    ) { uri -> uri?.let { viewModel.exportTo(it, context.contentResolver) } }

    LaunchedEffect(message) {
        message?.let { snackbarState.show(it); viewModel.consumeMessage() }
    }

    var showCreateDialog by rememberSaveable { mutableStateOf(false) }
    if (showCreateDialog) {
        CreateFileDialog(
            worldTab = tab == 1,
            onConfirm = { name ->
                viewModel.createFile(name)
                showCreateDialog = false
            },
            onDismiss = { showCreateDialog = false },
        )
    }

    MemoryScreenContent(
        files = files,
        tab = tab,
        status = status,
        onTabSelect = viewModel::onTabSelect,
        onBack = onBack,
        onFileClick = onFileClick,
        onAddFile = { showCreateDialog = true },
        onOrganize = viewModel::organize,
        onExport = { exportLauncher.launch("minechat-memory.zip") },
        snackbarHost = { AppSnackbarHost(snackbarState) },
    )
}

@Composable
private fun MemoryScreenContent(
    files: List<MemoryFile>,
    tab: Int,
    status: MemoryConsolidationStatus,
    onTabSelect: (Int) -> Unit,
    onBack: () -> Unit,
    onFileClick: (path: String) -> Unit,
    onAddFile: () -> Unit,
    onOrganize: () -> Unit,
    onExport: () -> Unit,
    snackbarHost: @Composable () -> Unit = {},
) {
    SettingsTabsPage(
        title = stringResource(R.string.memory_title),
        onBack = onBack,
        tabs = listOf(
            stringResource(R.string.memory_tab_profile),
            stringResource(R.string.memory_tab_world),
        ),
        selectedTab = tab,
        onTabSelect = onTabSelect,
        horizontalPadding = true,
        snackbarHost = snackbarHost,
        topBarActions = {
            IconButton(onClick = onOrganize) {
                Icon(AppIcons.Refresh, contentDescription = stringResource(R.string.memory_consolidation_organize))
            }
            IconButton(onClick = onAddFile) {
                Icon(AppIcons.Add, contentDescription = stringResource(R.string.memory_tab_add_file))
            }
        },
    ) {
        Column(
            modifier = Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(top = 8.dp),
        ) {
            val worldTab = tab == 1
            val shown = files.filter { (it.path.startsWith("/world/")) == worldTab }
            CardGroup {
                if (shown.isEmpty()) {
                    item(
                        headlineContent = { Text(stringResource(R.string.memory_files_empty)) },
                        supportingContent = {
                            Text(
                                stringResource(
                                    if (worldTab) R.string.memory_world_empty_desc
                                    else R.string.memory_profile_empty_desc,
                                ),
                            )
                        },
                    )
                } else {
                    shown.forEach { file ->
                        item(
                            onClick = { onFileClick(file.path) },
                            leadingContent = { EntityIcon(name = file.title) },
                            headlineContent = { Text(file.title) },
                            supportingContent = { Text(file.path) },
                            trailingContent = {
                                Text(
                                    text = file.updatedAt.toDateString(),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.outline,
                                )
                            },
                        )
                    }
                }
            }
            MemoryConsolidationSection(status = status, onOrganize = onOrganize)
            CardGroup {
                item(
                    onClick = onExport,
                    headlineContent = { Text(stringResource(R.string.memory_export)) },
                    supportingContent = { Text(stringResource(R.string.memory_export_desc)) },
                )
            }
        }
    }
}

/** 新建记忆文件弹窗：单字段（文件名）；落点前缀由当前页签决定。 */
@Composable
private fun CreateFileDialog(
    worldTab: Boolean,
    onConfirm: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var name by rememberSaveable { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.memory_create_file_title)) },
        text = {
            OutlinedTextField(
                value = name,
                onValueChange = { name = it },
                label = {
                    Text(
                        stringResource(
                            if (worldTab) R.string.memory_create_file_label_world
                            else R.string.memory_create_file_label_profile,
                        ),
                    )
                },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(name) }) { Text(stringResource(R.string.memory_create_file_confirm)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.memory_create_file_cancel)) }
        },
    )
}

private val dateFormatter = DateTimeFormatter.ofPattern("MM-dd")

private fun Long.toDateString(): String =
    Instant.ofEpochMilli(this).atZone(ZoneId.systemDefault()).toLocalDate().format(dateFormatter)

@Preview(showBackground = true)
@Composable
private fun MemoryScreenPreview() {
    MineChatTheme {
        MemoryScreenContent(
            files = listOf(
                MemoryFile(
                    path = "/profile/饮食.md",
                    content = "---\ntitle: 饮食\n---\n- 不吃香菜",
                    updatedAt = System.currentTimeMillis(),
                ),
            ),
            tab = 0,
            status = MemoryConsolidationStatus(),
            onTabSelect = {},
            onBack = {},
            onFileClick = {},
            onAddFile = {},
            onOrganize = {},
            onExport = {},
        )
    }
}
