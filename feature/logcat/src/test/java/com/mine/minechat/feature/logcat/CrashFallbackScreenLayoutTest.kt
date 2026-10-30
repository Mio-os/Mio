package com.mine.minechat.feature.logcat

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
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * 崩溃兜底调试页 **Compose 布局冒烟**（Robolectric / JVM）。
 *
 * 只 `setContent` + `waitForIdle`：不点、不测外观——判断的是「这棵树能不能被测量」。
 *
 * 骨架归属：[CrashFallbackScreen] → `CrashFallbackContent` → `SettingsPage`（默认整页单滚动）。
 * 页内 `CrashStackCard` 的堆栈文本框自带 `heightIn(max = 300.dp)` + 内层 `verticalScroll`
 * ——嵌套滚动能成立的前提正是这一层限高，撞上骨架的无界高度就会复现 2026-10-30 的
 *「vertically scrollable component was measured with an infinity maximum height constraints」。
 *
 * 页面主体 `CrashFallbackContent` 是 `private`，只能经公开的 [CrashFallbackScreen] 挂载：
 * 显式传入 `CrashFallbackViewModel(CrashReportStore(context), fakeSettings)`，完全绕开 Koin。
 * Robolectric 的 `filesDir/crash` 为空 ⇒ `reports` 空、`latestStack` null，即本页空态
 * （空留档 + 空堆栈文案 + 常开日志开关默认关）。（有这个空态分支，故单独钉一条。）
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class CrashFallbackScreenLayoutTest {

    @get:Rule
    val compose = createComposeRule()

    private fun screen(autoLogEnabled: Boolean = false) {
        val context = RuntimeEnvironment.getApplication()
        val viewModel = CrashFallbackViewModel(
            store = CrashReportStore(context),
            settings = FakeSettingsRepository(autoLogEnabled),
        )
        compose.setContent {
            MineChatTheme {
                CrashFallbackScreen(viewModel = viewModel, onEnterApp = {})
            }
        }
        compose.waitForIdle()
    }

    /** 空态：无崩溃留档 + 无堆栈 + 开关关（默认分支，`crash_empty` / `crash_stack_empty` 两条文案）。 */
    @Test
    fun `崩溃兜底页空态能完成布局`() {
        screen()
    }

    /** 开关打开：`Switch` 另一种状态（只换控件属性，不点）。 */
    @Test
    fun `崩溃兜底页开关打开能完成布局`() {
        screen(autoLogEnabled = true)
    }

    /**
     * 布局冒烟专用的 **空 [SettingsRepository]**：默认设置流 + 写入口全 no-op。
     *
     * 本页只读 `crashAutoLogEnabled`；冒烟测试不点任何东西 ⇒ 所有 suspend 写入口永不触达，
     * 故这里不记账、不回灌。
     */
    private class FakeSettingsRepository(
        autoLogEnabled: Boolean,
    ) : SettingsRepository {

        override val themeSettings: Flow<ThemeSettings> = MutableStateFlow(ThemeSettings())
        override val effectSettings: Flow<EffectSettings> = MutableStateFlow(EffectSettings())
        override val preferenceSettings: Flow<PreferenceSettings> = MutableStateFlow(PreferenceSettings())
        override val fontSettings: Flow<FontSettings> = MutableStateFlow(FontSettings())
        override val userProfile: Flow<UserProfile> = MutableStateFlow(UserProfile())
        override val crashAutoLogEnabled: Flow<Boolean> = MutableStateFlow(autoLogEnabled)

        override fun themeSettingsSnapshot(): ThemeSettings = ThemeSettings()
        override fun effectSettingsSnapshot(): EffectSettings = EffectSettings()
        override fun preferenceSettingsSnapshot(): PreferenceSettings = PreferenceSettings()
        override fun userProfileSnapshot(): UserProfile = UserProfile()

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
}