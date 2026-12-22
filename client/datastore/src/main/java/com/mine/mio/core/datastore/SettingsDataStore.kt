package com.mine.mio.core.datastore

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import com.mine.mio.core.model.ChatBackgroundSettings
import com.mine.mio.core.model.ColorMode
import com.mine.mio.core.model.CustomFontGroup
import com.mine.mio.core.model.CustomTheme
import com.mine.mio.core.model.EffectSettings
import com.mine.mio.core.model.FontSettings
import com.mine.mio.core.model.SidebarMode
import com.mine.mio.core.model.SurfacePackRecipe
import com.mine.mio.core.model.SurfacePackRecipes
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
    private val keyStyleKitId = stringPreferencesKey("style_kit_id")
    private val keySurfaceByStyle = stringPreferencesKey("surface_by_style_v2")
    private val keySidebarMode = stringPreferencesKey("sidebar_mode")
    private val keyProfileName = stringPreferencesKey("user_name")
    private val keyProfileAvatar = stringPreferencesKey("user_avatar_ref")
    private val keyProfilePersona = stringPreferencesKey("user_persona")
    private val keyFontGroupId = stringPreferencesKey("font_group")
    private val keyCustomFonts = stringPreferencesKey("custom_fonts")
    private val keyFontSize = intPreferencesKey("font_size")
    private val keyFontWeight = intPreferencesKey("font_weight")
    private val keyCrashAutoLog = booleanPreferencesKey("crash_auto_log")
    private val keyChatBgActive = stringPreferencesKey("chat_bg_active")
    private val keyChatBgSaved = stringPreferencesKey("chat_bg_saved")
    private val keyChatBgGradient = booleanPreferencesKey("chat_bg_gradient")
    private val keyChatBgOpacity = floatPreferencesKey("chat_bg_opacity")
    private val keyChatBgFollowNode = booleanPreferencesKey("chat_bg_follow_node")

    private val json = Json { ignoreUnknownKeys = true }
    private val themeMirror = ThemeMirror(mirrors)
    private val profileMirror = ProfileMirror(mirrors)
    private val effectMirror = EffectMirror(mirrors)
    private val fontMirror = FontMirror(mirrors)
    private val backgroundMirror = BackgroundMirror(mirrors)

    val themeSettings: Flow<ThemeSettings> = store.data.map { prefs ->
        ThemeSettings(
            colorMode = prefs[keyColorMode]
                ?.let { runCatching { ColorMode.valueOf(it) }.getOrNull() }
                ?: ColorMode.System,
            themeId = ThemeSettings.normalizeThemeId(prefs[themeIdKey]),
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
        val surfaceByStyle = decodeSurfaceByStyle(prefs[keySurfaceByStyle])
        EffectSettings(
            avatarSurge = prefs[keyAvatarSurge] ?: true,
            messageAnimation = prefs[keyMessageAnimation] ?: false,
            scrollBounce = prefs[keyScrollBounce] ?: false,
            styleKitId = prefs[keyStyleKitId]?.takeIf { it.isNotBlank() }
                ?: EffectSettings.DEFAULT_STYLE_KIT_ID,
            surfaceByStyleKit = surfaceByStyle,
            sidebarMode = prefs[keySidebarMode]
                ?.let { runCatching { SidebarMode.valueOf(it) }.getOrNull() }
                ?: SidebarMode.Overlay,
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

    suspend fun setStyleKitId(id: String) {
        store.edit { prefs -> prefs[keyStyleKitId] = id }
    }

    suspend fun selectStyleSurfacePreset(presetId: String) {
        val preset = SurfacePackRecipes.builtIn.firstOrNull { it.id == presetId } ?: return
        updateStyleSurface(preset)
    }

    suspend fun updateStyleSurface(recipe: SurfacePackRecipe) {
        store.edit { prefs ->
            val kitId = prefs[keyStyleKitId]?.takeIf { it.isNotBlank() }
                ?: EffectSettings.DEFAULT_STYLE_KIT_ID
            val defaultRecipe = SurfacePackRecipes.defaultForStyleKit(kitId)
            val normalized = recipe.copy(id = "$kitId-surface", builtIn = false).normalized("$kitId-surface")
            val next = decodeSurfaceByStyle(prefs[keySurfaceByStyle]).toMutableMap()
            if (normalized.isOpticallyEqual(defaultRecipe)) {
                next.remove(kitId)
            } else {
                next[kitId] = normalized
            }
            prefs[keySurfaceByStyle] = json.encodeToString(next)
        }
    }

    suspend fun resetStyleSurface() {
        store.edit { prefs ->
            val kitId = prefs[keyStyleKitId]?.takeIf { it.isNotBlank() }
                ?: EffectSettings.DEFAULT_STYLE_KIT_ID
            val next = decodeSurfaceByStyle(prefs[keySurfaceByStyle]).toMutableMap()
            next.remove(kitId)
            prefs[keySurfaceByStyle] = json.encodeToString(next)
        }
    }

    private fun decodeSurfaceByStyle(raw: String?): Map<String, SurfacePackRecipe> =
        raw?.let {
            runCatching { json.decodeFromString<Map<String, SurfacePackRecipe>>(it) }.getOrNull()
        }?.mapValues { (kitId, recipe) ->
            recipe.copy(id = "$kitId-surface", builtIn = false).normalized("$kitId-surface")
        } ?: emptyMap()

    suspend fun setSidebarMode(mode: SidebarMode) {
        store.edit { prefs -> prefs[keySidebarMode] = mode.name }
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
    }.onEach { fontMirror.write(it) }

    fun fontSettingsSnapshot(): FontSettings = fontMirror.snapshot()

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

    val chatBackgroundSettings: Flow<ChatBackgroundSettings> = store.data.map { prefs ->
        val saved = prefs[keyChatBgSaved]
            ?.let { runCatching { json.decodeFromString<List<String>>(it) }.getOrNull() }
            ?: emptyList()
        val active = prefs[keyChatBgActive].orEmpty()
        val useGradient = prefs[keyChatBgGradient] ?: false
        val followNode = prefs[keyChatBgFollowNode] ?: (active.isBlank() && !useGradient)
        ChatBackgroundSettings(
            activeBackground = active,
            savedBackgrounds = saved,
            useGradientBackground = useGradient,
            backgroundOpacity = (prefs[keyChatBgOpacity] ?: 1.0f).coerceIn(0f, 1f),
            followNodeBackground = followNode,
        )
    }.onEach { backgroundMirror.write(it) }

    fun chatBackgroundSettingsSnapshot(): ChatBackgroundSettings = backgroundMirror.snapshot()

    suspend fun setActiveBackground(path: String) {
        val trimmed = path.trim()
        store.edit { prefs ->
            if (keyChatBgFollowNode !in prefs) {
                prefs[keyChatBgFollowNode] = false
            }
            prefs[keyChatBgActive] = trimmed
            if (trimmed.isNotBlank()) {
                prefs[keyChatBgGradient] = false
                val current = prefs[keyChatBgSaved]
                    ?.let { runCatching { json.decodeFromString<List<String>>(it) }.getOrNull() }
                    ?: emptyList()
                if (trimmed !in current) {
                    prefs[keyChatBgSaved] = json.encodeToString(listOf(trimmed) + current)
                }
            }
        }
    }

    suspend fun addBackground(path: String) {
        val trimmed = path.trim()
        if (trimmed.isBlank()) return
        store.edit { prefs ->
            if (keyChatBgFollowNode !in prefs) {
                prefs[keyChatBgFollowNode] = false
            }
            val current = prefs[keyChatBgSaved]
                ?.let { runCatching { json.decodeFromString<List<String>>(it) }.getOrNull() }
                ?: emptyList()
            val next = if (trimmed in current) current else listOf(trimmed) + current
            prefs[keyChatBgSaved] = json.encodeToString(next)
            prefs[keyChatBgActive] = trimmed
            prefs[keyChatBgGradient] = false
        }
    }

    suspend fun removeBackground(path: String) {
        store.edit { prefs ->
            if (keyChatBgFollowNode !in prefs) {
                prefs[keyChatBgFollowNode] = false
            }
            val current = prefs[keyChatBgSaved]
                ?.let { runCatching { json.decodeFromString<List<String>>(it) }.getOrNull() }
                ?: emptyList()
            val next = current.filterNot { it == path }
            prefs[keyChatBgSaved] = json.encodeToString(next)
            if (prefs[keyChatBgActive] == path) {
                prefs[keyChatBgActive] = ""
            }
        }
    }

    suspend fun setUseGradientBackground(enabled: Boolean) {
        store.edit { prefs ->
            if (keyChatBgFollowNode !in prefs) {
                prefs[keyChatBgFollowNode] = false
            }
            prefs[keyChatBgGradient] = enabled
        }
    }

    suspend fun setBackgroundOpacity(opacity: Float) {
        store.edit { prefs -> prefs[keyChatBgOpacity] = opacity.coerceIn(0f, 1f) }
    }

    suspend fun setFollowNodeBackground(enabled: Boolean) {
        store.edit { prefs -> prefs[keyChatBgFollowNode] = enabled }
    }
}
