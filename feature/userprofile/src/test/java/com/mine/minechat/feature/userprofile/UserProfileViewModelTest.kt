package com.mine.minechat.feature.userprofile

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
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test

// UserProfileViewModel 契约单测（纯 JVM，仓库 fake）：快照预填首帧 / loaded 两态分流 / 草稿脏冲刷。
@OptIn(ExperimentalCoroutinesApi::class)
class UserProfileViewModelTest {

    @BeforeEach
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
    }

    @AfterEach
    fun tearDown() {
        Dispatchers.resetMain()
    }

    // 只实现档案快照/流与三个档案 setter；流用冷 SharedFlow（无发射 = 可测 loaded=false 首帧窗口）
    private class FakeSettingsRepository(private val snapshot: UserProfile) : SettingsRepository {
        val emissions = MutableSharedFlow<UserProfile>()
        val nameCalls = mutableListOf<String>()
        val personaCalls = mutableListOf<String>()
        val avatarCalls = mutableListOf<String>()
        override val userProfile: Flow<UserProfile> get() = emissions
        override fun userProfileSnapshot(): UserProfile = snapshot
        override suspend fun setProfileName(name: String) { nameCalls += name }
        override suspend fun setProfilePersona(persona: String) { personaCalls += persona }
        override suspend fun setProfileAvatar(avatar: String) { avatarCalls += avatar }
        override val themeSettings: Flow<ThemeSettings> get() = TODO()
        override fun themeSettingsSnapshot(): ThemeSettings = TODO()
        override val effectSettings: Flow<EffectSettings> get() = TODO()
        override fun effectSettingsSnapshot(): EffectSettings = TODO()
        override val preferenceSettings: Flow<PreferenceSettings> get() = TODO()
        override fun preferenceSettingsSnapshot(): PreferenceSettings = TODO()
        override val fontSettings: Flow<FontSettings> get() = TODO()
        override val crashAutoLogEnabled: Flow<Boolean> get() = TODO()
        override val materialConfig: Flow<String> get() = TODO()
        override suspend fun setColorMode(mode: ColorMode): Unit = TODO()
        override suspend fun setThemeId(id: String): Unit = TODO()
        override suspend fun setDynamicColor(enabled: Boolean): Unit = TODO()
        override suspend fun setCustomThemes(themes: List<CustomTheme>): Unit = TODO()
        override suspend fun setMessageAnimation(enabled: Boolean): Unit = TODO()
        override suspend fun setGlassBlur(enabled: Boolean): Unit = TODO()
        override suspend fun setSidebarMode(mode: SidebarMode): Unit = TODO()
        override suspend fun setChatHeaderStyle(style: ChatHeaderStyle): Unit = TODO()
        override suspend fun setScrollBounce(enabled: Boolean): Unit = TODO()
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
        override suspend fun setFontGroupId(id: String): Unit = TODO()
        override suspend fun setCustomFontGroups(groups: List<CustomFontGroup>): Unit = TODO()
        override suspend fun setFontSize(size: Int): Unit = TODO()
        override suspend fun setFontWeight(weight: Int): Unit = TODO()
        override suspend fun setCrashAutoLogEnabled(enabled: Boolean): Unit = TODO()
        override suspend fun setMaterialConfig(json: String): Unit = TODO()
    }

    @Test
    fun `构造即镜像快照预填首帧`() = runTest {
        val vm = UserProfileViewModel(
            FakeSettingsRepository(UserProfile(name = "N", persona = "P", avatar = "A")),
        )
        val s = vm.uiState.value
        assertEquals("N", s.name)
        assertEquals("P", s.persona)
        assertEquals("A", s.avatar)
        assertFalse(s.loaded, "预填只改首帧值：loaded 仍 false，首个权威发射才装满并纠偏")
    }

    @Test
    fun `首个权威发射灌满并置loaded`() = runTest {
        val fake = FakeSettingsRepository(UserProfile(name = "镜像名"))
        val vm = UserProfileViewModel(fake)
        fake.emissions.emit(UserProfile(name = "权威名", persona = "权威设定", avatar = "a.png"))
        val s = vm.uiState.value
        assertEquals("权威名", s.name, "权威发射纠偏镜像值")
        assertEquals("权威设定", s.persona)
        assertEquals("a.png", s.avatar)
        assertTrue(s.loaded)
    }

    @Test
    fun `已装载后回流只刷头像不冲名称设定草稿`() = runTest {
        val fake = FakeSettingsRepository(UserProfile(name = "初始", persona = "初始设定", avatar = "a1"))
        val vm = UserProfileViewModel(fake)
        fake.emissions.emit(UserProfile(name = "初始", persona = "初始设定", avatar = "a1"))
        vm.onNameChange("编辑中的名称")
        vm.onPersonaChange("编辑中的设定")
        fake.emissions.emit(UserProfile(name = "盘上改名", persona = "盘上设定", avatar = "a2"))
        val s = vm.uiState.value
        assertEquals("a2", s.avatar, "头像落盘回流即时刷新")
        assertEquals("编辑中的名称", s.name, "草稿不被回流冲掉")
        assertEquals("编辑中的设定", s.persona)
    }

    @Test
    fun `未改草稿saveIfDirty零落库`() = runTest {
        val fake = FakeSettingsRepository(UserProfile(name = "N"))
        val vm = UserProfileViewModel(fake)
        vm.saveIfDirty()
        assertTrue(fake.nameCalls.isEmpty())
        assertTrue(fake.personaCalls.isEmpty())
    }

    @Test
    fun `脏冲刷空名回退默认Mine并复位脏标记`() = runTest {
        val fake = FakeSettingsRepository(UserProfile(name = "N", persona = "P"))
        val vm = UserProfileViewModel(fake)
        vm.onNameChange("   ")
        vm.onPersonaChange("原样设定")
        vm.saveIfDirty()
        assertEquals(listOf(UserProfile.DEFAULT_USER_NAME), fake.nameCalls, "空名回退默认「Mine」")
        assertEquals(listOf("原样设定"), fake.personaCalls)
        assertFalse(vm.uiState.value.dirty)
    }

    @Test
    fun `脏冲刷名称trim后落盘`() = runTest {
        val fake = FakeSettingsRepository(UserProfile(name = "N"))
        val vm = UserProfileViewModel(fake)
        vm.onNameChange("  Alice  ")
        vm.saveIfDirty()
        assertEquals(listOf("Alice"), fake.nameCalls)
        assertEquals(1, fake.personaCalls.size, "persona 未编辑也随冲刷整体落盘（对齐离开冲刷语义）")
    }
}
