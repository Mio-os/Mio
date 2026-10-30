package com.mine.minechat.feature.userprofile

import androidx.compose.ui.test.junit4.createComposeRule
import com.mine.minechat.core.designsystem.theme.MineChatTheme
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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * 用户资料页 **Compose 布局冒烟**（Robolectric / JVM）。
 *
 * 骨架归属：[UserProfileScreen] 里套的是 `SettingsPage`（骨架自滚、IME inset 内置）；
 * 主体 `UserProfileContent` 是 `private`，故走公开 Screen + 显式传入 fake 仓库构造的 VM
 * （`UserProfileViewModel(settingsRepository)` 是普通构造注入，完全绕开 Koin）。
 *
 * 只 `setContent` + `waitForIdle`：不点头像、不测外观——判断的是「这棵树能不能被测量」
 * （头像共享元素 + 两个 `EditorTextField` 是否在骨架里量得出来）。
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class UserProfileScreenLayoutTest {

    @get:Rule
    val compose = createComposeRule()

    /** viewModelScope 落 unconfined：档案流首个发射同步到达 ⇒ 首帧即 `loaded = true`。 */
    @Before
    fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @After
    fun tearDown() = Dispatchers.resetMain()

    /**
     * 只服务本测试的仓库替身：档案流 = 内存 [MutableStateFlow]（构造即发射一次），
     * 其余设置流/写入口一律 no-op（冒烟不点任何东西 ⇒ 永不触达）。
     */
    private class LayoutSettingsRepository(profile: UserProfile) : SettingsRepository {
        private val profileFlow = MutableStateFlow(profile)

        override val themeSettings: Flow<ThemeSettings> get() = MutableStateFlow(ThemeSettings())
        override val effectSettings: Flow<EffectSettings> get() = MutableStateFlow(EffectSettings())
        override val preferenceSettings: Flow<PreferenceSettings> get() = MutableStateFlow(PreferenceSettings())
        override val fontSettings: Flow<FontSettings> get() = MutableStateFlow(FontSettings())
        override val userProfile: Flow<UserProfile> get() = profileFlow
        override val crashAutoLogEnabled: Flow<Boolean> get() = MutableStateFlow(false)

        override fun themeSettingsSnapshot(): ThemeSettings = ThemeSettings()
        override fun effectSettingsSnapshot(): EffectSettings = EffectSettings()
        override fun preferenceSettingsSnapshot(): PreferenceSettings = PreferenceSettings()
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
    }

    private fun screen(profile: UserProfile) {
        val viewModel = UserProfileViewModel(LayoutSettingsRepository(profile))
        compose.setContent {
            MineChatTheme {
                UserProfileScreen(
                    viewModel = viewModel,
                    onBack = {},
                )
            }
        }
        compose.waitForIdle()
    }

    /** 空档案（头像空 + 设定空）：头像回落名称首字符的兜底分支。 */
    @Test
    fun `用户资料页空态能完成布局`() {
        screen(UserProfile())
    }

    /** 有档案：名称 + 设定回填（头像仍留空，避免 JVM 测试真去解码图片文件）。 */
    @Test
    fun `用户资料页有档案能完成布局`() {
        screen(
            UserProfile(
                name = "Alice",
                avatar = "",
                persona = "喜欢角色扮演与写作，说话直接。",
            ),
        )
    }
}