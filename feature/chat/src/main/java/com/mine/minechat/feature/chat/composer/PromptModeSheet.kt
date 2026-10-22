package com.mine.minechat.feature.chat.composer

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.minechat.core.designsystem.component.EntityOptionRow
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.domain.prompt.pipeline.PromptRouteResolver
import com.mine.minechat.core.model.PromptMode
import com.mine.minechat.feature.chat.R
import org.koin.androidx.compose.koinViewModel

/**
 * 提示词注入模式 sheet（B5，入口 = 配置面板「绑定」tile）：会话级覆盖三选 +
 * 当前生效说明 + 「去助手绑定页」（助手级默认与绑定三件在那边配）。
 *
 * 三选 = [PromptModeViewModel.sessionMode]：null「跟随助手」/ SIMPLE「本会话·普通提示」/
 * PRESET「本会话·预设」；点选即写库（对齐绑定页即时 upsert）。生效模式 = 覆盖 → 助手 →
 * SIMPLE，唯一解析入口 `PromptRouteResolver.effectiveMode`（本 sheet 只展示、不重算合并）。
 */
@Composable
internal fun PromptModeSheet(
    show: Boolean,
    /** 助手级模式（「跟随助手」desc 与生效说明用；由调用方从当前助手行取）。 */
    assistantMode: PromptMode?,
    /** 跳助手 Tavern 绑定页（助手级默认 + 预设/世界书/正则绑定）。 */
    onOpenAssistantBinding: () -> Unit,
    onDismiss: () -> Unit,
    viewModel: PromptModeViewModel = koinViewModel(),
) {
    if (!show) return
    val sessionMode by viewModel.sessionMode.collectAsStateWithLifecycle()

    ModalBottomSheet(onDismissRequest = onDismiss) {
        PromptModeContent(
            sessionMode = sessionMode,
            assistantMode = assistantMode,
            onSelect = viewModel::select,
            onOpenAssistantBinding = {
                onDismiss()
                onOpenAssistantBinding()
            },
        )
    }
}

@Composable
private fun PromptModeContent(
    sessionMode: PromptMode?,
    assistantMode: PromptMode?,
    onSelect: (PromptMode?) -> Unit,
    onOpenAssistantBinding: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
        // 生效说明：合并（覆盖 → 助手 → SIMPLE）只经 PromptRouteResolver，本 sheet 不自算
        val effective = PromptRouteResolver.effectiveMode(sessionMode, assistantMode ?: PromptMode.DEFAULT)
        val effectiveLabel = stringResource(
            if (effective == PromptMode.PRESET) R.string.chat_prompt_mode_preset
            else R.string.chat_prompt_mode_simple,
        )
        Text(stringResource(R.string.chat_prompt_mode_title), style = MaterialTheme.typography.titleLarge)
        Text(
            text = stringResource(
                if (sessionMode == null) R.string.chat_prompt_mode_effective_follow
                else R.string.chat_prompt_mode_effective_override,
                effectiveLabel,
            ),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 4.dp, bottom = 8.dp),
        )
        EntityOptionRow(
            name = stringResource(R.string.chat_prompt_mode_follow),
            selected = sessionMode == null,
            onClick = { onSelect(null) },
        )
        EntityOptionRow(
            name = stringResource(R.string.chat_prompt_mode_session_simple),
            selected = sessionMode == PromptMode.SIMPLE,
            onClick = { onSelect(PromptMode.SIMPLE) },
        )
        EntityOptionRow(
            name = stringResource(R.string.chat_prompt_mode_session_preset),
            selected = sessionMode == PromptMode.PRESET,
            onClick = { onSelect(PromptMode.PRESET) },
        )
        Text(
            text = stringResource(R.string.chat_prompt_mode_hint),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.outline,
            modifier = Modifier.padding(top = 8.dp, bottom = 4.dp),
        )
        EntityOptionRow(
            name = stringResource(R.string.chat_prompt_mode_open_binding),
            selected = false,
            onClick = onOpenAssistantBinding,
        )
        Text(
            text = stringResource(R.string.chat_prompt_mode_simple_note),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.outline,
            modifier = Modifier.padding(top = 8.dp, bottom = 16.dp),
        )
    }
}

@Preview(showBackground = true)
@Composable
private fun PromptModeContentPreview() {
    MineChatTheme {
        PromptModeContent(
            sessionMode = null,
            assistantMode = PromptMode.SIMPLE,
            onSelect = {},
            onOpenAssistantBinding = {},
        )
    }
}
