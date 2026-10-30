package com.mine.minechat.feature.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mine.minechat.core.model.AssistantHeaderDisplay
import com.mine.minechat.core.model.ChatHeaderStyle
import com.mine.minechat.core.model.ColorMode
import com.mine.minechat.core.model.CustomFontGroup
import com.mine.minechat.core.model.CustomTheme
import com.mine.minechat.core.model.FontSettings
import com.mine.minechat.core.model.SidebarMode
import com.mine.minechat.core.model.ThemeSettings
import com.mine.minechat.core.domain.repository.SettingsRepository
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class SettingsViewModel(
    private val settingsRepository: SettingsRepository,
) : ViewModel() {

    val uiState: StateFlow<SettingsUiState> = combine(
        settingsRepository.themeSettings,
        settingsRepository.effectSettings,
        settingsRepository.preferenceSettings,
        settingsRepository.fontSettings,
    ) { s, effect, preference, font ->
        SettingsUiState(
            colorMode = s.colorMode,
            themeId = s.themeId,
            dynamicColor = s.dynamicColor,
            customThemes = s.customThemes,
            fontGroupId = font.fontGroupId,
            customFontGroups = font.customFontGroups,
            fontSize = font.fontSize,
            fontWeight = font.fontWeight,
            avatarSurge = effect.avatarSurge,
            messageAnimation = effect.messageAnimation,
            glassBlur = effect.glassBlur,
            sidebarMode = effect.sidebarMode,
            scrollBounce = effect.scrollBounce,
            chatHeaderStyle = effect.chatHeaderStyle,
            markdown = preference.markdown,
            latex = preference.latex,
            mermaid = preference.mermaid,
            html = preference.html,
            richHtml = preference.richHtml,
            autoScroll = preference.autoScroll,
            haptic = preference.haptic,
            navButton = preference.navButton,
            restoreLastSession = preference.restoreLastSession,
            userAvatar = preference.userAvatar,
            messageBubble = preference.messageBubble,
            assistantHeader = preference.assistantHeader,
            dateTime = preference.dateTime,
            tokenStats = preference.tokenStats,
            foldThinking = preference.foldThinking,
            httpBody = preference.httpBody,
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

    /** 滚动回弹开关：只写仓库（真值经 effectSettings 流回流，与其它动效开关同款）。 */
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

    fun onGlassBlurToggle(enabled: Boolean) {
        viewModelScope.launch {
            settingsRepository.setGlassBlur(enabled)
        }
    }

    fun onSidebarModeSelect(mode: SidebarMode) {
        viewModelScope.launch {
            settingsRepository.setSidebarMode(mode)
        }
    }

    fun onChatHeaderStyleSelect(style: ChatHeaderStyle) {
        viewModelScope.launch {
            settingsRepository.setChatHeaderStyle(style)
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

    fun onRichHtmlToggle(enabled: Boolean) {
        viewModelScope.launch { settingsRepository.setRichHtml(enabled) }
    }

    fun onAutoScrollToggle(enabled: Boolean) {
        viewModelScope.launch { settingsRepository.setAutoScroll(enabled) }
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

    fun onFoldThinkingToggle(enabled: Boolean) {
        viewModelScope.launch { settingsRepository.setFoldThinking(enabled) }
    }

    fun onHttpBodyToggle(enabled: Boolean) {
        viewModelScope.launch { settingsRepository.setHttpBody(enabled) }
    }

    /** 新建或编辑自定义主题：同 id 视为编辑（替换），否则追加；保存后自动选中该主题。 */
    fun onSaveCustomTheme(theme: CustomTheme) {
        viewModelScope.launch {
            val current = settingsRepository.themeSettings.first()
            val exists = current.customThemes.any { it.id == theme.id }
            val newThemes = if (exists) {
                current.customThemes.map { if (it.id == theme.id) theme else it }
            } else {
                current.customThemes + theme
            }
            settingsRepository.setCustomThemes(newThemes)
            settingsRepository.setThemeId(theme.id)
        }
    }

    /** 删除自定义主题；若删除的是当前选中项，回退到默认品牌蓝。 */
    fun onDeleteCustomTheme(theme: CustomTheme) {
        viewModelScope.launch {
            val current = settingsRepository.themeSettings.first()
            settingsRepository.setCustomThemes(current.customThemes.filter { it.id != theme.id })
            if (current.themeId == theme.id) {
                settingsRepository.setThemeId(ThemeSettings.DEFAULT_THEME_ID)
            }
        }
    }

    /** 新建或编辑自定义字体组：同 id 视为编辑（替换），否则追加；保存后自动选中该字体组。 */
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

    /** 删除自定义字体组；若删除的是当前选中项，回退到默认字体组。 */
    fun onDeleteCustomFontGroup(group: CustomFontGroup) {
        viewModelScope.launch {
            val current = settingsRepository.fontSettings.first()
            settingsRepository.setCustomFontGroups(current.customFontGroups.filter { it.id != group.id })
            if (current.fontGroupId == group.id) {
                settingsRepository.setFontGroupId(FontSettings.DEFAULT_FONT_GROUP_ID)
            }
        }
    }
}