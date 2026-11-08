package com.mine.minechat.feature.settings

import com.mine.minechat.core.domain.repository.SettingsRepository
import com.mine.minechat.core.model.AssistantHeaderDisplay
import com.mine.minechat.core.model.ChatHeaderStyle
import com.mine.minechat.core.model.ColorMode
import com.mine.minechat.core.model.CustomFontGroup
import com.mine.minechat.core.model.CustomTheme
import com.mine.minechat.core.model.EffectSettings
import com.mine.minechat.core.model.FontSettings
import com.mine.minechat.core.model.PreferenceSettings
import com.mine.minechat.core.model.SidebarMode
import com.mine.minechat.core.model.ThemeSettings
import com.mine.minechat.core.model.UserProfile
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow

// 布局冒烟测试专用夹具：SettingsRepository 空实现（四条设置流 + 写入口全 no-op）+ SettingsViewModel 构造器
// 纯 JVM 测试无 Koin 容器，显式传入本仓库让 Screen 拿到全默认 UiState 完成测量
internal class SettingsLayoutRepo(
    theme: ThemeSettings = ThemeSettings(),
    effect: EffectSettings = EffectSettings(),
    preference: PreferenceSettings = PreferenceSettings(),
    font: FontSettings = FontSettings(),
) : SettingsRepository {

    private val themeFlow = MutableStateFlow(theme)
    private val effectFlow = MutableStateFlow(effect)
    private val preferenceFlow = MutableStateFlow(preference)
    private val fontFlow = MutableStateFlow(font)
    private val profileFlow = MutableStateFlow(UserProfile())

    override val themeSettings: Flow<ThemeSettings> get() = themeFlow
    override val effectSettings: Flow<EffectSettings> get() = effectFlow
    override val preferenceSettings: Flow<PreferenceSettings> get() = preferenceFlow
    override val fontSettings: Flow<FontSettings> get() = fontFlow
    override val userProfile: Flow<UserProfile> get() = profileFlow
    override val crashAutoLogEnabled: Flow<Boolean> get() = MutableStateFlow(false)

    override val materialConfig: Flow<String> get() = MutableStateFlow("")

    override fun themeSettingsSnapshot(): ThemeSettings = themeFlow.value
    override fun effectSettingsSnapshot(): EffectSettings = effectFlow.value
    override fun preferenceSettingsSnapshot(): PreferenceSettings = preferenceFlow.value
    override fun userProfileSnapshot(): UserProfile = profileFlow.value

    override suspend fun setColorMode(mode: ColorMode) = Unit
    override suspend fun setThemeId(id: String) = Unit
    override suspend fun setDynamicColor(enabled: Boolean) = Unit
    override suspend fun setCustomThemes(themes: List<CustomTheme>) = Unit
    override suspend fun setMessageAnimation(enabled: Boolean) = Unit
    override suspend fun setGlassBlur(enabled: Boolean) = Unit
    override suspend fun setSidebarMode(mode: SidebarMode) = Unit
    override suspend fun setChatHeaderStyle(style: ChatHeaderStyle) = Unit
    override suspend fun setScrollBounce(enabled: Boolean) = Unit
    override suspend fun setAvatarSurge(enabled: Boolean) = Unit
    override suspend fun setMarkdown(enabled: Boolean) = Unit
    override suspend fun setLatex(enabled: Boolean) = Unit
    override suspend fun setMermaid(enabled: Boolean) = Unit
    override suspend fun setHtml(enabled: Boolean) = Unit
    override suspend fun setRichHtml(enabled: Boolean) = Unit
    override suspend fun setAutoScroll(enabled: Boolean) = Unit
    override suspend fun setHaptic(enabled: Boolean) = Unit
    override suspend fun setNavButton(enabled: Boolean) = Unit
    override suspend fun setRestoreLastSession(enabled: Boolean) = Unit
    override suspend fun setUserAvatar(enabled: Boolean) = Unit
    override suspend fun setMessageBubble(enabled: Boolean) = Unit
    override suspend fun setAssistantHeader(display: AssistantHeaderDisplay) = Unit
    override suspend fun setDateTime(enabled: Boolean) = Unit
    override suspend fun setTokenStats(enabled: Boolean) = Unit
    override suspend fun setFoldThinking(enabled: Boolean) = Unit
    override suspend fun setHttpBody(enabled: Boolean) = Unit
    override suspend fun setProfileName(name: String) = Unit
    override suspend fun setProfileAvatar(avatar: String) = Unit
    override suspend fun setProfilePersona(persona: String) = Unit
    override suspend fun setFontGroupId(id: String) = Unit
    override suspend fun setCustomFontGroups(groups: List<CustomFontGroup>) = Unit
    override suspend fun setFontSize(size: Int) = Unit
    override suspend fun setFontWeight(weight: Int) = Unit
    override suspend fun setCrashAutoLogEnabled(enabled: Boolean) = Unit

    override suspend fun setMaterialConfig(json: String) = Unit
}

// 造一个只喂默认/指定设置流的 SettingsViewModel，供各页 Screen 显式传入
internal fun settingsLayoutViewModel(
    theme: ThemeSettings = ThemeSettings(),
    effect: EffectSettings = EffectSettings(),
    preference: PreferenceSettings = PreferenceSettings(),
    font: FontSettings = FontSettings(),
): SettingsViewModel = SettingsViewModel(SettingsLayoutRepo(theme, effect, preference, font))