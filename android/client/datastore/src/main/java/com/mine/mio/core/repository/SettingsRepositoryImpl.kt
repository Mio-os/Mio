package com.mine.mio.core.repository

import com.mine.mio.core.datastore.PreferenceSettingsDataStore
import com.mine.mio.core.datastore.SettingsDataStore
import com.mine.mio.core.model.AssistantHeaderDisplay
import com.mine.mio.core.model.ChatBackgroundSettings
import com.mine.mio.core.model.ColorMode
import com.mine.mio.core.model.CustomFontGroup
import com.mine.mio.core.model.CustomTheme
import com.mine.mio.core.model.EffectSettings
import com.mine.mio.core.model.FontSettings
import com.mine.mio.core.model.PreferenceSettings
import com.mine.mio.core.model.SidebarMode
import com.mine.mio.core.model.StyleTuningValue
import com.mine.mio.core.model.SurfacePackRecipe
import com.mine.mio.core.model.ThemeSettings
import com.mine.mio.core.model.UserProfile
import com.mine.mio.core.domain.repository.SettingsRepository
import kotlinx.coroutines.flow.Flow

// 个性化设置仓库实现：落地到 Preferences DataStore（常规域 + 偏好域两仓）
class SettingsRepositoryImpl(
    private val settingsDataStore: SettingsDataStore,
    private val preferenceDataStore: PreferenceSettingsDataStore,
    private val onAvatarReplaced: suspend (String) -> Unit = {},
    private val onBackgroundRemoved: suspend (String) -> Unit = {},
) : SettingsRepository {

    override val themeSettings: Flow<ThemeSettings> = settingsDataStore.themeSettings

    override fun themeSettingsSnapshot(): ThemeSettings = settingsDataStore.themeSettingsSnapshot()

    override val effectSettings: Flow<EffectSettings> = settingsDataStore.effectSettings

    override fun effectSettingsSnapshot(): EffectSettings = settingsDataStore.effectSettingsSnapshot()

    override val preferenceSettings: Flow<PreferenceSettings> = preferenceDataStore.preferenceSettings

    override fun preferenceSettingsSnapshot(): PreferenceSettings = preferenceDataStore.preferenceSettingsSnapshot()

    override val userProfile: Flow<UserProfile> = settingsDataStore.userProfile

    override fun userProfileSnapshot(): UserProfile = settingsDataStore.userProfileSnapshot()

    override val fontSettings: Flow<FontSettings> = settingsDataStore.fontSettings

    override fun fontSettingsSnapshot(): FontSettings = settingsDataStore.fontSettingsSnapshot()

    override val crashAutoLogEnabled: Flow<Boolean> = settingsDataStore.crashAutoLogEnabled

    override val chatBackgroundSettings: Flow<ChatBackgroundSettings> = settingsDataStore.chatBackgroundSettings

    override fun chatBackgroundSettingsSnapshot(): ChatBackgroundSettings =
        settingsDataStore.chatBackgroundSettingsSnapshot()


    override suspend fun setColorMode(mode: ColorMode) {
        settingsDataStore.setColorMode(mode)
    }

    override suspend fun setThemeId(id: String) {
        settingsDataStore.setThemeId(id)
    }

    override suspend fun setDynamicColor(enabled: Boolean) {
        settingsDataStore.setDynamicColor(enabled)
    }

    override suspend fun createCustomTheme(theme: CustomTheme) = settingsDataStore.createCustomTheme(theme)

    override suspend fun updateCustomTheme(theme: CustomTheme): Boolean =
        settingsDataStore.updateCustomTheme(theme)

    override suspend fun deleteCustomTheme(id: String) = settingsDataStore.deleteCustomTheme(id)

    override suspend fun setMessageAnimation(enabled: Boolean) {
        settingsDataStore.setMessageAnimation(enabled)
    }

    override suspend fun setStyleKitId(id: String) {
        settingsDataStore.setStyleKitId(id)
    }

    override suspend fun setStyleTuningValue(styleKitId: String, key: String, value: StyleTuningValue) {
        settingsDataStore.setStyleTuningValue(styleKitId, key, value)
    }

    override suspend fun resetStyleTuning(styleKitId: String) {
        settingsDataStore.resetStyleTuning(styleKitId)
    }

    @Deprecated("Migrating to StylePack tuningByStyleKit in Task A2")
    @Suppress("DEPRECATION")
    override suspend fun selectStyleSurfacePreset(presetId: String) {
        settingsDataStore.selectStyleSurfacePreset(presetId)
    }

    @Deprecated("Migrating to StylePack tuningByStyleKit in Task A2")
    @Suppress("DEPRECATION")
    override suspend fun updateStyleSurface(recipe: SurfacePackRecipe) {
        settingsDataStore.updateStyleSurface(recipe)
    }

    @Deprecated("Migrating to StylePack tuningByStyleKit in Task A2")
    @Suppress("DEPRECATION")
    override suspend fun resetStyleSurface() {
        settingsDataStore.resetStyleSurface()
    }

    override suspend fun setSidebarMode(mode: SidebarMode) {
        settingsDataStore.setSidebarMode(mode)
    }

    override suspend fun setScrollBounce(enabled: Boolean) {
        settingsDataStore.setScrollBounce(enabled)
    }

    override suspend fun setAvatarSurge(enabled: Boolean) {
        settingsDataStore.setAvatarSurge(enabled)
    }

    override suspend fun setMarkdown(enabled: Boolean) { preferenceDataStore.setMarkdown(enabled) }

    override suspend fun setLatex(enabled: Boolean) { preferenceDataStore.setLatex(enabled) }

    override suspend fun setMermaid(enabled: Boolean) { preferenceDataStore.setMermaid(enabled) }

    override suspend fun setHtml(enabled: Boolean) { preferenceDataStore.setHtml(enabled) }


    override suspend fun setAutoScroll(enabled: Boolean) { preferenceDataStore.setAutoScroll(enabled) }

    override suspend fun setPinUserMessage(enabled: Boolean) { preferenceDataStore.setPinUserMessage(enabled) }

    override suspend fun setHaptic(enabled: Boolean) { preferenceDataStore.setHaptic(enabled) }

    override suspend fun setNavButton(enabled: Boolean) { preferenceDataStore.setNavButton(enabled) }

    override suspend fun setRestoreLastSession(enabled: Boolean) { preferenceDataStore.setRestoreLastSession(enabled) }

    override suspend fun setLiveUpdateNotification(enabled: Boolean) {
        preferenceDataStore.setLiveUpdateNotification(enabled)
    }

    override suspend fun setUserAvatar(enabled: Boolean) { preferenceDataStore.setUserAvatar(enabled) }

    override suspend fun setMessageBubble(enabled: Boolean) { preferenceDataStore.setMessageBubble(enabled) }

    override suspend fun setAssistantHeader(display: AssistantHeaderDisplay) { preferenceDataStore.setAssistantHeader(display) }

    override suspend fun setDateTime(enabled: Boolean) { preferenceDataStore.setDateTime(enabled) }

    override suspend fun setTokenStats(enabled: Boolean) { preferenceDataStore.setTokenStats(enabled) }


    override suspend fun setHttpBody(enabled: Boolean) { preferenceDataStore.setHttpBody(enabled) }

    override suspend fun setProfileName(name: String) { settingsDataStore.setProfileName(name) }

    override suspend fun setProfileAvatar(avatar: String) {
        val oldAvatar = settingsDataStore.userProfileSnapshot().avatar
        settingsDataStore.setProfileAvatar(avatar)
        if (oldAvatar.isNotBlank() && oldAvatar != avatar) {
            onAvatarReplaced(oldAvatar)
        }
    }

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

    override suspend fun setActiveBackground(path: String) {
        settingsDataStore.setActiveBackground(path)
    }

    override suspend fun addBackground(path: String) {
        settingsDataStore.addBackground(path)
    }

    override suspend fun removeBackground(path: String) {
        settingsDataStore.removeBackground(path)
        if (path.isNotBlank()) onBackgroundRemoved(path)
    }

    override suspend fun setUseGradientBackground(enabled: Boolean) {
        settingsDataStore.setUseGradientBackground(enabled)
    }

    override suspend fun setBackgroundOpacity(opacity: Float) {
        settingsDataStore.setBackgroundOpacity(opacity)
    }

    override suspend fun setFollowNodeBackground(enabled: Boolean) {
        settingsDataStore.setFollowNodeBackground(enabled)
    }

}