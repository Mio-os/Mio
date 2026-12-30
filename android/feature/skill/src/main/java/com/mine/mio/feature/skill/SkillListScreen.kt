package com.mine.mio.feature.skill

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.mio.core.designsystem.component.AppSnackbarType
import com.mine.mio.core.designsystem.component.ConfirmDeleteDialog
import com.mine.mio.core.designsystem.component.EntityActionSheet
import com.mine.mio.core.designsystem.component.EntityCard
import com.mine.mio.core.designsystem.component.MioIconButton
import com.mine.mio.core.designsystem.component.MioModalBottomSheet
import com.mine.mio.core.designsystem.component.ReadOnlyFieldRow
import com.mine.mio.core.designsystem.component.SectionLabel
import com.mine.mio.core.designsystem.component.SettingsPage
import com.mine.mio.core.designsystem.component.SheetAction
import com.mine.mio.core.designsystem.component.SheetDetailSection
import com.mine.mio.core.designsystem.component.rememberAppSnackbarState
import com.mine.mio.core.designsystem.icon.LocalMioIconPack
import com.mine.mio.core.designsystem.icon.MioIconKey
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.style.mioCodeFontFamily
import com.mine.mio.core.designsystem.theme.styleColors
import com.mine.mio.core.designsystem.theme.textColors
import com.mine.mio.core.model.SkillSummary
import com.mine.mio.core.model.UnifiedSkillItem
import com.mine.mio.feature.skill.component.SkillCreateDialog
import org.koin.androidx.compose.koinViewModel

// 技能列表页薄壳：注入 + 收集 + 转交；右上角加号 → 创建新技能；卡片三点 → 删除
@Composable
fun SkillListScreen(
    viewModel: SkillListViewModel = koinViewModel(),
    onBack: () -> Unit = {},
    onSkillClick: (SkillSummary) -> Unit = {},
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val snackbarState = rememberAppSnackbarState()
    LaunchedEffect(uiState.error) {
        uiState.error?.let { message ->
            snackbarState.show(message, AppSnackbarType.Error)
        }
    }
    SkillListScreenContent(
        uiState = uiState,
        onBack = onBack,
        onSkillClick = onSkillClick,
        onCreateClick = viewModel::onCreateClick,
        onNameChange = viewModel::onNameChange,
        onDialogDismiss = viewModel::onDialogDismiss,
        onCreateConfirm = viewModel::onCreateConfirm,
        onDeleteRequest = viewModel::onDeleteRequest,
        onDeleteConfirm = viewModel::onDeleteConfirm,
    )
}

// 列表页主体：SettingsPage 骨架 + 顶栏加号 + 列表体 + 新建/删除弹窗
@Composable
private fun SkillListScreenContent(
    uiState: SkillListUiState,
    onBack: () -> Unit,
    onSkillClick: (SkillSummary) -> Unit,
    onCreateClick: () -> Unit,
    onNameChange: (String) -> Unit,
    onDialogDismiss: () -> Unit,
    onCreateConfirm: () -> Unit,
    onDeleteRequest: (SkillSummary) -> Unit,
    onDeleteConfirm: () -> Unit,
) {
    var menuFor by remember { mutableStateOf<SkillSummary?>(null) }
    var catalogMenuFor by remember { mutableStateOf<UnifiedSkillItem?>(null) }
    var inspectCatalog by remember { mutableStateOf<UnifiedSkillItem?>(null) }
    SettingsPage(
        title = stringResource(R.string.skill_title),
        onBack = onBack,
        topBarActions = {
            MioIconButton(onClick = onCreateClick) {
                Icon(
                    imageVector = LocalMioIconPack.current.resolve(MioIconKey.Add),
                    contentDescription = stringResource(R.string.skill_create_title),
                )
            }
        },
        contentScrollable = uiState.hasAnySkill,
    ) {
        SkillListBody(
            uiState = uiState,
            onSkillClick = onSkillClick,
            onMoreClick = { menuFor = it },
            onCatalogClick = { inspectCatalog = it },
            onCatalogMoreClick = { catalogMenuFor = it },
        )
    }
    inspectCatalog?.let { item ->
        CatalogSkillDetailSheet(item = item, onDismiss = { inspectCatalog = null })
    }
    catalogMenuFor?.let { target ->
        EntityActionSheet(
            title = target.name,
            avatarText = target.name,
            onDismiss = { catalogMenuFor = null },
            actions = listOf(
                SheetAction(
                    icon = LocalMioIconPack.current.resolve(MioIconKey.SettingsSkill),
                    label = "查看详情",
                    onClick = {
                        inspectCatalog = target
                        catalogMenuFor = null
                    },
                ),
            ),
        )
    }
    menuFor?.let { target ->
        EntityActionSheet(
            title = target.name,
            avatarText = target.name,
            onDismiss = { menuFor = null },
            actions = listOf(
                SheetAction(
                    icon = LocalMioIconPack.current.resolve(MioIconKey.Delete),
                    label = stringResource(R.string.skill_delete),
                    destructive = true,
                    onClick = {
                        onDeleteRequest(target)
                        menuFor = null
                    },
                ),
            ),
        )
    }
    SkillListDialogs(
        uiState = uiState,
        onNameChange = onNameChange,
        onDialogDismiss = onDialogDismiss,
        onCreateConfirm = onCreateConfirm,
        onDeleteConfirm = onDeleteConfirm,
    )
}

// 列表体：空态 / 统一技能目录（自定义可编辑 + 插件附带 / MCP 远端只读技能；内置工具组归属工具页）
@Composable
private fun SkillListBody(
    uiState: SkillListUiState,
    onSkillClick: (SkillSummary) -> Unit,
    onMoreClick: (SkillSummary) -> Unit,
    onCatalogClick: (UnifiedSkillItem) -> Unit,
    onCatalogMoreClick: (UnifiedSkillItem) -> Unit,
) {
    val externalSkills = uiState.externalSkills
    val pluginSkills = externalSkills.filter { it.source.equals("plugin", ignoreCase = true) }
    val mcpSkills = externalSkills.filter { it.source.equals("mcp", ignoreCase = true) }

    com.mine.mio.core.designsystem.component.LoadableListContent(
        loaded = !uiState.loading || uiState.hasAnySkill,
        isEmpty = !uiState.hasAnySkill,
        emptyText = uiState.error ?: stringResource(R.string.skill_empty),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(Dimens.spacingM)) {
            uiState.error?.let { errorMessage ->
                Text(
                    text = errorMessage,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.styleColors.colorScheme.error,
                )
            }
            if (uiState.summaries.isNotEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(Dimens.spacingS)) {
                    if (externalSkills.isNotEmpty()) {
                        SectionLabel(text = "自定义技能 (${uiState.summaries.size})")
                    }
                    uiState.summaries.forEach { summary ->
                        EntityCard(
                            title = summary.name,
                            subtitle = skillSubtitle(summary),
                            onClick = { onSkillClick(summary) },
                            onMore = { onMoreClick(summary) },
                        )
                    }
                }
            }
            CatalogSkillGroup(
                title = "插件附带技能",
                items = pluginSkills,
                onClick = onCatalogClick,
                onMore = onCatalogMoreClick,
            )
            CatalogSkillGroup(
                title = "MCP 远端技能",
                items = mcpSkills,
                onClick = onCatalogClick,
                onMore = onCatalogMoreClick,
            )
        }
    }
}

@Composable
private fun CatalogSkillGroup(
    title: String,
    items: List<UnifiedSkillItem>,
    onClick: (UnifiedSkillItem) -> Unit,
    onMore: (UnifiedSkillItem) -> Unit,
) {
    if (items.isEmpty()) return
    Column(verticalArrangement = Arrangement.spacedBy(Dimens.spacingS)) {
        SectionLabel(text = "$title (${items.size})")
        items.forEach { item ->
            val sub = listOfNotNull(
                item.groupOrServer?.takeIf(String::isNotBlank),
                item.description.takeIf(String::isNotBlank),
            ).joinToString(" · ")
            EntityCard(
                title = item.name,
                subtitle = sub.ifBlank { item.uri },
                onClick = { onClick(item) },
                onMore = { onMore(item) },
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CatalogSkillDetailSheet(
    item: UnifiedSkillItem,
    onDismiss: () -> Unit,
) {
    val sourceLabel = when (item.source.lowercase()) {
        "plugin" -> "插件附带技能"
        "mcp" -> "MCP 远端技能 (SEP-2640)"
        else -> item.source
    }
    MioModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = Dimens.spacingL)
                .padding(bottom = Dimens.spacingL),
            verticalArrangement = Arrangement.spacedBy(Dimens.spacingL),
        ) {
            Text(
                text = item.name,
                style = MaterialTheme.typography.titleMedium,
            )
            SheetDetailSection(title = "基本信息") {
                ReadOnlyFieldRow(label = "来源", value = sourceLabel)
                item.groupOrServer?.takeIf(String::isNotBlank)?.let { owner ->
                    ReadOnlyFieldRow(label = "归属", value = owner)
                }
                ReadOnlyFieldRow(label = "URI", value = item.uri)
            }
            if (item.description.isNotBlank()) {
                SheetDetailSection(title = "说明") {
                    Text(
                        text = item.description,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.textColors.primary,
                    )
                }
            }
            if (item.toolNames.isNotEmpty()) {
                SheetDetailSection(title = "按需揭示工具（${item.toolNames.size}）") {
                    Text(
                        text = item.toolNames.joinToString(", "),
                        style = MaterialTheme.typography.bodySmall,
                        fontFamily = MaterialTheme.mioCodeFontFamily,
                        color = MaterialTheme.textColors.secondary,
                    )
                }
            }
        }
    }
}

// 弹窗组：新建（仅名称——目录即技能，SKILL.md 详情页自建）+ 删除确认
@Composable
private fun SkillListDialogs(
    uiState: SkillListUiState,
    onNameChange: (String) -> Unit,
    onDialogDismiss: () -> Unit,
    onCreateConfirm: () -> Unit,
    onDeleteConfirm: () -> Unit,
) {
    if (uiState.showCreateDialog) {
        SkillCreateDialog(
            name = uiState.createName,
            canSubmit = uiState.canCreate,
            onNameChange = onNameChange,
            onDismiss = onDialogDismiss,
            onConfirm = onCreateConfirm,
        )
    }
    uiState.deleteTarget?.let { target ->
        ConfirmDeleteDialog(
            title = stringResource(R.string.skill_delete_title),
            message = stringResource(R.string.skill_delete_message, target.name),
            onDismiss = onDialogDismiss,
            onConfirm = onDeleteConfirm,
        )
    }
}

// 副题行：描述 · N 个文件
@Composable
private fun skillSubtitle(summary: SkillSummary): String =
    "${summary.description} · ${stringResource(R.string.skill_summary_files, summary.fileCount)}"

@Preview(showBackground = true)
@Composable
private fun SkillListScreenEmptyPreview() {
    MioTheme {
        SkillListScreenContent(
            uiState = SkillListUiState(),
            onBack = {},
            onSkillClick = {},
            onCreateClick = {},
            onNameChange = {},
            onDialogDismiss = {},
            onCreateConfirm = {},
            onDeleteRequest = {},
            onDeleteConfirm = {},
        )
    }
}

@Preview(showBackground = true)
@Composable
private fun SkillListScreenListPreview() {
    MioTheme {
        SkillListScreenContent(
            uiState = SkillListUiState(
                summaries = listOf(
                    SkillSummary(name = "写作风格", description = "统一中文技术文档行文", fileCount = 1, hasSkillMd = true, lastModifiedMillis = 0),
                    SkillSummary(name = "excel-formulas", description = "Excel 公式排错", fileCount = 3, hasSkillMd = true, lastModifiedMillis = 0),
                ),
            ),
            onBack = {},
            onSkillClick = {},
            onCreateClick = {},
            onNameChange = {},
            onDialogDismiss = {},
            onCreateConfirm = {},
            onDeleteRequest = {},
            onDeleteConfirm = {},
        )
    }
}
