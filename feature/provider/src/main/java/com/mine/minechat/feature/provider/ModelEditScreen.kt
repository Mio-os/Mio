package com.mine.minechat.feature.provider

import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.minechat.core.designsystem.component.SettingsTabsPage
import com.mine.minechat.core.designsystem.component.rememberAppSnackbarState
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.model.ModelAbility
import com.mine.minechat.core.model.ModelInfo
import com.mine.minechat.core.model.ModelType
import com.mine.minechat.feature.provider.component.ModelEditContent
import com.mine.minechat.feature.provider.component.ModelEditDiscardDialog
import com.mine.minechat.feature.provider.component.ModelThinkingContent
import org.koin.androidx.compose.koinViewModel

/**
 * 模型新增/编辑子页（与旧 `ModelFormSheet` 的分水岭：长表单一律走公共设置页骨架，不再塞 95% 弹层）。
 *
 * 路由 = [com.mine.minechat.feature.provider.navigation.ModelEditRoute]：
 * `modelId == null` 新增 / 非空编辑；**类型始终可改**（自动获取的类型是 wire 名启发式，必须允许纠正）。
 * 底部公共页签：①「基本配置」（默认）②「思考字段」；保存 = 顶栏动作；返回带脏确认；
 * 模型已被删（[ModelEditUiState.missing]）直接回退，不落成新建。
 */
@Composable
fun ModelEditScreen(
    providerId: String,
    modelId: String? = null,
    viewModel: ModelEditViewModel = koinViewModel(),
    onBack: () -> Unit = {},
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val snackbar = rememberAppSnackbarState()
    var showDiscard by rememberSaveable { mutableStateOf(false) }
    var selectedTab by rememberSaveable { mutableIntStateOf(0) }
    // 单次离场：保存成功/返回/脏确认可能同帧竞争，防止 removeLast 连弹两层（编辑页 + 提供商详情）。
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
            snackbar.show("模型不存在或已删除")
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
        horizontalPadding = true,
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
                modifier = Modifier.weight(1f),
            )
            else -> ModelThinkingContent(
                state = state,
                onThinkingChange = viewModel::onThinkingChange,
                modifier = Modifier.weight(1f),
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
                    abilities = setOf(ModelAbility.REASONING),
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
