package com.mine.mio.core.datastore

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import com.mine.mio.core.model.ChatBackgroundSettings
import com.mine.mio.core.model.ColorMode
import com.mine.mio.core.model.CustomFontGroup
import com.mine.mio.core.model.CustomTheme
import com.mine.mio.core.model.EffectSettings
import com.mine.mio.core.model.FontSettings
import com.mine.mio.core.model.SidebarMode
import com.mine.mio.core.model.StyleTuningValue
import com.mine.mio.core.model.ThemeSettings
import com.mine.mio.core.model.UserProfile
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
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
    private val keyStyleKitId = stringPreferencesKey("style_kit_id")
    private val keyStyleTuning = stringPreferencesKey("style_tuning_v1")
    private val keyEffectWriteVer = longPreferencesKey("effect_write_ver")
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
    private val effectWriteMutex = Mutex()
    private val effectMirrorSyncLock = Any()
    private val lastMirroredEffectVer = AtomicLong(-1L)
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
        (prefs[keyEffectWriteVer] ?: 0L) to readEffectSettings(prefs)
    }.onEach { (ver, settings) ->
        synchronized(effectMirrorSyncLock) {
            if (ver >= lastMirroredEffectVer.get()) {
                lastMirroredEffectVer.set(ver)
                effectMirror.write(settings)
            }
        }
    }.map { (_, settings) -> settings }

    fun effectSettingsSnapshot(): EffectSettings = effectMirror.snapshot()

    suspend fun setStyleKitId(id: String) {
        editEffectPrefs { prefs -> prefs[keyStyleKitId] = id.trim() }
    }

    suspend fun setStyleTuningValue(styleKitId: String, key: String, value: StyleTuningValue) {
        val cleanKey = key.trim()
        val kitId = styleKitId.trim()
        if (kitId.isEmpty() || cleanKey.isEmpty() || !StyleTuningCodec.isValidValue(value)) return
        editEffectPrefs { prefs ->
            val next = StyleTuningCodec.decodeTuningV1Values(prefs[keyStyleTuning]).toMutableMap()
            next[kitId] = next[kitId].orEmpty() + (cleanKey to value)
            prefs[keyStyleTuning] = StyleTuningCodec.encodeTuningByStyleKit(next)
        }
    }

    suspend fun resetStyleTuning(styleKitId: String) {
        val kitId = styleKitId.trim()
        if (kitId.isEmpty()) return
        editEffectPrefs { prefs ->
            val next = StyleTuningCodec.decodeTuningV1Values(prefs[keyStyleTuning]).toMutableMap()
            next.remove(kitId)
            prefs[keyStyleTuning] = StyleTuningCodec.encodeTuningByStyleKit(next)
        }
    }

    suspend fun setSidebarMode(mode: SidebarMode) {
        editEffectPrefs { prefs -> prefs[keySidebarMode] = mode.name }
    }

    private suspend fun editEffectPrefs(transform: (MutablePreferences) -> Unit) {
        effectWriteMutex.withLock {
            var committedVer = 0L
            val updated = store.edit { prefs ->
                transform(prefs)
                committedVer = (prefs[keyEffectWriteVer] ?: 0L) + 1L
                prefs[keyEffectWriteVer] = committedVer
            }
            val snapshot = readEffectSettings(updated)
            synchronized(effectMirrorSyncLock) {
                if (committedVer >= lastMirroredEffectVer.get()) {
                    lastMirroredEffectVer.set(committedVer)
                    effectMirror.write(snapshot)
                }
            }
        }
    }

    private fun readEffectSettings(prefs: Preferences): EffectSettings =
        EffectSettings(
            styleKitId = prefs[keyStyleKitId]?.trim().orEmpty(),
            sidebarMode = prefs[keySidebarMode]
                ?.let { runCatching { SidebarMode.valueOf(it) }.getOrNull() }
                ?: SidebarMode.Overlay,
            tuningByStyleKit = StyleTuningCodec.decodeTuningV1Values(prefs[keyStyleTuning]),
        )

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
