package com.mine.minechat.feature.chat.composer

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.window.PopupProperties
import com.mine.minechat.core.designsystem.component.AppPopover
import com.mine.minechat.core.designsystem.icon.AppIcons
import com.mine.minechat.core.designsystem.theme.style.SurfaceStyle
import com.mine.minechat.core.designsystem.theme.style.surface
import com.mine.minechat.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.minechat.core.designsystem.theme.style.SurfaceSlot
import com.mine.minechat.core.model.RunMode
import com.mine.minechat.core.model.SessionConfig
import com.mine.minechat.core.model.ThinkingConfig
import com.mine.minechat.feature.chat.R
import dev.chrisbanes.haze.HazeState

// 配置盒二级盒：思考档位 / 执行模式（null = 主菜单）。
private enum class ConfigBoxPage { Thinking, RunMode, Permission }

// 菜单板圆角（与输入框/模型列表/后台中心同族）
private val configMenuCorner = 20.dp

// 配置菜单宿主（无按钮版）：主菜单六行 + 思考/执行模式二级盒，锚在宿主 Box（胶囊）上方弹出。
// 开合由外部驱动（长按手势选择器松手落配置时置 true）；关闭重置回主菜单。
@Composable
internal fun ConfigBoxMenus(
    open: Boolean,
    onOpenChange: (Boolean) -> Unit,
    thinking: ThinkingConfig,
    config: SessionConfig?,
    onThinkingLevelSelect: (Int) -> Unit,
    onRunModeSelect: (RunMode) -> Unit,
    onToolsClick: () -> Unit,
    onMemoryClick: () -> Unit,
    onBindingClick: () -> Unit,
    onRunModeDetailClick: () -> Unit,
    onCompressClick: () -> Unit,
    onCompressNow: () -> Unit,
    // 表面与触发盒同族：采样源（玻璃开 = 毛玻璃，关 = 颗粒 + 发丝描边；小面积浮层跨窗采样）
    hazeState: HazeState? = null,
    modifier: Modifier = Modifier,
    permissions: PermissionControls? = null,
    onAutomationClick: (() -> Unit)? = null,
) {
    var page by rememberSaveable { mutableStateOf<ConfigBoxPage?>(null) }
    val close: () -> Unit = {
        onOpenChange(false)
        page = null
    }
    // 无焦点菜单收不到返回键 + 外点不触发 dismiss：开合/拦截层/返回键归属统一走 AppPopover
    // 主菜单与执行模式二级盒共用的板面（与输入框同槽：颗粒/玻璃 + 发丝描边）
    val surfaceStyle = LocalSurfaceEngine.current.surface(SurfaceSlot.Composer, hazeState)
    AppPopover(expanded = open, onDismiss = close, modifier = modifier) {
        ConfigBoxMainMenu(
            shown = open && page == null,
            thinking = thinking,
            config = config,
            surfaceStyle = surfaceStyle,
            hazeState = hazeState,
            onDismiss = close,
            onThinkingClick = { page = ConfigBoxPage.Thinking },
            onRunModeClick = { page = ConfigBoxPage.RunMode },
            onToolsClick = { close(); onToolsClick() },
            permissions = permissions,
            onPermissionClick = { page = ConfigBoxPage.Permission },
            onMemoryClick = { close(); onMemoryClick() },
            onAutomationClick = onAutomationClick?.let { open -> { close(); open() } },
            onBindingClick = { close(); onBindingClick() },
            onCompressClick = { close(); onCompressClick() },
            onCompressNow = { close(); onCompressNow() },
        )
        // 思考二级：旧版档位弹窗（滑条 + 完成），点档即写回模型
        if (open && page == ConfigBoxPage.Thinking) {
            ThinkingLevelDialog(
                labels = thinking.levels.map { it.label },
                selectedIndex = thinking.selectedIndex,
                onSelect = onThinkingLevelSelect,
                onDismiss = close,
            )
        }
        if (permissions != null) {
            ConfigBoxPermissionMenu(open && page == ConfigBoxPage.Permission, permissions, close, surfaceStyle, hazeState)
        }
        ConfigBoxRunModeMenu(
            shown = open && page == ConfigBoxPage.RunMode,
            config = config,
            surfaceStyle = surfaceStyle,
            hazeState = hazeState,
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
    surfaceStyle: SurfaceStyle,
    hazeState: HazeState?,
    onDismiss: () -> Unit,
    onThinkingClick: () -> Unit,
    onRunModeClick: () -> Unit,
    onToolsClick: () -> Unit,
    onMemoryClick: () -> Unit,
    onBindingClick: () -> Unit,
    onCompressClick: () -> Unit,
    onCompressNow: () -> Unit,
    permissions: PermissionControls?,
    onPermissionClick: () -> Unit,
    onAutomationClick: (() -> Unit)?,
) {
    DropdownMenu(
        expanded = shown,
        onDismissRequest = onDismiss,
        containerColor = Color.Transparent,
        tonalElevation = 0.dp,
        shadowElevation = 0.dp,
        // 不抢焦点 = 键盘在场也不收（长按配置盒是输入态快捷面板）；外点/返回归 AppPopover
        properties = PopupProperties(focusable = false, dismissOnClickOutside = false, dismissOnBackPress = false),
    ) {
        Column(
            modifier = Modifier.surface(surfaceStyle, RoundedCornerShape(configMenuCorner), hazeState),
        ) {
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
        if (permissions != null) {
            ConfigBoxRow(
                icon = AppIcons.Settings_Tools,
                title = stringResource(R.string.chat_permission),
                value = permissionLabel(permissions.state.mode),
                onClick = onPermissionClick,
            )
        }
        ConfigBoxRow(
            icon = AppIcons.Settings_Memory,
            title = stringResource(R.string.chat_config_memory),
            value = stringResource(R.string.chat_config_memory_value),
            onClick = onMemoryClick,
        )
        if (onAutomationClick != null) {
            ConfigBoxRow(
                icon = AppIcons.Agent,
                title = stringResource(R.string.chat_session_automation),
                value = "",
                onClick = onAutomationClick,
            )
        }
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
        ConfigBoxCompressRow(config, onCompressClick, onCompressNow)
        }
    }
}

// 执行模式二级盒：自由/流程二选一（选中即写即收）+ 流程图行进详情页。
@Composable
private fun ConfigBoxRunModeMenu(
    shown: Boolean,
    config: SessionConfig?,
    surfaceStyle: SurfaceStyle,
    hazeState: HazeState?,
    onSelect: (RunMode) -> Unit,
    onDetailClick: () -> Unit,
    onDismiss: () -> Unit,
) {
    val mode = config?.runMode ?: RunMode.DEFAULT
    DropdownMenu(
        expanded = shown,
        onDismissRequest = onDismiss,
        containerColor = Color.Transparent,
        tonalElevation = 0.dp,
        shadowElevation = 0.dp,
        properties = PopupProperties(focusable = false, dismissOnClickOutside = false, dismissOnBackPress = false),
    ) {
        Column(
            modifier = Modifier.surface(surfaceStyle, RoundedCornerShape(configMenuCorner), hazeState),
        ) {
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
}

// 选中态对勾（执行模式两行共用）。
@Composable
private fun CheckIcon() {
    Icon(AppIcons.Settings_Check, contentDescription = null)
}
