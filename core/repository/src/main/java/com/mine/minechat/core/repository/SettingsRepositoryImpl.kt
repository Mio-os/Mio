package com.mine.minechat.core.repository

import com.mine.minechat.core.datastore.SettingsDataStore
import com.mine.minechat.core.model.AssistantHeaderDisplay
import com.mine.minechat.core.model.ColorMode
import com.mine.minechat.core.model.CustomFontGroup
import com.mine.minechat.core.model.CustomTheme
import com.mine.minechat.core.model.EffectSettings
import com.mine.minechat.core.model.FontSettings
import com.mine.minechat.core.model.PreferenceSettings
import com.mine.minechat.core.model.SidebarMode
import com.mine.minechat.core.model.ThemeSettings
import com.mine.minechat.core.model.UserProfile
import com.mine.minechat.core.domain.repository.SettingsRepository
import kotlinx.coroutines.flow.Flow

/**
 * 个性化设置仓库实现：落地到 Preferences DataStore。
 */
class SettingsRepositoryImpl(
    private val settingsDataStore: SettingsDataStore,
) : SettingsRepository {

    override val themeSettings: Flow<ThemeSettings> = settingsDataStore.themeSettings

    override fun themeSettingsSnapshot(): ThemeSettings = settingsDataStore.themeSettingsSnapshot()

    override val effectSettings: Flow<EffectSettings> = settingsDataStore.effectSettings

    override val preferenceSettings: Flow<PreferenceSettings> = settingsDataStore.preferenceSettings

    override val userProfile: Flow<UserProfile> = settingsDataStore.userProfile

    override fun userProfileSnapshot(): UserProfile = settingsDataStore.userProfileSnapshot()

    override val fontSettings: Flow<FontSettings> = settingsDataStore.fontSettings

    override val crashAutoLogEnabled: Flow<Boolean> = settingsDataStore.crashAutoLogEnabled

    override suspend fun setColorMode(mode: ColorMode) {
        settingsDataStore.setColorMode(mode)
    }

    override suspend fun setThemeId(id: String) {
        settingsDataStore.setThemeId(id)
    }

    override suspend fun setDynamicColor(enabled: Boolean) {
        settingsDataStore.setDynamicColor(enabled)
    }

    override suspend fun setCustomThemes(themes: List<CustomTheme>) {
        settingsDataStore.setCustomThemes(themes)
    }

    override suspend fun setMessageAnimation(enabled: Boolean) {
        settingsDataStore.setMessageAnimation(enabled)
    }

    override suspend fun setGlassBlur(enabled: Boolean) {
        settingsDataStore.setGlassBlur(enabled)
    }

    override suspend fun setSidebarMode(mode: SidebarMode) {
        settingsDataStore.setSidebarMode(mode)
    }

    override suspend fun setAvatarSurge(enabled: Boolean) {
        settingsDataStore.setAvatarSurge(enabled)
    }

    override suspend fun setMarkdown(enabled: Boolean) { settingsDataStore.setMarkdown(enabled) }

    override suspend fun setLatex(enabled: Boolean) { settingsDataStore.setLatex(enabled) }

    override suspend fun setMermaid(enabled: Boolean) { settingsDataStore.setMermaid(enabled) }

    override suspend fun setHtml(enabled: Boolean) { settingsDataStore.setHtml(enabled) }

    override suspend fun setRichHtml(enabled: Boolean) { settingsDataStore.setRichHtml(enabled) }

    override suspend fun setAutoScroll(enabled: Boolean) { settingsDataStore.setAutoScroll(enabled) }

    override suspend fun setHaptic(enabled: Boolean) { settingsDataStore.setHaptic(enabled) }

    override suspend fun setNavButton(enabled: Boolean) { settingsDataStore.setNavButton(enabled) }

    override suspend fun setRestoreLastSession(enabled: Boolean) { settingsDataStore.setRestoreLastSession(enabled) }

    override suspend fun setUserAvatar(enabled: Boolean) { settingsDataStore.setUserAvatar(enabled) }

    override suspend fun setMessageBubble(enabled: Boolean) { settingsDataStore.setMessageBubble(enabled) }

    override suspend fun setAssistantHeader(display: AssistantHeaderDisplay) { settingsDataStore.setAssistantHeader(display) }

    override suspend fun setDateTime(enabled: Boolean) { settingsDataStore.setDateTime(enabled) }

    override suspend fun setTokenStats(enabled: Boolean) { settingsDataStore.setTokenStats(enabled) }

    override suspend fun setFoldThinking(enabled: Boolean) { settingsDataStore.setFoldThinking(enabled) }

    override suspend fun setHttpBody(enabled: Boolean) { settingsDataStore.setHttpBody(enabled) }

    override suspend fun setProfileName(name: String) { settingsDataStore.setProfileName(name) }

    override suspend fun setProfileAvatar(avatar: String) { settingsDataStore.setProfileAvatar(avatar) }

    override suspend fun setProfilePersona(persona: String) { settingsDataStore.setProfilePersona(persona) }

    override suspend fun setFontGroupId(id: String) {
        settingsDataStore.setFontGroupId(id)
    }

    override suspend fun setCustomFontGroups(groups: List<CustomFontGroup>) {
        settingsDataStore.setCustomFontGroups(groups)
    }

    override suspend fun setFontSize(size: Int) {
        settingsDataStore.setFontSize(size)
    }

    override suspend fun setFontWeight(weight: Int) {
        settingsDataStore.setFontWeight(weight)
    }

    override suspend fun setCrashAutoLogEnabled(enabled: Boolean) {
        settingsDataStore.setCrashAutoLogEnabled(enabled)
    }
}