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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test

/**
 * [SettingsViewModel] 自定义主题/字体组 CRUD 契约单测（纯 JVM，仓库 fake）：
 * 同 id 替换 vs 追加、保存后自动选中、删当前选中回退默认——24 个单项 setter 是纯转发不测
 * （避免覆盖表演，纪律见分流判定）。
 */
@OptIn(ExperimentalCoroutinesApi::class)
class SettingsViewModelTest {

    @BeforeEach
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
    }

    @AfterEach
    fun tearDown() {
        Dispatchers.resetMain()
    }

    /** 只实现主题/字体两条流与四个 CRUD 落点（另两条流 VM 构造期 combine 求值需可订阅）；其余成员不触达。 */
    private class FakeSettingsRepository : SettingsRepository {
        val theme = MutableStateFlow(ThemeSettings())
        val font = MutableStateFlow(FontSettings())
        val customThemesCalls = mutableListOf<List<CustomTheme>>()
        val themeIdCalls = mutableListOf<String>()
        val customFontGroupsCalls = mutableListOf<List<CustomFontGroup>>()
        val fontGroupIdCalls = mutableListOf<String>()
        override val themeSettings: Flow<ThemeSettings> get() = theme
        override val fontSettings: Flow<FontSettings> get() = font
        val effect = MutableStateFlow(EffectSettings())
        override val effectSettings: Flow<EffectSettings> get() = effect
        override val preferenceSettings: Flow<PreferenceSettings> = MutableStateFlow(PreferenceSettings())
        override suspend fun setCustomThemes(themes: List<CustomTheme>) {
            customThemesCalls += themes
            theme.value = theme.value.copy(customThemes = themes) // 对齐真仓库：落库后流自动刷新
        }
        override suspend fun setThemeId(id: String) {
            themeIdCalls += id
            theme.value = theme.value.copy(themeId = id)
        }
        override suspend fun setCustomFontGroups(groups: List<CustomFontGroup>) {
            customFontGroupsCalls += groups
            font.value = font.value.copy(customFontGroups = groups)
        }
        override suspend fun setFontGroupId(id: String) {
            fontGroupIdCalls += id
            font.value = font.value.copy(fontGroupId = id)
        }
        override fun themeSettingsSnapshot(): ThemeSettings = TODO()
        override fun effectSettingsSnapshot(): EffectSettings = TODO()
        override fun preferenceSettingsSnapshot(): PreferenceSettings = TODO()
        override val userProfile: Flow<UserProfile> get() = TODO()
        override fun userProfileSnapshot(): UserProfile = TODO()
        override val crashAutoLogEnabled: Flow<Boolean> get() = TODO()
        override suspend fun setColorMode(mode: ColorMode): Unit = TODO()
        override suspend fun setDynamicColor(enabled: Boolean): Unit = TODO()
        override suspend fun setMessageAnimation(enabled: Boolean): Unit = TODO()
        override suspend fun setGlassBlur(enabled: Boolean): Unit = TODO()
        override suspend fun setSidebarMode(mode: SidebarMode): Unit = TODO()
        override suspend fun setChatHeaderStyle(style: ChatHeaderStyle): Unit = TODO()
        /** 滚动回弹开关写入记账（断言"只写仓库、真值靠流回流"用）。 */
        var lastScrollBounce: Boolean? = null
        override suspend fun setScrollBounce(enabled: Boolean) { lastScrollBounce = enabled }
        override suspend fun setAvatarSurge(enabled: Boolean): Unit = TODO()
        override suspend fun setMarkdown(enabled: Boolean): Unit = TODO()
        override suspend fun setLatex(enabled: Boolean): Unit = TODO()
        override suspend fun setMermaid(enabled: Boolean): Unit = TODO()
        override suspend fun setHtml(enabled: Boolean): Unit = TODO()
        override suspend fun setRichHtml(enabled: Boolean): Unit = TODO()
        override suspend fun setAutoScroll(enabled: Boolean): Unit = TODO()
        override suspend fun setHaptic(enabled: Boolean): Unit = TODO()
        override suspend fun setNavButton(enabled: Boolean): Unit = TODO()
        override suspend fun setRestoreLastSession(enabled: Boolean): Unit = TODO()
        override suspend fun setUserAvatar(enabled: Boolean): Unit = TODO()
        override suspend fun setMessageBubble(enabled: Boolean): Unit = TODO()
        override suspend fun setAssistantHeader(display: AssistantHeaderDisplay): Unit = TODO()
        override suspend fun setDateTime(enabled: Boolean): Unit = TODO()
        override suspend fun setTokenStats(enabled: Boolean): Unit = TODO()
        override suspend fun setFoldThinking(enabled: Boolean): Unit = TODO()
        override suspend fun setHttpBody(enabled: Boolean): Unit = TODO()
        override suspend fun setProfileName(name: String): Unit = TODO()
        override suspend fun setProfileAvatar(avatar: String): Unit = TODO()
        override suspend fun setProfilePersona(persona: String): Unit = TODO()
        override suspend fun setFontSize(size: Int): Unit = TODO()
        override suspend fun setFontWeight(weight: Int): Unit = TODO()
        override suspend fun setCrashAutoLogEnabled(enabled: Boolean): Unit = TODO()
    }

    private fun theme(id: String, name: String = id) = CustomTheme(id = id, name = name)
    private fun fontGroup(id: String, name: String = id) = CustomFontGroup(id = id, name = name)

    @Test
    fun `保存自定义主题新id追加并自动选中`() = runTest {
        val repo = FakeSettingsRepository().apply { theme.value = ThemeSettings(customThemes = listOf(theme("t1"))) }
        val vm = SettingsViewModel(repo)
        vm.onSaveCustomTheme(theme("t2"))
        assertEquals(listOf(listOf(theme("t1"), theme("t2"))), repo.customThemesCalls)
        assertEquals(listOf("t2"), repo.themeIdCalls, "保存后自动选中该主题")
    }

    @Test
    fun `保存自定义主题同id原位替换`() = runTest {
        val repo = FakeSettingsRepository().apply {
            theme.value = ThemeSettings(customThemes = listOf(theme("t1"), theme("t2")))
        }
        val vm = SettingsViewModel(repo)
        vm.onSaveCustomTheme(theme("t1", "改名"))
        val saved = repo.customThemesCalls.single()
        assertEquals(2, saved.size, "替换不加行")
        assertEquals("改名", saved[0].name)
        assertEquals("t2", saved[1].id)
        assertEquals(listOf("t1"), repo.themeIdCalls)
    }

    @Test
    fun `删除自定义主题非选中只过滤不动选中`() = runTest {
        val repo = FakeSettingsRepository().apply {
            theme.value = ThemeSettings(themeId = "brand", customThemes = listOf(theme("t1"), theme("t2")))
        }
        val vm = SettingsViewModel(repo)
        vm.onDeleteCustomTheme(theme("t1"))
        assertEquals(listOf(listOf(theme("t2"))), repo.customThemesCalls)
        assertTrue(repo.themeIdCalls.isEmpty(), "删的不是当前选中项 → 选中指针不动")
    }

    @Test
    fun `删除自定义主题删当前选中回退默认品牌蓝`() = runTest {
        val repo = FakeSettingsRepository().apply {
            theme.value = ThemeSettings(themeId = "t1", customThemes = listOf(theme("t1")))
        }
        val vm = SettingsViewModel(repo)
        vm.onDeleteCustomTheme(theme("t1"))
        assertEquals(listOf(ThemeSettings.DEFAULT_THEME_ID), repo.themeIdCalls, "删选中项 → 回退品牌蓝")
    }

    @Test
    fun `保存字体组追加与替换两分支`() = runTest {
        val repo = FakeSettingsRepository().apply {
            font.value = FontSettings(customFontGroups = listOf(fontGroup("g1")))
        }
        val vm = SettingsViewModel(repo)
        vm.onSaveCustomFontGroup(fontGroup("g2")) // 追加
        assertEquals(listOf(listOf(fontGroup("g1"), fontGroup("g2"))), repo.customFontGroupsCalls)
        assertEquals(listOf("g2"), repo.fontGroupIdCalls)
        vm.onSaveCustomFontGroup(fontGroup("g1", "改名")) // 同 id 替换
        val replaced = repo.customFontGroupsCalls.last()
        assertEquals(2, replaced.size)
        assertEquals("改名", replaced[0].name)
        assertEquals(listOf("g2", "g1"), repo.fontGroupIdCalls, "保存后均自动选中")
    }

    @Test
    fun `删除字体组非选中不动选中指针`() = runTest {
        val repo = FakeSettingsRepository().apply {
            font.value = FontSettings(fontGroupId = "default", customFontGroups = listOf(fontGroup("g1")))
        }
        val vm = SettingsViewModel(repo)
        vm.onDeleteCustomFontGroup(fontGroup("g1"))
        assertEquals(listOf(emptyList<CustomFontGroup>()), repo.customFontGroupsCalls)
        assertTrue(repo.fontGroupIdCalls.isEmpty())
    }

    @Test
    fun `删除字体组删当前选中回退默认字体组`() = runTest {
        val repo = FakeSettingsRepository().apply {
            font.value = FontSettings(fontGroupId = "g1", customFontGroups = listOf(fontGroup("g1")))
        }
        val vm = SettingsViewModel(repo)
        vm.onDeleteCustomFontGroup(fontGroup("g1"))
        assertEquals(listOf(FontSettings.DEFAULT_FONT_GROUP_ID), repo.fontGroupIdCalls)
    }
    @Test
    fun `滚动回弹开关只写仓库不本地改state`() = runTest {
        val repo = FakeSettingsRepository()
        val vm = SettingsViewModel(repo)
        vm.onScrollBounceToggle(true)
        advanceUntilIdle()
        assertEquals(true, repo.lastScrollBounce, "开关必须落到仓库（真值经 effectSettings 流回流）")
    }
    @Test
    fun `滚动回弹开关的真值必须回流到 uiState`() = runTest {
        // 防回归：曾出过「toggle 只写仓库、uiState 映射漏了 scrollBounce」⇒ 开关点了立即被流打回
        // false，表现成死开关（2026-10-30 用户报障）。这里断言流发射后 uiState 真的跟着变。
        val repo = FakeSettingsRepository()
        val vm = SettingsViewModel(repo)
        // uiState 用 WhileSubscribed ⇒ 必须有人订阅才会收集，否则 .value 永远是 initialValue
        val collectJob = launch { vm.uiState.collect {} }
        advanceUntilIdle()
        assertEquals(false, vm.uiState.value.scrollBounce, "默认关")
        repo.effect.value = EffectSettings(scrollBounce = true)
        advanceUntilIdle()
        assertEquals(true, vm.uiState.value.scrollBounce, "流回流后 uiState 必须同步为 true")
        collectJob.cancel()
    }
}
