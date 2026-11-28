package com.mine.mio.core.datastore

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import com.mine.mio.core.model.ColorMode
import com.mine.mio.core.model.CustomFontGroup
import com.mine.mio.core.model.CustomTheme
import com.mine.mio.core.model.EffectSettings
import com.mine.mio.core.model.FontSettings
import com.mine.mio.core.model.PageLayoutMode
import com.mine.mio.core.model.SidebarMode
import com.mine.mio.core.model.SurfaceStyleMode
import com.mine.mio.core.model.ThemeSettings
import com.mine.mio.core.model.UserProfile
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

// 主题/特效/档案/字体/崩溃日志等个性化设置的 DataStore 读写（与偏好域共用同一 settings 文件），供 SettingsRepositoryImpl 调用
class SettingsDataStore(
    private val store: DataStore<Preferences>,
    mirrors: SyncMirrorPrefs = NoOpSyncMirrorPrefs,
) {

    private val keyColorMode = stringPreferencesKey("color_mode")
    private val keyDynamicColor = booleanPreferencesKey("dynamic_color")
    private val customThemeStore = CustomThemeStore(store)
    private val keyAvatarSurge = booleanPreferencesKey("avatar_surge")
    private val keyMessageAnimation = booleanPreferencesKey("message_animation")
    private val keyScrollBounce = booleanPreferencesKey("scroll_bounce")
    private val keySurfaceStyleMode = stringPreferencesKey("surface_style_mode")
    private val legacyKeyGlassBlur = booleanPreferencesKey("glass_blur")
    private val legacyKeyNavBarMode = stringPreferencesKey("nav_bar_mode")
    private val keySidebarMode = stringPreferencesKey("sidebar_mode")
    private val keyPageLayoutMode = stringPreferencesKey("page_layout_mode")
    private val keyProfileName = stringPreferencesKey("user_name")
    private val keyProfileAvatar = stringPreferencesKey("user_avatar_ref")
    private val keyProfilePersona = stringPreferencesKey("user_persona")
    private val keyFontGroupId = stringPreferencesKey("font_group")
    private val keyCustomFonts = stringPreferencesKey("custom_fonts")
    private val keyFontSize = intPreferencesKey("font_size")
    private val keyFontWeight = intPreferencesKey("font_weight")
    private val keyCrashAutoLog = booleanPreferencesKey("crash_auto_log")

    private val json = Json { ignoreUnknownKeys = true }
    private val themeMirror = ThemeMirror(mirrors)
    private val profileMirror = ProfileMirror(mirrors)
    private val effectMirror = EffectMirror(mirrors)

    val themeSettings: Flow<ThemeSettings> = store.data.map { prefs ->
        ThemeSettings(
            colorMode = prefs[keyColorMode]
                ?.let { runCatching { ColorMode.valueOf(it) }.getOrNull() }
                ?: ColorMode.System,
            themeId = prefs[themeIdKey] ?: ThemeSettings.DEFAULT_THEME_ID,
            dynamicColor = prefs[keyDynamicColor] ?: false,
            customThemes = runCatching { customThemeStore.read(prefs) }.getOrDefault(emptyList()),
        )
    }.onEach { themeMirror.write(it) }

    fun themeSettingsSnapshot(): ThemeSettings = themeMirror.snapshot()

    suspend fun setColorMode(mode: ColorMode) {
        store.edit { prefs -> prefs[keyColorMode] = mode.name }
    }

    suspend fun setThemeId(id: String) {
        store.edit { prefs -> prefs[themeIdKey] = id }
    }

    suspend fun setDynamicColor(enabled: Boolean) {
        store.edit { prefs -> prefs[keyDynamicColor] = enabled }
    }

    suspend fun createCustomTheme(theme: CustomTheme) = customThemeStore.create(theme)

    suspend fun updateCustomTheme(theme: CustomTheme): Boolean = customThemeStore.update(theme)

    suspend fun deleteCustomTheme(id: String) = customThemeStore.delete(id)

    val effectSettings: Flow<EffectSettings> = store.data.map { prefs ->
        val mode = prefs[keySurfaceStyleMode]
            ?.let { runCatching { SurfaceStyleMode.valueOf(it) }.getOrNull() }
            ?: run {
                val legacyGlass = (prefs[legacyKeyGlassBlur] == true) || prefs[legacyKeyNavBarMode] == "Glass"
                if (legacyGlass) SurfaceStyleMode.Glass else SurfaceStyleMode.Texture
            }
        EffectSettings(
            avatarSurge = prefs[keyAvatarSurge] ?: true,
            messageAnimation = prefs[keyMessageAnimation] ?: false,
            scrollBounce = prefs[keyScrollBounce] ?: false,
            surfaceStyleMode = mode,
            sidebarMode = prefs[keySidebarMode]
                ?.let { runCatching { SidebarMode.valueOf(it) }.getOrNull() }
                ?: SidebarMode.Overlay,
            pageLayoutMode = prefs[keyPageLayoutMode]
                ?.let { runCatching { PageLayoutMode.valueOf(it) }.getOrNull() }
                ?: PageLayoutMode.Simple,
        )
    }.onEach { effectMirror.write(it) }

    fun effectSettingsSnapshot(): EffectSettings = effectMirror.snapshot()

    suspend fun setAvatarSurge(enabled: Boolean) {
        store.edit { prefs -> prefs[keyAvatarSurge] = enabled }
    }

    suspend fun setScrollBounce(enabled: Boolean) {
        store.edit { prefs -> prefs[keyScrollBounce] = enabled }
    }

    suspend fun setMessageAnimation(enabled: Boolean) {
        store.edit { prefs -> prefs[keyMessageAnimation] = enabled }
    }

    suspend fun setSurfaceStyleMode(mode: SurfaceStyleMode) {
        store.edit { prefs -> prefs[keySurfaceStyleMode] = mode.name }
    }

    suspend fun setSidebarMode(mode: SidebarMode) {
        store.edit { prefs -> prefs[keySidebarMode] = mode.name }
    }

    suspend fun setPageLayoutMode(mode: PageLayoutMode) {
        store.edit { prefs -> prefs[keyPageLayoutMode] = mode.name }
    }

    val userProfile: Flow<UserProfile> = store.data.map { prefs ->
        UserProfile(
            name = prefs[keyProfileName] ?: UserProfile.DEFAULT_USER_NAME,
            avatar = prefs[keyProfileAvatar]?.takeIf { it.isNotBlank() } ?: "",
            persona = prefs[keyProfilePersona] ?: "",
        )
    }.onEach { profileMirror.write(it) }

    fun userProfileSnapshot(): UserProfile = profileMirror.snapshot()

    suspend fun setProfileName(name: String) { store.edit { prefs -> prefs[keyProfileName] = name } }

    suspend fun setProfileAvatar(avatar: String) { store.edit { prefs -> prefs[keyProfileAvatar] = avatar } }

    suspend fun setProfilePersona(persona: String) { store.edit { prefs -> prefs[keyProfilePersona] = persona } }

    val fontSettings: Flow<FontSettings> = store.data.map { prefs ->
        FontSettings(
            fontGroupId = prefs[keyFontGroupId] ?: FontSettings.DEFAULT_FONT_GROUP_ID,
            customFontGroups = prefs[keyCustomFonts]
                ?.let { runCatching { json.decodeFromString<List<CustomFontGroup>>(it) }.getOrNull() }
                ?: emptyList(),
            fontSize = (prefs[keyFontSize] ?: FontSettings.DEFAULT_FONT_SIZE)
                .coerceIn(FontSettings.MIN_FONT_SIZE, FontSettings.MAX_FONT_SIZE),
            fontWeight = (prefs[keyFontWeight] ?: FontSettings.DEFAULT_FONT_WEIGHT)
                .let { if (it in FontSettings.FONT_WEIGHTS) it else FontSettings.DEFAULT_FONT_WEIGHT },
        )
    }

    suspend fun setFontGroupId(id: String) {
        store.edit { prefs -> prefs[keyFontGroupId] = id }
    }

    suspend fun setCustomFontGroups(groups: List<CustomFontGroup>) {
        store.edit { prefs -> prefs[keyCustomFonts] = json.encodeToString(groups) }
    }

    suspend fun setFontSize(size: Int) {
        store.edit { prefs -> prefs[keyFontSize] = size }
    }

    suspend fun setFontWeight(weight: Int) {
        store.edit { prefs -> prefs[keyFontWeight] = weight }
    }

    val crashAutoLogEnabled: Flow<Boolean> = store.data.map { prefs ->
        prefs[keyCrashAutoLog] ?: false
    }

    suspend fun setCrashAutoLogEnabled(enabled: Boolean) {
        store.edit { prefs -> prefs[keyCrashAutoLog] = enabled }
    }
}
