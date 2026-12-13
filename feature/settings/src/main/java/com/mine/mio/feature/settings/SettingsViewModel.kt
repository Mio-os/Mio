package com.mine.mio.feature.settings

import android.content.Context
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mine.mio.core.designsystem.diagnostics.UiProbeController
import com.mine.mio.core.designsystem.diagnostics.UiProbeState
import com.mine.mio.core.model.AssistantHeaderDisplay
import com.mine.mio.core.model.ChatBackgroundSettings
import com.mine.mio.core.model.ColorMode
import com.mine.mio.core.model.CustomFontGroup
import com.mine.mio.core.model.CustomTheme
import com.mine.mio.core.model.FontSettings
import com.mine.mio.core.model.PageLayoutMode
import com.mine.mio.core.model.SidebarMode
import com.mine.mio.core.model.SurfacePackRecipe
import com.mine.mio.core.model.SurfaceStyleMode
import com.mine.mio.core.domain.remote.ActiveServerState
import com.mine.mio.core.domain.remote.ServerNodesController
import com.mine.mio.core.domain.repository.SettingsRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class SettingsViewModel(
    private val settingsRepository: SettingsRepository,
    serverNodes: ServerNodesController? = null,
) : ViewModel() {

    private val nodeStateFlow: StateFlow<ActiveServerState> =
        serverNodes?.activeState ?: MutableStateFlow(ActiveServerState())

    private val visualSlice = combine(
        settingsRepository.themeSettings,
        settingsRepository.effectSettings,
        settingsRepository.fontSettings,
        settingsRepository.chatBackgroundSettings,
    ) { theme, effect, font, bg -> VisualSlice(theme, effect, font, bg) }

    val uiState: StateFlow<SettingsUiState> = combine(
        visualSlice,
        settingsRepository.preferenceSettings,
        nodeStateFlow,
    ) { visual, preference, node ->
        val s = visual.theme
        val effect = visual.effect
        val font = visual.font
        SettingsUiState(
            colorMode = s.colorMode,
            themeId = s.themeId,
            dynamicColor = s.dynamicColor,
            customThemes = s.customThemes,
            fontGroupId = font.fontGroupId,
            customFontGroups = font.customFontGroups,
            fontSize = font.fontSize,
            fontWeight = font.fontWeight,
            chatBackground = visual.background,
            avatarSurge = effect.avatarSurge,
            messageAnimation = effect.messageAnimation,
            styleKitId = effect.styleKitId,
            surfacePackId = effect.surfacePackId,
            customSurfacePacks = effect.customSurfacePacks,
            surfaceStyleMode = effect.surfaceStyleMode,
            sidebarMode = effect.sidebarMode,
            pageLayoutMode = effect.pageLayoutMode,
            scrollBounce = effect.scrollBounce,
            markdown = preference.markdown,
            latex = preference.latex,
            mermaid = preference.mermaid,
            html = preference.html,
            autoScroll = preference.autoScroll,
            pinUserMessage = preference.pinUserMessage,
            haptic = preference.haptic,
            navButton = preference.navButton,
            restoreLastSession = preference.restoreLastSession,
            liveUpdateNotification = preference.liveUpdateNotification,
            userAvatar = preference.userAvatar,
            messageBubble = preference.messageBubble,
            assistantHeader = preference.assistantHeader,
            dateTime = preference.dateTime,
            tokenStats = preference.tokenStats,
            httpBody = preference.httpBody,
            showKnowledge = node.hasCapability("knowledge"),
            showSkills = node.hasCapability("skills"),
            showMemory = node.hasCapability("memory"),
            showAutomation = node.hasCapability("automation") || node.hasCapability("flows"),
            showWorkEnv = node.hasCapability("workenv"),
        )
    }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = SettingsUiState(),
        )

    fun onColorModeSelect(mode: ColorMode) {
        viewModelScope.launch {
            settingsRepository.setColorMode(mode)
        }
    }

    fun onThemeIdSelect(id: String) {
        viewModelScope.launch {
            settingsRepository.setThemeId(id)
        }
    }

    fun onFontGroupSelect(id: String) {
        viewModelScope.launch {
            settingsRepository.setFontGroupId(id)
        }
    }

    fun onFontSizeSelect(size: Int) {
        viewModelScope.launch {
            settingsRepository.setFontSize(size)
        }
    }

    fun onFontWeightSelect(weight: Int) {
        viewModelScope.launch {
            settingsRepository.setFontWeight(weight)
        }
    }

    fun onDynamicColorToggle(enabled: Boolean) {
        viewModelScope.launch {
            settingsRepository.setDynamicColor(enabled)
        }
    }

    // 滚动回弹开关：只写仓库，真值经 effectSettings 流回流
    fun onScrollBounceToggle(enabled: Boolean) {
        viewModelScope.launch {
            settingsRepository.setScrollBounce(enabled)
        }
    }

    fun onAvatarSurgeToggle(enabled: Boolean) {
        viewModelScope.launch {
            settingsRepository.setAvatarSurge(enabled)
        }
    }

    fun onMessageAnimationToggle(enabled: Boolean) {
        viewModelScope.launch {
            settingsRepository.setMessageAnimation(enabled)
        }
    }

    fun onStyleKitSelect(id: String) {
        viewModelScope.launch {
            settingsRepository.setStyleKitId(id)
        }
    }

    fun onSurfaceStyleModeSelect(mode: SurfaceStyleMode) {
        viewModelScope.launch {
            settingsRepository.setSurfaceStyleMode(mode)
        }
    }

    fun onSurfacePackSelect(id: String) {
        viewModelScope.launch {
            settingsRepository.setSurfacePackId(id)
        }
    }

    fun onSaveCustomSurfacePack(recipe: SurfacePackRecipe) {
        viewModelScope.launch {
            settingsRepository.saveCustomSurfacePack(recipe)
        }
    }

    fun onDeleteCustomSurfacePack(id: String) {
        viewModelScope.launch {
            settingsRepository.deleteCustomSurfacePack(id)
        }
    }

    fun onSidebarModeSelect(mode: SidebarMode) {
        viewModelScope.launch {
            settingsRepository.setSidebarMode(mode)
        }
    }

    fun onPageLayoutModeSelect(mode: PageLayoutMode) {
        viewModelScope.launch {
            settingsRepository.setPageLayoutMode(mode)
        }
    }

    fun onMarkdownToggle(enabled: Boolean) {
        viewModelScope.launch { settingsRepository.setMarkdown(enabled) }
    }

    fun onLatexToggle(enabled: Boolean) {
        viewModelScope.launch { settingsRepository.setLatex(enabled) }
    }

    fun onMermaidToggle(enabled: Boolean) {
        viewModelScope.launch { settingsRepository.setMermaid(enabled) }
    }

    fun onHtmlToggle(enabled: Boolean) {
        viewModelScope.launch { settingsRepository.setHtml(enabled) }
    }

    fun onAutoScrollToggle(enabled: Boolean) {
        viewModelScope.launch { settingsRepository.setAutoScroll(enabled) }
    }

    fun onPinUserMessageToggle(enabled: Boolean) {
        viewModelScope.launch { settingsRepository.setPinUserMessage(enabled) }
    }

    fun onHapticToggle(enabled: Boolean) {
        viewModelScope.launch { settingsRepository.setHaptic(enabled) }
    }

    fun onNavButtonToggle(enabled: Boolean) {
        viewModelScope.launch { settingsRepository.setNavButton(enabled) }
    }

    fun onRestoreLastSessionToggle(enabled: Boolean) {
        viewModelScope.launch { settingsRepository.setRestoreLastSession(enabled) }
    }

    fun onLiveUpdateNotificationToggle(enabled: Boolean) {
        viewModelScope.launch { settingsRepository.setLiveUpdateNotification(enabled) }
    }

    fun onUserAvatarToggle(enabled: Boolean) {
        viewModelScope.launch { settingsRepository.setUserAvatar(enabled) }
    }

    fun onMessageBubbleToggle(enabled: Boolean) {
        viewModelScope.launch { settingsRepository.setMessageBubble(enabled) }
    }

    fun onAssistantHeaderSelect(display: AssistantHeaderDisplay) {
        viewModelScope.launch { settingsRepository.setAssistantHeader(display) }
    }

    fun onDateTimeToggle(enabled: Boolean) {
        viewModelScope.launch { settingsRepository.setDateTime(enabled) }
    }

    fun onTokenStatsToggle(enabled: Boolean) {
        viewModelScope.launch { settingsRepository.setTokenStats(enabled) }
    }

    val uiProbeState: StateFlow<UiProbeState> = UiProbeController.state

    fun onHttpBodyToggle(enabled: Boolean) {
        viewModelScope.launch { settingsRepository.setHttpBody(enabled) }
    }

    fun onUiPerfProbeToggle(enabled: Boolean) {
        UiProbeController.setUiPerf(enabled)
    }

    fun onScrollTraceProbeToggle(enabled: Boolean) {
        UiProbeController.setScrollTrace(enabled)
    }

    fun onAgentDebugProbeToggle(enabled: Boolean) {
        UiProbeController.setAgentDebug(enabled)
    }

    fun onExportUiProbeLogs(context: Context, uri: Uri, onResult: (Boolean) -> Unit) {
        UiProbeController.exportTo(context, uri, onResult)
    }

    fun onClearUiProbeLogs() {
        UiProbeController.clear()
    }

    fun onDeleteCustomTheme(theme: CustomTheme) {
        viewModelScope.launch {
            settingsRepository.deleteCustomTheme(theme.id)
        }
    }

    // 新建或编辑自定义字体组（同 id 替换），保存后自动选中
    fun onSaveCustomFontGroup(group: CustomFontGroup) {
        viewModelScope.launch {
            val current = settingsRepository.fontSettings.first()
            val exists = current.customFontGroups.any { it.id == group.id }
            val newGroups = if (exists) {
                current.customFontGroups.map { if (it.id == group.id) group else it }
            } else {
                current.customFontGroups + group
            }
            settingsRepository.setCustomFontGroups(newGroups)
            settingsRepository.setFontGroupId(group.id)
        }
    }

    // 删除自定义字体组；删的是当前选中项则回退默认字体组
    fun onDeleteCustomFontGroup(group: CustomFontGroup) {
        viewModelScope.launch {
            val current = settingsRepository.fontSettings.first()
            settingsRepository.setCustomFontGroups(current.customFontGroups.filter { it.id != group.id })
            if (current.fontGroupId == group.id) {
                settingsRepository.setFontGroupId(FontSettings.DEFAULT_FONT_GROUP_ID)
            }
        }
    }

    fun onSelectBackground(path: String) {
        viewModelScope.launch { settingsRepository.setActiveBackground(path) }
    }

    fun onAddBackground(path: String) {
        viewModelScope.launch { settingsRepository.addBackground(path) }
    }

    fun onRemoveBackground(path: String) {
        viewModelScope.launch { settingsRepository.removeBackground(path) }
    }

    fun onGradientBackgroundToggle(enabled: Boolean) {
        viewModelScope.launch { settingsRepository.setUseGradientBackground(enabled) }
    }

    fun onBackgroundOpacityChange(opacity: Float) {
        viewModelScope.launch { settingsRepository.setBackgroundOpacity(opacity) }
    }

    private data class VisualSlice(
        val theme: com.mine.mio.core.model.ThemeSettings,
        val effect: com.mine.mio.core.model.EffectSettings,
        val font: FontSettings,
        val background: ChatBackgroundSettings,
    )
}