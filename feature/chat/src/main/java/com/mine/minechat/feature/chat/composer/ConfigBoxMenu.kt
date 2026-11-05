package com.mine.minechat.feature.chat.composer

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.mine.minechat.core.designsystem.component.ThinkingLevelSlider
import com.mine.minechat.core.designsystem.icon.AppIcons
import com.mine.minechat.core.model.RunMode
import com.mine.minechat.core.model.SessionConfig
import com.mine.minechat.core.model.ThinkingConfig
import com.mine.minechat.feature.chat.R

// 配置盒私有尺寸（集中声明）
private val configBoxIconSize = 20.dp
private val configBoxMenuPadding = 16.dp

// 配置盒二级盒：思考档位 / 执行模式（null = 主菜单）。
private enum class ConfigBoxPage { Thinking, RunMode }

// 配置盒：右下 32dp 透明热区圆钮，点开 = 锚定主菜单（六行：思考/工具/记忆/绑定/执行模式/压缩）。
// 思考与执行模式在原位再出二级小盒；工具/记忆/绑定/压缩上行整页路由。
@Composable
internal fun ConfigBoxMenu(
    thinking: ThinkingConfig,
    config: SessionConfig?,
    onThinkingLevelSelect: (Int) -> Unit,
    onRunModeSelect: (RunMode) -> Unit,
    onToolsClick: () -> Unit,
    onMemoryClick: () -> Unit,
    onBindingClick: () -> Unit,
    onRunModeDetailClick: () -> Unit,
    onCompressClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    // 开合三态：open=false 关 / open=true 且 page=null 主菜单 / page=二级盒
    var open by rememberSaveable { mutableStateOf(false) }
    var page by rememberSaveable { mutableStateOf<ConfigBoxPage?>(null) }
    val close: () -> Unit = { open = false; page = null }
    Box(modifier = modifier) {
        Surface(
            onClick = {
                open = true
                page = null
            },
            modifier = Modifier.size(ComposerDimens.buttonSize),
            shape = CircleShape,
            color = Color.Transparent,
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = AppIcons.Settings_Config,
                    contentDescription = stringResource(R.string.chat_config_box_desc),
                    tint = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.size(configBoxIconSize),
                )
            }
        }
        ConfigBoxMainMenu(
            shown = open && page == null,
            thinking = thinking,
            config = config,
            onDismiss = close,
            onThinkingClick = { page = ConfigBoxPage.Thinking },
            onRunModeClick = { page = ConfigBoxPage.RunMode },
            onToolsClick = { close(); onToolsClick() },
            onMemoryClick = { close(); onMemoryClick() },
            onBindingClick = { close(); onBindingClick() },
            onCompressClick = { close(); onCompressClick() },
        )
        ConfigBoxThinkingMenu(
            shown = open && page == ConfigBoxPage.Thinking,
            thinking = thinking,
            onSelect = onThinkingLevelSelect,
            onDismiss = close,
        )
        ConfigBoxRunModeMenu(
            shown = open && page == ConfigBoxPage.RunMode,
            config = config,
            onSelect = {
                onRunModeSelect(it)
                close()
            },
            onDetailClick = {
                close()
                onRunModeDetailClick()
            },
            onDismiss = close,
        )
    }
}

// 主菜单：六行「图标 + 标题 + 当前值」，点行分流。
@Composable
private fun ConfigBoxMainMenu(
    shown: Boolean,
    thinking: ThinkingConfig,
    config: SessionConfig?,
    onDismiss: () -> Unit,
    onThinkingClick: () -> Unit,
    onRunModeClick: () -> Unit,
    onToolsClick: () -> Unit,
    onMemoryClick: () -> Unit,
    onBindingClick: () -> Unit,
    onCompressClick: () -> Unit,
) {
    DropdownMenu(expanded = shown, onDismissRequest = onDismiss, shape = MaterialTheme.shapes.large) {
        ConfigBoxRow(
            icon = AppIcons.Model_Thinking,
            title = stringResource(R.string.chat_config_thinking),
            value = thinkingValue(thinking),
            onClick = onThinkingClick,
        )
        ConfigBoxRow(
            icon = AppIcons.Settings_Tools,
            title = stringResource(R.string.chat_config_tools),
            value = toolsSummary(config),
            onClick = onToolsClick,
        )
        ConfigBoxRow(
            icon = AppIcons.Settings_Memory,
            title = stringResource(R.string.chat_config_memory),
            value = stringResource(R.string.chat_config_memory_value),
            onClick = onMemoryClick,
        )
        ConfigBoxRow(
            icon = AppIcons.Assistant_TavernBinding,
            title = stringResource(R.string.chat_config_binding),
            value = bindingModeValue(config),
            onClick = onBindingClick,
        )
        ConfigBoxRow(
            icon = AppIcons.Settings_Flow,
            title = stringResource(R.string.chat_config_runmode),
            value = runModeValue(config),
            onClick = onRunModeClick,
        )
        ConfigBoxRow(
            icon = AppIcons.Settings_ContextCompress,
            title = stringResource(R.string.chat_config_compress),
            value = compressSummary(config),
            onClick = onCompressClick,
        )
    }
}

// 思考二级盒：档位滑条（写回当前模型），点盒外收起。
@Composable
private fun ConfigBoxThinkingMenu(
    shown: Boolean,
    thinking: ThinkingConfig,
    onSelect: (Int) -> Unit,
    onDismiss: () -> Unit,
) {
    DropdownMenu(expanded = shown, onDismissRequest = onDismiss, shape = MaterialTheme.shapes.large) {
        Column(modifier = Modifier.padding(configBoxMenuPadding)) {
            Text(
                text = stringResource(R.string.chat_config_thinking_dialog_title),
                style = MaterialTheme.typography.titleSmall,
            )
            ThinkingLevelSlider(
                labels = thinking.levels.map { it.label },
                selectedIndex = thinking.selectedIndex,
                onSelect = onSelect,
            )
        }
    }
}

// 执行模式二级盒：自由/流程二选一（选中即写即收）+ 流程图行进详情页。
@Composable
private fun ConfigBoxRunModeMenu(
    shown: Boolean,
    config: SessionConfig?,
    onSelect: (RunMode) -> Unit,
    onDetailClick: () -> Unit,
    onDismiss: () -> Unit,
) {
    val mode = config?.runMode ?: RunMode.DEFAULT
    DropdownMenu(expanded = shown, onDismissRequest = onDismiss, shape = MaterialTheme.shapes.large) {
        DropdownMenuItem(
            text = { Text(stringResource(R.string.chat_runmode_free)) },
            trailingIcon = { if (mode == RunMode.FREE) CheckIcon() },
            onClick = { onSelect(RunMode.FREE) },
        )
        DropdownMenuItem(
            text = { Text(stringResource(R.string.chat_runmode_flow)) },
            trailingIcon = { if (mode == RunMode.FLOW) CheckIcon() },
            onClick = { onSelect(RunMode.FLOW) },
        )
        HorizontalDivider()
        DropdownMenuItem(
            text = { Text(stringResource(R.string.chat_config_flow)) },
            trailingIcon = { Icon(AppIcons.Chevron_Right, contentDescription = null) },
            onClick = onDetailClick,
        )
    }
}

// 选中态对勾（执行模式两行共用）。
@Composable
private fun CheckIcon() {
    Icon(AppIcons.Settings_Check, contentDescription = null)
}
