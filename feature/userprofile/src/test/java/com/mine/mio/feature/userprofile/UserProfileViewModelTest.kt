package com.mine.mio.feature.userprofile

import com.mine.mio.core.domain.repository.SettingsRepository
import com.mine.mio.core.model.AssistantHeaderDisplay
import com.mine.mio.core.model.ColorMode
import com.mine.mio.core.model.CustomFontGroup
import com.mine.mio.core.model.CustomTheme
import com.mine.mio.core.model.EffectSettings
import com.mine.mio.core.model.FontSettings
import com.mine.mio.core.model.PreferenceSettings
import com.mine.mio.core.model.SidebarMode
import com.mine.mio.core.model.ThemeSettings
import com.mine.mio.core.model.UserProfile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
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
    private class FakeSettingsRepository(
        private val snapshot: UserProfile,
        private val customFlow: Flow<UserProfile>? = null,
    ) : SettingsRepository {
        val emissions = MutableSharedFlow<UserProfile>()
        val nameCalls = mutableListOf<String>()
        val personaCalls = mutableListOf<String>()
        val avatarCalls = mutableListOf<String>()
        var saveFailure: Exception? = null
        override val userProfile: Flow<UserProfile> get() = customFlow ?: emissions
        override fun userProfileSnapshot(): UserProfile = snapshot
        override suspend fun setProfileName(name: String) {
            saveFailure?.let { throw it }
            nameCalls += name
        }
        override suspend fun setProfilePersona(persona: String) {
            saveFailure?.let { throw it }
            personaCalls += persona
        }
        override suspend fun setProfileAvatar(avatar: String) {
            saveFailure?.let { throw it }
            avatarCalls += avatar
        }
        override val themeSettings: Flow<ThemeSettings> get() = TODO()
        override fun themeSettingsSnapshot(): ThemeSettings = TODO()
        override val effectSettings: Flow<EffectSettings> get() = TODO()
        override fun effectSettingsSnapshot(): EffectSettings = TODO()
        override val preferenceSettings: Flow<PreferenceSettings> get() = TODO()
        override fun preferenceSettingsSnapshot(): PreferenceSettings = TODO()
        override val fontSettings: Flow<FontSettings> get() = TODO()
        override val crashAutoLogEnabled: Flow<Boolean> get() = TODO()
        override suspend fun setColorMode(mode: ColorMode): Unit = TODO()
        override suspend fun setThemeId(id: String): Unit = TODO()
        override suspend fun setDynamicColor(enabled: Boolean): Unit = TODO()
        override suspend fun createCustomTheme(theme: CustomTheme): Unit = TODO()
        override suspend fun updateCustomTheme(theme: CustomTheme): Boolean = TODO()
        override suspend fun deleteCustomTheme(id: String): Unit = TODO()
        override suspend fun setMessageAnimation(enabled: Boolean): Unit = TODO()
        override suspend fun setSidebarMode(mode: SidebarMode): Unit = TODO()
        override suspend fun setScrollBounce(enabled: Boolean): Unit = TODO()
        override suspend fun setAvatarSurge(enabled: Boolean): Unit = TODO()
        override suspend fun setMarkdown(enabled: Boolean): Unit = TODO()
        override suspend fun setLatex(enabled: Boolean): Unit = TODO()
        override suspend fun setMermaid(enabled: Boolean): Unit = TODO()
        override suspend fun setHtml(enabled: Boolean): Unit = TODO()
        override suspend fun setAutoScroll(enabled: Boolean): Unit = TODO()
        override suspend fun setHaptic(enabled: Boolean): Unit = TODO()
        override suspend fun setNavButton(enabled: Boolean): Unit = TODO()
        override suspend fun setRestoreLastSession(enabled: Boolean): Unit = TODO()
        override suspend fun setUserAvatar(enabled: Boolean): Unit = TODO()
        override suspend fun setMessageBubble(enabled: Boolean): Unit = TODO()
        override suspend fun setAssistantHeader(display: AssistantHeaderDisplay): Unit = TODO()
        override suspend fun setDateTime(enabled: Boolean): Unit = TODO()
        override suspend fun setTokenStats(enabled: Boolean): Unit = TODO()
        override suspend fun setHttpBody(enabled: Boolean): Unit = TODO()
        override suspend fun setFontGroupId(id: String): Unit = TODO()
        override suspend fun setCustomFontGroups(groups: List<CustomFontGroup>): Unit = TODO()
        override suspend fun setFontSize(size: Int): Unit = TODO()
        override suspend fun setFontWeight(weight: Int): Unit = TODO()
        override suspend fun setCrashAutoLogEnabled(enabled: Boolean): Unit = TODO()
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

    @Test
    fun `未脏状态下档案回流跨节点切换同步名称与人设`() = runTest {
        val fake = FakeSettingsRepository(UserProfile(name = "NodeA", persona = "A人设", avatar = "a.png"))
        val vm = UserProfileViewModel(fake)
        fake.emissions.emit(UserProfile(name = "NodeA", persona = "A人设", avatar = "a.png"))
        assertTrue(vm.uiState.value.loaded)
        assertFalse(vm.uiState.value.dirty)

        // 切至节点 B 触发新档案发射，未脏态必须全量同步，防节点 A 数据串染到节点 B
        fake.emissions.emit(UserProfile(name = "NodeB", persona = "B人设", avatar = "b.png"))

        val s = vm.uiState.value
        assertEquals("NodeB", s.name)
        assertEquals("B人设", s.persona)
        assertEquals("b.png", s.avatar)
    }

    @Test
    fun `saveIfDirty与onAvatarPicked失败捕获并发射错误不崩且保留dirty`() = runTest {
        val fake = FakeSettingsRepository(UserProfile(name = "N")).apply {
            saveFailure = IllegalStateException("disk busy")
        }
        val vm = UserProfileViewModel(fake)
        val errors = mutableListOf<String>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.errors.toList(errors) }

        vm.onNameChange("NewName")
        assertFalse(vm.saveIfDirty())
        assertTrue(vm.uiState.value.dirty, "保存失败保留 dirty 标记")
        assertEquals("disk busy", vm.uiState.value.errorMessage, "保存失败记录错误供页面展示放弃出口")
        assertFalse(vm.onAvatarPicked("/avatars/new.png"))
        assertEquals(listOf("disk busy", "disk busy"), errors)

        // 用户继续编辑清除旧 errorMessage
        vm.onNameChange("RetryName")
        assertEquals(null, vm.uiState.value.errorMessage)
    }

    @Test
    fun `首帧未装载完成前抢先编辑不被首个档案发射冲掉`() = runTest {
        val fake = FakeSettingsRepository(UserProfile(name = "镜像旧名", persona = "旧人设", avatar = "a1"))
        val vm = UserProfileViewModel(fake)
        assertFalse(vm.uiState.value.loaded)
        vm.onNameChange("首帧抢先输入")

        fake.emissions.emit(UserProfile(name = "远端旧名", persona = "远端人设", avatar = "a2"))

        val s = vm.uiState.value
        assertEquals("首帧抢先输入", s.name, "首帧脏编辑不被首个发射覆盖")
        assertEquals("a2", s.avatar, "头像照常刷新")
        assertTrue(s.loaded)
        assertTrue(s.dirty)
    }

    @Test
    fun `userProfile上游流异常不崩溃`() = runTest {
        val failing = FakeSettingsRepository(
            snapshot = UserProfile(name = "Fallback"),
            customFlow = flow { throw IllegalStateException("stream broken") },
        )
        val vm = UserProfileViewModel(failing)
        assertEquals("Fallback", vm.uiState.value.name)
    }
}
