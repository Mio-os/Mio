package com.mine.minechat.feature.knowledge

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.minechat.core.designsystem.component.ConfirmDeleteDialog
import com.mine.minechat.core.designsystem.component.EmptyStateHint
import com.mine.minechat.core.designsystem.component.EntityCard
import com.mine.minechat.core.designsystem.component.SettingsPage
import com.mine.minechat.core.designsystem.icon.AppIcons
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.model.KnowledgeBase
import com.mine.minechat.feature.knowledge.component.KnowledgeActionSheet
import com.mine.minechat.feature.knowledge.component.KnowledgeCreateDialog
import org.koin.androidx.compose.koinViewModel

// 知识库列表页薄壳：注入 + 收集 + 转交，UI 在 KnowledgeBaseScreenContent；
// 右上角加号 → 起名创建；卡片三点 → 动作弹层（删除转确认弹窗）
@Composable
fun KnowledgeBaseScreen(
    viewModel: KnowledgeBaseViewModel = koinViewModel(),
    onBack: () -> Unit = {},
    onKnowledgeBaseClick: (KnowledgeBase) -> Unit = {},
    page: (@Composable (() -> Unit, @Composable ColumnScope.() -> Unit) -> Unit)? = null,
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    KnowledgeBaseScreenContent(
        uiState = uiState,
        page = page,
        onBack = onBack,
        onKnowledgeBaseClick = onKnowledgeBaseClick,
        onCreateClick = viewModel::onCreateClick,
        onCreateNameChange = viewModel::onCreateNameChange,
        onDialogDismiss = viewModel::onDialogDismiss,
        onCreateConfirm = viewModel::onCreateConfirm,
        onDeleteRequest = viewModel::onDeleteRequest,
        onDeleteConfirm = viewModel::onDeleteConfirm,
    )
}

// 列表页主体：SettingsPage 骨架 + 顶栏加号 + 列表体 + 新建/删除弹窗
@Composable
internal fun KnowledgeBaseScreenContent(
    uiState: KnowledgeBaseUiState,
    onBack: () -> Unit,
    onKnowledgeBaseClick: (KnowledgeBase) -> Unit,
    onCreateClick: () -> Unit,
    onCreateNameChange: (String) -> Unit,
    onDialogDismiss: () -> Unit,
    onCreateConfirm: () -> Unit,
    onDeleteRequest: (KnowledgeSummary) -> Unit,
    onDeleteConfirm: () -> Unit,
    page: (@Composable (() -> Unit, @Composable ColumnScope.() -> Unit) -> Unit)? = null,
) {
    var menuFor by remember { mutableStateOf<KnowledgeSummary?>(null) }
    val body: @Composable ColumnScope.() -> Unit = {
        KnowledgeBaseList(
            summaries = uiState.summaries,
            onKnowledgeBaseClick = onKnowledgeBaseClick,
            onMoreClick = { menuFor = it },
        )
    }
    if (page != null) {
        page(onCreateClick) {
            KnowledgeBasePanel(uiState.summaries, onKnowledgeBaseClick) { menuFor = it }
        }
    } else {
        SettingsPage(
            title = stringResource(R.string.knowledge_title),
            onBack = onBack,
            topBarActions = {
                IconButton(onClick = onCreateClick) {
                    Icon(AppIcons.Add, contentDescription = stringResource(R.string.knowledge_create_title))
                }
            },
            contentScrollable = uiState.summaries.isNotEmpty(),
            content = body,
        )
    }

    menuFor?.let { target ->
        KnowledgeActionSheet(
            summary = target,
            onDelete = {
                onDeleteRequest(target)
                menuFor = null
            },
            onDismiss = { menuFor = null },
        )
    }
    KnowledgeBaseDialogs(
        uiState = uiState,
        onCreateNameChange = onCreateNameChange,
        onDialogDismiss = onDialogDismiss,
        onCreateConfirm = onCreateConfirm,
        onDeleteConfirm = onDeleteConfirm,
    )
}
