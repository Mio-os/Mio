package com.mine.minechat.feature.chat.composer

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.minechat.core.designsystem.component.EntityOptionRow
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.model.PromptMode
import com.mine.minechat.core.model.SessionConfig
import com.mine.minechat.core.model.TavernPreset
import com.mine.minechat.feature.chat.R

// 注入页私有尺寸（集中声明，ui-rules §3.7）
private val InjectRowCorner = 12.dp
private val InjectPickerMaxHeight = 420.dp

/**
 * 注入详情页（配置弹窗「绑定」块**单击**进入；2026-10-26 用户令重构）：
 * 与「参数 / 工具 / 子代理」同一套页壳——主格栅左滑进来，高度随内容自适应。
 *
 * **页面语义 = 直接看当前绑定**（不是先选模式的设置面板）：
 *  - 「当前绑定」卡：注入方式（普通提示 / 预设）+ 预设（当前绑定的那个，未绑定 = 内置默认），点行即换；
 *  - 「助手出厂绑定」卡：一个入口行，进助手侧绑定页（新会话默认值）。
 * **页内不留说明文案**（用户令：不要太多提示）——语义靠行标签与值表达。
 */
@Composable
internal fun InjectDetailPage(
    config: SessionConfig?,
    presets: List<TavernPreset>,
    onSelectMode: (PromptMode) -> Unit,
    onSelectPreset: (String) -> Unit,
    onOpenAssistantBinding: () -> Unit,
    onBack: () -> Unit,
) {
    var showModePicker by remember { mutableStateOf(false) }
    var showPresetPicker by remember { mutableStateOf(false) }
    val mode = config?.promptMode ?: PromptMode.DEFAULT
    val untitled = stringResource(R.string.chat_prompt_mode_preset_untitled)
    val presetLabel = when {
        config?.presetId.isNullOrBlank() -> stringResource(R.string.chat_prompt_mode_preset_builtin)
        else -> presets.firstOrNull { it.id == config?.presetId }?.name?.ifBlank { untitled }
            ?: stringResource(R.string.chat_prompt_mode_preset_dangling)
    }

    ConfigDetailPage(title = stringResource(R.string.chat_config_binding), onBack = onBack) {
        ConfigDetailSection(title = stringResource(R.string.chat_inject_section_binding)) {
            InjectRow(
                label = stringResource(R.string.chat_inject_mode),
                value = stringResource(
                    if (mode == PromptMode.PRESET) R.string.chat_prompt_mode_preset else R.string.chat_prompt_mode_simple,
                ),
                onClick = { showModePicker = true },
            )
            InjectRow(
                label = stringResource(R.string.chat_inject_preset),
                value = presetLabel,
                onClick = { showPresetPicker = true },
            )
        }
        ConfigDetailSection(title = stringResource(R.string.chat_inject_section_factory)) {
            InjectRow(
                label = stringResource(R.string.chat_inject_open_assistant),
                value = stringResource(R.string.chat_inject_chevron),
                onClick = onOpenAssistantBinding,
            )
        }
    }

    if (showModePicker) {
        InjectPickerDialog(
            title = stringResource(R.string.chat_inject_mode_pick),
            onDismiss = { showModePicker = false },
        ) {
            EntityOptionRow(
                name = stringResource(R.string.chat_prompt_mode_simple),
                selected = mode == PromptMode.SIMPLE,
                onClick = {
                    onSelectMode(PromptMode.SIMPLE)
                    showModePicker = false
                },
            )
            EntityOptionRow(
                name = stringResource(R.string.chat_prompt_mode_preset),
                selected = mode == PromptMode.PRESET,
                onClick = {
                    onSelectMode(PromptMode.PRESET)
                    showModePicker = false
                },
            )
        }
    }

    if (showPresetPicker) {
        InjectPickerDialog(
            title = stringResource(R.string.chat_inject_preset_pick),
            onDismiss = { showPresetPicker = false },
        ) {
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
        }
    }
}

/** 一行「标签 + 当前值」整行可点（值右对齐、primary 色，长值省略）。 */
@Composable
private fun InjectRow(
    label: String,
    value: String,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(InjectRowCorner))
            .background(MaterialTheme.colorScheme.surfaceContainer)
            .clickable(onClick = onClick)
            .padding(horizontal = Dimens.spacingM, vertical = Dimens.spacingM),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Dimens.spacingS),
    ) {
        Text(text = label, style = MaterialTheme.typography.bodyMedium)
        Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.CenterEnd) {
            Text(
                text = value,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.primary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** 选择弹层（注入方式 / 预设共用）：限高内滚，点行即选并关。 */
@Composable
private fun InjectPickerDialog(
    title: String,
    onDismiss: () -> Unit,
    content: @Composable () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = InjectPickerMaxHeight)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(Dimens.spacingXs),
            ) {
                content()
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.chat_config_dialog_cancel))
            }
        },
    )
}

@Preview(showBackground = true, widthDp = 400)
@Composable
private fun InjectDetailPagePreview() {
    MineChatTheme {
        InjectDetailPage(
            config = SessionConfig(promptMode = PromptMode.PRESET, presetId = "p1"),
            presets = listOf(TavernPreset(id = "p1", name = "角色扮演增强")),
            onSelectMode = {},
            onSelectPreset = {},
            onOpenAssistantBinding = {},
            onBack = {},
        )
    }
}
