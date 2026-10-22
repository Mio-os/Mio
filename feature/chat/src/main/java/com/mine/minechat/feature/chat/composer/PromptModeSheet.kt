package com.mine.minechat.feature.chat.composer

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.minechat.core.designsystem.component.EntityOptionRow
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.model.PromptMode
import com.mine.minechat.core.model.SessionConfig
import com.mine.minechat.core.model.TavernPreset
import com.mine.minechat.feature.chat.R
import org.koin.androidx.compose.koinViewModel

/**
 * 提示词注入模式 sheet（#47 快照制，入口 = 配置面板「绑定」tile）：本会话两选（普通提示/预设）+
 * 「本会话预设」绑定区（A3：点开二级列表换本会话预设）+「助手绑定页」（出厂值编辑面）。
 * 生效配置/绑定全读会话 config 快照（[PromptModeViewModel.effectiveConfig] 唯一源，
 * 新聊天态回退助手当前值）；点选即写库（分流写：会话快照 / 新聊天态直写助手）。
 */
@Composable
internal fun PromptModeSheet(
    show: Boolean,
    /** 跳助手 Tavern 绑定页（出厂值：新会话默认 + 预设/世界书/正则）。 */
    onOpenAssistantBinding: () -> Unit,
    onDismiss: () -> Unit,
    viewModel: PromptModeViewModel = koinViewModel(),
) {
    if (!show) return
    val config by viewModel.effectiveConfig.collectAsStateWithLifecycle()
    val presets by viewModel.presets.collectAsStateWithLifecycle()

    ModalBottomSheet(onDismissRequest = onDismiss) {
        PromptModeContent(
            config = config,
            presets = presets,
            onSelectMode = viewModel::select,
            onSelectPreset = viewModel::selectPreset,
            onOpenAssistantBinding = {
                onDismiss()
                onOpenAssistantBinding()
            },
        )
    }
}

@Composable
private fun PromptModeContent(
    config: SessionConfig?,
    presets: List<TavernPreset>,
    onSelectMode: (PromptMode) -> Unit,
    onSelectPreset: (String) -> Unit,
    onOpenAssistantBinding: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var showPresetPicker by remember { mutableStateOf(false) }
    val mode = config?.promptMode ?: PromptMode.DEFAULT
    val untitled = stringResource(R.string.chat_prompt_mode_preset_untitled)

    Column(modifier = modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
        Text(stringResource(R.string.chat_prompt_mode_title), style = MaterialTheme.typography.titleLarge)
        // 生效值两行：模式 + 预设来源（内置默认 / 具体名；快照冻结值，助手页改不影响本会话）
        val modeLabel = stringResource(
            if (mode == PromptMode.PRESET) R.string.chat_prompt_mode_preset else R.string.chat_prompt_mode_simple,
        )
        val presetLabel = if (config?.presetId.isNullOrBlank()) {
            stringResource(R.string.chat_prompt_mode_preset_builtin)
        } else {
            presets.firstOrNull { it.id == config?.presetId }?.name?.ifBlank { untitled }
                ?: stringResource(R.string.chat_prompt_mode_preset_dangling)
        }
        Text(
            text = stringResource(R.string.chat_prompt_mode_effective, modeLabel, presetLabel),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 4.dp, bottom = 8.dp),
        )
        // 本会话两选（快照制无「跟随」——助手指令已是出厂值语义）
        EntityOptionRow(
            name = stringResource(R.string.chat_prompt_mode_session_simple),
            selected = mode == PromptMode.SIMPLE,
            onClick = { onSelectMode(PromptMode.SIMPLE) },
        )
        EntityOptionRow(
            name = stringResource(R.string.chat_prompt_mode_session_preset),
            selected = mode == PromptMode.PRESET,
            onClick = { onSelectMode(PromptMode.PRESET) },
        )
        Text(
            text = stringResource(R.string.chat_prompt_mode_hint),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.outline,
            modifier = Modifier.padding(top = 8.dp, bottom = 4.dp),
        )
        // 本会话预设（A3）：点击弹二级列表；SIMPLE 下同样可保存（绑定可存不消费，D5）
        EntityOptionRow(
            name = stringResource(R.string.chat_prompt_mode_preset_row, presetLabel),
            selected = false,
            onClick = { showPresetPicker = true },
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

    if (showPresetPicker) {
        ModalBottomSheet(onDismissRequest = { showPresetPicker = false }) {
            Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
                Text(
                    stringResource(R.string.chat_prompt_mode_preset_pick),
                    style = MaterialTheme.typography.titleLarge,
                    modifier = Modifier.padding(bottom = 8.dp),
                )
                // 「内置默认」= 清空绑定（空串读时回落 builtin）
                EntityOptionRow(
                    name = stringResource(R.string.chat_prompt_mode_preset_builtin),
                    selected = config?.presetId.isNullOrBlank(),
                    onClick = {
                        onSelectPreset("")
                        showPresetPicker = false
                    },
                )
                presets.forEach { preset ->
                    EntityOptionRow(
                        name = preset.name.ifBlank { untitled },
                        selected = config?.presetId == preset.id,
                        onClick = {
                            onSelectPreset(preset.id)
                            showPresetPicker = false
                        },
                    )
                }
                Spacer(Modifier.height(16.dp))
            }
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun PromptModeContentPreview() {
    MineChatTheme {
        PromptModeContent(
            config = SessionConfig(promptMode = PromptMode.PRESET),
            presets = listOf(TavernPreset(id = "p1", name = "角色扮演增强")),
            onSelectMode = {},
            onSelectPreset = {},
            onOpenAssistantBinding = {},
        )
    }
}
