package com.mine.mio.feature.chat.composer

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.mio.core.designsystem.component.AppPopoverState
import com.mine.mio.core.designsystem.component.LocalNavForeground
import com.mine.mio.core.designsystem.component.MorphPopup
import com.mine.mio.core.designsystem.component.rememberAppPopoverState
import com.mine.mio.core.designsystem.icon.LocalMioIconPack
import com.mine.mio.core.designsystem.icon.MioIconKey
import com.mine.mio.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.mio.core.designsystem.theme.style.SurfaceSlot
import com.mine.mio.core.domain.ChatSelection
import com.mine.mio.core.model.BUILTIN_PRESET_ID
import com.mine.mio.core.model.SessionConfig
import com.mine.mio.core.model.ThinkingConfig
import com.mine.mio.feature.chat.R
import com.mine.mio.feature.chat.navigation.SessionConfigTarget
import dev.chrisbanes.haze.HazeState
import org.koin.compose.koinInject

// 配置盒二级盒：思考档位 / 权限模式（null = 主菜单；助手角色卡统一收口在「绑定」页内）。
internal enum class ConfigBoxPage { Thinking, Permission }

@Stable
internal class ConfigBoxMenuController(
    val popover: AppPopoverState,
) {
    var page by mutableStateOf<ConfigBoxPage?>(null)
        internal set

    fun toggleMain() {
        if (popover.expanded) dismiss()
        else {
            page = null
            popover.open()
        }
    }

    fun openPermission() {
        page = ConfigBoxPage.Permission
        popover.open()
    }

    fun dismiss() {
        popover.dismiss()
        page = null
    }
}

@Composable
internal fun rememberConfigBoxMenuController(): ConfigBoxMenuController {
    val popover = rememberAppPopoverState()
    return remember(popover) { ConfigBoxMenuController(popover) }
}

// 菜单板圆角与紧凑宽度（与输入框/模型列表/后台中心同族，收紧中间空白）
private val configMenuCorner = 20.dp
private val configMenuMinWidth = 216.dp
private val configMenuMaxWidth = 248.dp

// 顶栏会话配置入口；按钮与菜单共享锚点。
@Composable
internal fun ChatSessionConfigAction(
    bindings: ComposerBindings,
    effectiveConfig: SessionConfig?,
    controller: ConfigBoxMenuController = rememberConfigBoxMenuController(),
    button: @Composable (onClick: () -> Unit) -> Unit,
) {
    val selection: ChatSelection = koinInject()
    val api: com.mine.mio.core.domain.api.MioApi = koinInject()
    val workspaces by api.assets.workspaces.workspaces.collectAsStateWithLifecycle(emptyList())
    val presets by api.assets.presets.presets.collectAsStateWithLifecycle(emptyList())
    val activeWsId by selection.currentWorkspaceId.collectAsStateWithLifecycle()
    val targetWsId = effectiveConfig?.workspaceId?.takeIf { it.isNotBlank() } ?: activeWsId
    val workspaceMemoryLabel = workspaces.firstOrNull { it.id == targetWsId }?.name
        ?.takeIf { it.isNotBlank() }
        ?: stringResource(R.string.chat_config_memory_value)
    val boundAssistantName = if (bindings.sessionId.isNotBlank()) {
        bindings.currentAssistant?.name
    } else {
        effectiveConfig?.defaultAssistantId?.takeIf { it.isNotBlank() }?.let { aid ->
            bindings.assistants.firstOrNull { it.id == aid }?.name
        }
    }
    val effectivePresetId = effectiveConfig?.presetId?.ifBlank { BUILTIN_PRESET_ID } ?: BUILTIN_PRESET_ID
    val boundPresetName = presets.firstOrNull { it.id == effectivePresetId }?.name
        ?.takeIf { it.isNotBlank() }
        ?: if (effectivePresetId == BUILTIN_PRESET_ID) {
            stringResource(R.string.chat_prompt_mode_preset_default)
        } else {
            effectivePresetId
        }
    val bindingLabel = bindingModeValue(
        config = effectiveConfig,
        assistantName = boundAssistantName,
        presetName = boundPresetName,
    )

    ConfigBoxMenus(
        open = controller.popover.expanded,
        onDismiss = controller::dismiss,
        thinking = bindings.thinking,
        config = effectiveConfig,
        memoryValueLabel = workspaceMemoryLabel,
        bindingValueLabel = bindingLabel,
        onThinkingLevelSelect = bindings.onThinkingLevelSelect,
        permissions = bindings.permissions,
        onToolsClick = { bindings.onOpenSessionConfig(SessionConfigTarget.Tools, effectiveConfig) },
        onMemoryClick = { bindings.onOpenSessionMemory(bindings.sessionId) },
        onAutomationClick = bindings.onOpenSessionAutomation
            ?.takeIf { bindings.sessionId.isNotBlank() }
            ?.let { open -> { open(bindings.sessionId) } },
        onBindingClick = { bindings.onOpenSessionConfig(SessionConfigTarget.Inject, effectiveConfig) },
        onCompressClick = { bindings.onOpenSessionConfig(SessionConfigTarget.Compress, effectiveConfig) },
        onCompressNow = bindings.onCompressNow,
        hazeState = bindings.hazeState,
        controlledPage = controller.page,
        onControlledPageChange = { controller.page = it },
        anchor = { button(controller::toggleMain) },
    )
}

// 会话配置主菜单与二级菜单：同窗流式形态展开 + 保留毛玻璃/颗粒/描边；关闭后回到主菜单。
@Composable
internal fun ConfigBoxMenus(
    open: Boolean,
    onDismiss: () -> Unit,
    thinking: ThinkingConfig,
    config: SessionConfig?,
    memoryValueLabel: String = stringResource(R.string.chat_config_memory_value),
    bindingValueLabel: String = bindingModeValue(config),
    onThinkingLevelSelect: (Int) -> Unit,
    onToolsClick: () -> Unit,
    onMemoryClick: () -> Unit,
    onBindingClick: () -> Unit,
    onCompressClick: () -> Unit,
    onCompressNow: () -> Unit,
    hazeState: HazeState? = null,
    modifier: Modifier = Modifier,
    permissions: PermissionControls? = null,
    onAutomationClick: (() -> Unit)? = null,
    controlledPage: ConfigBoxPage? = null,
    onControlledPageChange: ((ConfigBoxPage?) -> Unit)? = null,
    anchor: @Composable () -> Unit = {},
) {
    var localPage by rememberSaveable { mutableStateOf<ConfigBoxPage?>(null) }
    val page = if (onControlledPageChange != null) controlledPage else localPage
    val setPage: (ConfigBoxPage?) -> Unit = onControlledPageChange ?: { localPage = it }
    val close: () -> Unit = {
        onDismiss()
        setPage(null)
    }
    val isForeground = LocalNavForeground.current
    LaunchedEffect(open, page, isForeground) {
        if (open && page == ConfigBoxPage.Thinking && !isForeground) {
            close()
        }
    }
    val surfaceStyle = LocalSurfaceEngine.current.surface(SurfaceSlot.Composer, hazeState)
    MorphPopup(
        expanded = open && page != ConfigBoxPage.Thinking,
        onDismiss = close,
        modifier = modifier,
        hideAnchorWhileOpen = true,
        cornerRadius = configMenuCorner,
        animateSizeChanges = true,
        surfaceStyle = surfaceStyle,
        hazeState = hazeState,
        anchor = anchor,
    ) {
        Column(
            modifier = Modifier.widthIn(min = configMenuMinWidth, max = configMenuMaxWidth),
        ) {
        when (page) {
            null -> ConfigBoxMainRows(
                thinking = thinking,
                config = config,
                memoryValueLabel = memoryValueLabel,
                bindingValueLabel = bindingValueLabel,
                onThinkingClick = { setPage(ConfigBoxPage.Thinking) },
                onToolsClick = { close(); onToolsClick() },
                permissions = permissions,
                onPermissionClick = { setPage(ConfigBoxPage.Permission) },
                onMemoryClick = { close(); onMemoryClick() },
                onAutomationClick = onAutomationClick?.let { fn -> { close(); fn() } },
                onBindingClick = { close(); onBindingClick() },
                onCompressClick = { close(); onCompressClick() },
                onCompressNow = { close(); onCompressNow() },
            )
            ConfigBoxPage.Permission -> {
                if (permissions != null) ConfigBoxPermissionRows(permissions, close)
            }
            ConfigBoxPage.Thinking -> Unit
        }
        }
    }
    // 思考二级：档位弹窗（滑条 + 完成），点档即写回模型
    if (open && page == ConfigBoxPage.Thinking) {
        ThinkingLevelDialog(
            labels = thinking.levels.map { it.label },
            selectedIndex = thinking.selectedIndex,
            onSelect = onThinkingLevelSelect,
            onDismiss = close,
        )
    }
}

@Composable
private fun ConfigBoxMainRows(
    thinking: ThinkingConfig,
    config: SessionConfig?,
    memoryValueLabel: String,
    bindingValueLabel: String,
    onThinkingClick: () -> Unit,
    onToolsClick: () -> Unit,
    onMemoryClick: () -> Unit,
    onBindingClick: () -> Unit,
    onCompressClick: () -> Unit,
    onCompressNow: () -> Unit,
    permissions: PermissionControls?,
    onPermissionClick: () -> Unit,
    onAutomationClick: (() -> Unit)?,
) {
    val iconPack = LocalMioIconPack.current
    ConfigBoxRow(
        leadingIcon = { ConfigBoxIcon(iconPack.resolve(MioIconKey.Thinking)) },
        title = stringResource(R.string.chat_config_thinking),
        value = thinkingValue(thinking),
        onClick = onThinkingClick,
    )
    ConfigBoxRow(
        leadingIcon = { ConfigBoxIcon(iconPack.resolve(MioIconKey.Tools)) },
        title = stringResource(R.string.chat_config_tools),
        value = toolsSummary(config),
        onClick = onToolsClick,
    )
    if (permissions != null) {
        ConfigBoxRow(
            leadingIcon = { PermissionModeIcon(permissions.state.mode) },
            title = stringResource(R.string.chat_permission),
            value = permissionLabel(permissions.state.mode),
            onClick = onPermissionClick,
        )
    }
    ConfigBoxRow(
        leadingIcon = { ConfigBoxIcon(iconPack.resolve(MioIconKey.SettingsMemory)) },
        title = stringResource(R.string.chat_config_memory),
        value = memoryValueLabel,
        onClick = onMemoryClick,
    )
    if (onAutomationClick != null) {
        ConfigBoxRow(
            leadingIcon = { ConfigBoxIcon(iconPack.resolve(MioIconKey.AiAgent)) },
            title = stringResource(R.string.chat_session_automation),
            value = "",
            onClick = onAutomationClick,
        )
    }
    ConfigBoxRow(
        leadingIcon = { ConfigBoxIcon(iconPack.resolve(MioIconKey.TavernBinding)) },
        title = stringResource(R.string.chat_config_binding),
        value = bindingValueLabel,
        onClick = onBindingClick,
    )
    ConfigBoxCompressRow(config, onCompressClick, onCompressNow)
}
