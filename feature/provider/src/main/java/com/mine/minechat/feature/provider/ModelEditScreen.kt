package com.mine.minechat.feature.provider

import com.mine.minechat.core.designsystem.component.AppSnackbarType
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.minechat.core.designsystem.component.SettingsTabsPage
import com.mine.minechat.core.designsystem.component.rememberAppSnackbarState
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.model.ModelInfo
import com.mine.minechat.core.model.ModelType
import com.mine.minechat.feature.provider.component.ModelEditContent
import com.mine.minechat.feature.provider.component.ModelEditDiscardDialog
import com.mine.minechat.feature.provider.component.ModelThinkingContent
import org.koin.androidx.compose.koinViewModel

// 模型新增/编辑子页：modelId 空 = 新增；类型始终可改；两页签 + 顶栏保存 + 返回脏确认。
// fallback = 模型页快照（点击瞬间随路由送入），组合期种进 VM——首帧即终态，load() 到场以库真值接管。
@Composable
fun ModelEditScreen(
    providerId: String,
    modelId: String? = null,
    fallback: ModelInfo? = null,
    viewModel: ModelEditViewModel = koinViewModel(),
    onBack: () -> Unit = {},
) {
    // 首帧兜底（先于 collect）：快照组合期一次种进 VM
    remember(viewModel, fallback) { fallback?.let(viewModel::seed); true }
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val snackbar = rememberAppSnackbarState()
    var showDiscard by rememberSaveable { mutableStateOf(false) }
    var selectedTab by rememberSaveable { mutableIntStateOf(0) }
    // 单次离场标记：防止同帧竞争连弹两层。
    var leaving by rememberSaveable { mutableStateOf(false) }
    val leave: () -> Unit = {
        if (!leaving) {
            leaving = true
            onBack()
        }
    }

    LaunchedEffect(providerId, modelId) { viewModel.load(providerId, modelId) }
    LaunchedEffect(Unit) {
        viewModel.events.collect { message -> snackbar.show(message) }
    }
    LaunchedEffect(state.missing) {
        if (state.missing) {
            snackbar.show("模型不存在或已删除", AppSnackbarType.Error)
            leave()
        }
    }

    val requestBack: () -> Unit = {
        if (viewModel.isDirty()) showDiscard = true else leave()
    }

    SettingsTabsPage(
        title = stringResource(
            if (state.isEdit) R.string.provider_edit_model else R.string.provider_add_new_model,
        ),
        onBack = requestBack,
        tabs = listOf(
            stringResource(R.string.model_tab_basic),
            stringResource(R.string.model_tab_thinking),
        ),
        selectedTab = selectedTab,
        onTabSelect = { selectedTab = it },
        topBarActions = {
            TextButton(
                onClick = { viewModel.save(leave) },
                enabled = state.canSave,
            ) {
                Text(stringResource(R.string.provider_save))
            }
        },
    ) { tab ->
        when (tab) {
            0 -> ModelEditContent(
                state = state,
                onWireIdChange = viewModel::onWireIdChange,
                onNameChange = viewModel::onNameChange,
                onDraftChange = viewModel::onDraftChange,
                modifier = Modifier.weight(1f).padding(horizontal = Dimens.pageSideInset),
                onImageUrlsChange = viewModel::onImageUrlsChange,
            )
            else -> ModelThinkingContent(
                state = state,
                onThinkingChange = viewModel::onThinkingChange,
                modifier = Modifier.weight(1f).padding(horizontal = Dimens.pageSideInset),
            )
        }
    }

    if (showDiscard) {
        ModelEditDiscardDialog(
            onDismiss = { showDiscard = false },
            onDiscard = {
                showDiscard = false
                leave()
            },
        )
    }
}

@Preview(showBackground = true, heightDp = 900)
@Composable
private fun ModelEditCreatePreview() {
    MineChatTheme {
        ModelEditContent(
            state = ModelEditUiState(
                providerId = "p1",
                draft = ModelInfo(id = "", wireId = "", name = "", providerId = "p1"),
                loaded = true,
            ),
            onWireIdChange = {},
            onNameChange = {},
            onDraftChange = {},
        )
    }
}

@Preview(showBackground = true, heightDp = 900)
@Composable
private fun ModelEditChatPreview() {
    MineChatTheme {
        ModelEditContent(
            state = ModelEditUiState(
                providerId = "p1",
                modelId = "m1",
                draft = ModelInfo(
                    id = "m1",
                    wireId = "gpt-5.1",
                    name = "GPT-5.1",
                    providerId = "p1",
                    type = ModelType.CHAT,
                    contextTokens = 400_000,
                ),
                isEdit = true,
                loaded = true,
            ),
            onWireIdChange = {},
            onNameChange = {},
            onDraftChange = {},
        )
    }
}
