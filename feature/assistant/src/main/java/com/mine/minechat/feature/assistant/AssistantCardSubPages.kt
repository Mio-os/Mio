package com.mine.minechat.feature.assistant

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.minechat.core.designsystem.component.SettingsPage
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.model.Assistant
import androidx.compose.ui.tooling.preview.Preview
import com.mine.minechat.feature.assistant.component.CardField
import org.koin.androidx.compose.koinViewModel

// 首帧兜底注释（三子页共用）：fallback = 角色卡页快照随路由送入，组合期种进 VM——首帧即终态。

// ── 扩展字段：昵称、群聊开场白 ──
@Composable
fun AssistantCardExtensionsScreen(
    assistantId: String,
    fallback: Assistant? = null,
    viewModel: AssistantEditViewModel = koinViewModel(),
    onBack: () -> Unit = {},
) {
    remember(viewModel, fallback) { fallback?.let(viewModel::seed); true }
    val assistant by viewModel.assistant.collectAsStateWithLifecycle()
    LaunchedEffect(assistantId) { viewModel.load(assistantId) }

    val a = assistant
    SettingsPage(title = stringResource(R.string.card_extra_fields), onBack = onBack) {
        if (a != null) {
            CardField(
                title = stringResource(R.string.card_nickname),
                label = "nickname",
                value = a.nickname,
                onValueChange = viewModel::onNicknameChange,
                singleLine = true,
                placeholder = stringResource(R.string.card_nickname_placeholder),
            )
            CardField(
                title = stringResource(R.string.card_group_greeting),
                label = "groupOnlyGreetings",
                value = a.groupOnlyGreetings.joinToString("\n"),
                onValueChange = viewModel::onGroupGreetingsChange,
                minLines = 2,
                maxLines = 6,
            )
        }
    }
}

// ── 系统指令：Main Prompt 覆盖、后置指令 ──
@Composable
fun AssistantCardSystemScreen(
    assistantId: String,
    fallback: Assistant? = null,
    viewModel: AssistantEditViewModel = koinViewModel(),
    onBack: () -> Unit = {},
) {
    remember(viewModel, fallback) { fallback?.let(viewModel::seed); true }
    val assistant by viewModel.assistant.collectAsStateWithLifecycle()
    LaunchedEffect(assistantId) { viewModel.load(assistantId) }

    val a = assistant
    SettingsPage(title = stringResource(R.string.card_system_instructions), onBack = onBack) {
        if (a != null) {
            CardField(
                title = "Main Prompt",
                label = "mainPromptOverride",
                value = a.mainPromptOverride,
                onValueChange = viewModel::onMainPromptOverrideChange,
                minLines = 3,
                maxLines = 8,
                placeholder = stringResource(R.string.card_system_instructions_placeholder),
            )
            CardField(
                title = "Post-History Instructions",
                label = "postHistoryInstructions",
                value = a.postHistoryInstructions,
                onValueChange = viewModel::onPostHistoryInstructionsChange,
                minLines = 2,
                maxLines = 6,
            )
        }
    }
}

// ── 附加信息：版本、作者、来源、备注、标签 ──
@Composable
fun AssistantCardMetaScreen(
    assistantId: String,
    fallback: Assistant? = null,
    viewModel: AssistantEditViewModel = koinViewModel(),
    onBack: () -> Unit = {},
) {
    remember(viewModel, fallback) { fallback?.let(viewModel::seed); true }
    val assistant by viewModel.assistant.collectAsStateWithLifecycle()
    LaunchedEffect(assistantId) { viewModel.load(assistantId) }

    val a = assistant
    SettingsPage(title = stringResource(R.string.card_additional_info), onBack = onBack) {
        if (a != null) {
            CardField(
                title = stringResource(R.string.card_version),
                label = "characterVersion",
                value = a.characterVersion,
                onValueChange = viewModel::onCharacterVersionChange,
                singleLine = true,
            )
            CardField(
                title = stringResource(R.string.card_author),
                label = "creator",
                value = a.creator,
                onValueChange = viewModel::onCreatorChange,
                singleLine = true,
            )
            CardField(
                title = stringResource(R.string.card_source),
                label = "source",
                value = a.source,
                onValueChange = viewModel::onSourceChange,
                singleLine = true,
                placeholder = stringResource(R.string.card_source_placeholder),
            )
            CardField(
                title = stringResource(R.string.card_notes),
                label = "creatorNotes",
                value = a.creatorNotes,
                onValueChange = viewModel::onCreatorNotesChange,
                minLines = 2,
                maxLines = 6,
            )
            CardField(
                title = stringResource(R.string.card_tags),
                label = "tags",
                value = a.cardTags.joinToString(", "),
                onValueChange = viewModel::onCardTagsChange,
                singleLine = true,
                placeholder = stringResource(R.string.card_tags_placeholder),
            )
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun AssistantCardExtensionsPreview() {
    MineChatTheme {
        CardField(
            title = "昵称",
            label = "nickname",
            value = "小艾",
            onValueChange = {},
            singleLine = true,
        )
    }
}
