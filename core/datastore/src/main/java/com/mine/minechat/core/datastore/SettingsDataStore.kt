package com.mine.minechat.core.datastore

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.mine.minechat.core.model.ChatHeaderStyle
import com.mine.minechat.core.model.ColorMode
import com.mine.minechat.core.model.CustomFontGroup
import com.mine.minechat.core.model.CustomTheme
import com.mine.minechat.core.model.EffectSettings
import com.mine.minechat.core.model.FontSettings
import com.mine.minechat.core.model.SidebarMode
import com.mine.minechat.core.model.ThemeSettings
import com.mine.minechat.core.model.UserProfile
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

// name 决定落地文件：<filesDir>/datastore/settings.preferences_pb；internal = 偏好域拆出后
// 与 [PreferenceSettingsDataStore] 共用同一 DataStore 实例（同一文件多实例 = 禁）
internal val Context.settingsDataStore: DataStore<Preferences> by preferencesDataStore(name = "settings")

/**
 * 个性化设置（主题 / 特效 / 档案 / 字体 / 崩溃日志）的 DataStore 底层读写；偏好域拆至
 * [PreferenceSettingsDataStore]（行数触 300 硬门 + 偏好镜像立项自成一体），仍共用同一 DataStore 文件。
 * 不直接暴露给 app，只经 SettingsRepositoryImpl 调用。
 */
class SettingsDataStore(private val context: Context) {

    private val keyColorMode = stringPreferencesKey("color_mode")
    private val keyThemeId = stringPreferencesKey("theme_id")
    private val keyDynamicColor = booleanPreferencesKey("dynamic_color")
    private val keyCustomThemes = stringPreferencesKey("custom_themes")
    private val keyAvatarSurge = booleanPreferencesKey("avatar_surge")
    private val keyMessageAnimation = booleanPreferencesKey("message_animation")
    private val keyScrollBounce = booleanPreferencesKey("scroll_bounce")
    // 毛玻璃效果（全局一闸）：新 key；旧 input_blur / bubble_blur 已弃用不读（残留数据无消费方，清数据即净）
    private val keyGlassBlur = booleanPreferencesKey("glass_blur")
    private val keySidebarMode = stringPreferencesKey("sidebar_mode")
    // 顶栏布局：简洁 / 普通
    private val keyChatHeaderStyle = stringPreferencesKey("chat_header_style")
    // 用户档案（侧边栏底部用户身份 + 用户设定）
    private val keyProfileName = stringPreferencesKey("user_name")
    private val keyProfileAvatar = stringPreferencesKey("user_avatar_ref")
    private val keyProfilePersona = stringPreferencesKey("user_persona")
    private val keyFontGroupId = stringPreferencesKey("font_group")
    private val keyCustomFonts = stringPreferencesKey("custom_fonts")
    private val keyFontSize = intPreferencesKey("font_size")
    private val keyFontWeight = intPreferencesKey("font_weight")
    // 崩溃兜底调试：常开日志开关（开启后应用启动即自动录制 logcat，崩溃时自动留档）
    private val keyCrashAutoLog = booleanPreferencesKey("crash_auto_log")

    // 自定义主题列表以 JSON 字符串落盘；ignoreUnknownKeys 兜底字段增删向后兼容
    private val json = Json { ignoreUnknownKeys = true }

    // 主题四键 SP 镜像（首帧同步快照，见 ThemeMirror KDoc）：随下方 themeSettings 每次发射同步写入
    private val themeMirror = ThemeMirror(context)

    // 用户档案三键 SP 镜像（首帧同步快照，见 ProfileMirror KDoc）：随下方 userProfile 每次发射同步写入
    private val profileMirror = ProfileMirror(context)

    /** 读主题设置，脏数据兜底回默认值；每次发射顺写 [themeMirror]（首帧快照与权威源天然一致） */
    val themeSettings: Flow<ThemeSettings> = context.settingsDataStore.data.map { prefs ->
        ThemeSettings(
            colorMode = prefs[keyColorMode]
                ?.let { runCatching { ColorMode.valueOf(it) }.getOrNull() }
                ?: ColorMode.System,
            themeId = prefs[keyThemeId] ?: ThemeSettings.DEFAULT_THEME_ID,
            dynamicColor = prefs[keyDynamicColor] ?: false,
            customThemes = prefs[keyCustomThemes]
                ?.let { runCatching { json.decodeFromString<List<CustomTheme>>(it) }.getOrNull() }
                ?: emptyList(),
        )
    }.onEach { themeMirror.write(it) }

    /** 首帧用主题快照（同步读 SP 镜像，非 suspend）：供 MainActivity 的 initialValue，首帧即真主题零闪变。 */
    fun themeSettingsSnapshot(): ThemeSettings = themeMirror.snapshot()

    /** 写入颜色模式（enum.name 落盘） */
    suspend fun setColorMode(mode: ColorMode) {
        context.settingsDataStore.edit { prefs -> prefs[keyColorMode] = mode.name }
    }

    /** 写入选中的主题 id */
    suspend fun setThemeId(id: String) {
        context.settingsDataStore.edit { prefs -> prefs[keyThemeId] = id }
    }

    /** 写入动态颜色开关 */
    suspend fun setDynamicColor(enabled: Boolean) {
        context.settingsDataStore.edit { prefs -> prefs[keyDynamicColor] = enabled }
    }

    /** 整体替换自定义主题列表（JSON 落盘） */
    suspend fun setCustomThemes(themes: List<CustomTheme>) {
        context.settingsDataStore.edit { prefs -> prefs[keyCustomThemes] = json.encodeToString(themes) }
    }

    // 特效五键 SP 镜像（首帧同步快照，见 EffectMirror KDoc）：随下方 effectSettings 每次发射同步写入
    private val effectMirror = EffectMirror(context)

    /** 读特效设置，脏数据兜底回默认值；每次发射顺写 [effectMirror]（首帧快照与权威源天然一致） */
    val effectSettings: Flow<EffectSettings> = context.settingsDataStore.data.map { prefs ->
        EffectSettings(
            avatarSurge = prefs[keyAvatarSurge] ?: true,
            messageAnimation = prefs[keyMessageAnimation] ?: false,
            scrollBounce = prefs[keyScrollBounce] ?: false,
            glassBlur = prefs[keyGlassBlur] ?: false,
            sidebarMode = prefs[keySidebarMode]
                ?.let { runCatching { SidebarMode.valueOf(it) }.getOrNull() }
                ?: SidebarMode.Overlay,
            chatHeaderStyle = prefs[keyChatHeaderStyle]
                ?.let { runCatching { ChatHeaderStyle.valueOf(it) }.getOrNull() }
                ?: ChatHeaderStyle.Simple,
        )
    }.onEach { effectMirror.write(it) }

    /**
     * 首帧用特效快照（同步读 SP 镜像，非 suspend）：供 ChatScreen 重进首帧 `initialValue`——
     * 毛玻璃 / 涌动 / 侧边栏模式不再闪一帧默认态再翻真值。
     */
    fun effectSettingsSnapshot(): EffectSettings = effectMirror.snapshot()

    /** 写入消息生成头像涌动开关 */
    suspend fun setAvatarSurge(enabled: Boolean) {
        context.settingsDataStore.edit { prefs -> prefs[keyAvatarSurge] = enabled }
    }

    /** 写入消息生成周期动态动画开关 */
    suspend fun setScrollBounce(enabled: Boolean) {
        context.settingsDataStore.edit { prefs -> prefs[keyScrollBounce] = enabled }
    }

    suspend fun setMessageAnimation(enabled: Boolean) {
        context.settingsDataStore.edit { prefs -> prefs[keyMessageAnimation] = enabled }
    }

    /** 写入毛玻璃效果开关（全局一闸：消息侧玻璃 + 输入框） */
    suspend fun setGlassBlur(enabled: Boolean) {
        context.settingsDataStore.edit { prefs -> prefs[keyGlassBlur] = enabled }
    }

    /** 写入侧边栏模式（enum.name 落盘） */
    suspend fun setSidebarMode(mode: SidebarMode) {
        context.settingsDataStore.edit { prefs -> prefs[keySidebarMode] = mode.name }
    }

    /** 写入顶栏布局（简洁 / 普通，enum.name 落盘） */
    suspend fun setChatHeaderStyle(style: ChatHeaderStyle) {
        context.settingsDataStore.edit { prefs -> prefs[keyChatHeaderStyle] = style.name }
    }

    /** 读用户档案（名称 + 头像 + 设定），脏数据兜底回默认值；每次发射顺写 [profileMirror]（首帧快照与权威源天然一致） */
    val userProfile: Flow<UserProfile> = context.settingsDataStore.data.map { prefs ->
        UserProfile(
            name = prefs[keyProfileName] ?: UserProfile.DEFAULT_USER_NAME,
            avatar = prefs[keyProfileAvatar]?.takeIf { it.isNotBlank() } ?: "",
            persona = prefs[keyProfilePersona] ?: "",
        )
    }.onEach { profileMirror.write(it) }

    /**
     * 首帧用用户档案快照（同步读 SP 镜像，非 suspend）：供头像共享元素两端（设置页签用户头 /
     * 资料页）与聊天页用户头做 `initialValue`，首帧即真头像路径零闪兜底字母（见 [ProfileMirror]）。
     */
    fun userProfileSnapshot(): UserProfile = profileMirror.snapshot()

    /** 写入用户名称 */
    suspend fun setProfileName(name: String) { context.settingsDataStore.edit { prefs -> prefs[keyProfileName] = name } }

    /** 写入用户头像（绝对路径；空串 = 清除、回落首字符） */
    suspend fun setProfileAvatar(avatar: String) { context.settingsDataStore.edit { prefs -> prefs[keyProfileAvatar] = avatar } }

    /** 写入用户设定（人设描述，{{persona}} 宏的数据源；空串 = 未设置） */
    suspend fun setProfilePersona(persona: String) { context.settingsDataStore.edit { prefs -> prefs[keyProfilePersona] = persona } }

    /** 读字体设置（选中字体组 id + 自定义字体组列表），脏数据兜底回默认字体组 */
    val fontSettings: Flow<FontSettings> = context.settingsDataStore.data.map { prefs ->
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

    /** 写入选中的字体组 id（预设或后续自定义） */
    suspend fun setFontGroupId(id: String) {
        context.settingsDataStore.edit { prefs -> prefs[keyFontGroupId] = id }
    }

    /** 整体替换自定义字体组列表（JSON 落盘） */
    suspend fun setCustomFontGroups(groups: List<CustomFontGroup>) {
        context.settingsDataStore.edit { prefs -> prefs[keyCustomFonts] = json.encodeToString(groups) }
    }

    /** 写入消息正文字号（离散档位，10~32） */
    suspend fun setFontSize(size: Int) {
        context.settingsDataStore.edit { prefs -> prefs[keyFontSize] = size }
    }

    /** 写入消息正文字重（100~900 整数档位） */
    suspend fun setFontWeight(weight: Int) {
        context.settingsDataStore.edit { prefs -> prefs[keyFontWeight] = weight }
    }

    /** 读崩溃常开日志开关（兜底调试页），默认关闭 */
    val crashAutoLogEnabled: Flow<Boolean> = context.settingsDataStore.data.map { prefs ->
        prefs[keyCrashAutoLog] ?: false
    }

    /** 写入崩溃常开日志开关 */
    suspend fun setCrashAutoLogEnabled(enabled: Boolean) {
        context.settingsDataStore.edit { prefs -> prefs[keyCrashAutoLog] = enabled }
    }
}