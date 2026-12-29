package com.mine.mio.feature.settings

import androidx.datastore.core.okio.OkioStorage
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.PreferencesSerializer
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import com.mine.mio.core.color.AndroidColorCatalogFacade
import com.mine.mio.core.color.AndroidColorSource
import com.mine.mio.core.color.PresetThemes
import com.mine.mio.core.color.lightCodeHighlightColors
import com.mine.mio.core.color.lightExtendColors
import com.mine.mio.core.datastore.PreferenceSettingsDataStore
import com.mine.mio.core.datastore.SettingsDataStore
import com.mine.mio.core.designsystem.theme.BaseColorInput
import com.mine.mio.core.designsystem.theme.style.StylePackRegistry
import com.mine.mio.core.designsystem.theme.style.StyleResolver
import com.mine.mio.core.designsystem.theme.style.StyleSystemBootstrap
import com.mine.mio.core.designsystem.theme.style.packs.MioBuiltInStylePacks
import com.mine.mio.core.domain.repository.SettingsRepository
import com.mine.mio.core.repository.SettingsRepositoryImpl
import com.mine.mio.core.model.AssistantHeaderDisplay
import com.mine.mio.core.model.ColorMode
import com.mine.mio.core.model.CustomFontGroup
import com.mine.mio.core.model.CustomTheme
import com.mine.mio.core.model.EffectSettings
import com.mine.mio.core.model.FontSettings
import com.mine.mio.core.model.PreferenceSettings
import com.mine.mio.core.model.SidebarMode
import com.mine.mio.core.model.StyleTuningValue
import com.mine.mio.core.model.ThemeSettings
import com.mine.mio.core.model.UserProfile
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import okio.FileSystem
import okio.Path.Companion.toOkioPath
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path

// SettingsViewModel 自定义主题/字体组 CRUD 契约单测（纯 JVM，仓库 fake）
@OptIn(ExperimentalCoroutinesApi::class)
class SettingsViewModelTest {

    @BeforeEach
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        StyleSystemBootstrap.resetForTest()
        StyleSystemBootstrap.initialize(
            colorSource = AndroidColorSource,
            colorCatalog = AndroidColorCatalogFacade,
            devController = MioBuiltInStylePacks.devController(),
            primaryPackId = MioBuiltInStylePacks.PRIMARY_PACK_ID,
            builtInPacks = MioBuiltInStylePacks.builtIn,
        )
    }

    @AfterEach
    fun tearDown() {
        StyleSystemBootstrap.resetForTest()
        Dispatchers.resetMain()
    }

    // 只实现主题/字体两条流与四个 CRUD 落点；其余成员不触达
    private class FakeSettingsRepository : SettingsRepository {
        val theme = MutableStateFlow(ThemeSettings())
        val font = MutableStateFlow(FontSettings())
        val customThemesCalls = mutableListOf<List<CustomTheme>>()
        val themeIdCalls = mutableListOf<String>()
        val customFontGroupsCalls = mutableListOf<List<CustomFontGroup>>()
        val fontGroupIdCalls = mutableListOf<String>()
        val setStyleTuningCalls = mutableListOf<Triple<String, String, StyleTuningValue>>()
        val resetStyleTuningCalls = mutableListOf<String>()
        override val themeSettings: Flow<ThemeSettings> get() = theme
        override val fontSettings: Flow<FontSettings> get() = font
        val effect = MutableStateFlow(EffectSettings())
        override val effectSettings: Flow<EffectSettings> get() = effect
        val preference = MutableStateFlow(PreferenceSettings())
        override val preferenceSettings: Flow<PreferenceSettings> get() = preference
        override suspend fun createCustomTheme(theme: CustomTheme): Unit = error("unused")
        override suspend fun updateCustomTheme(theme: CustomTheme): Boolean = error("unused")
        override suspend fun deleteCustomTheme(id: String) {
            val current = theme.value
            val remaining = current.customThemes.filterNot { it.id == id }
            val selected = if (current.themeId == id) ThemeSettings.DEFAULT_THEME_ID else current.themeId
            customThemesCalls += remaining
            theme.value = current.copy(customThemes = remaining, themeId = selected)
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
        override fun themeSettingsSnapshot(): ThemeSettings = theme.value
        override fun effectSettingsSnapshot(): EffectSettings = effect.value
        override fun fontSettingsSnapshot(): FontSettings = font.value
        override fun preferenceSettingsSnapshot(): PreferenceSettings = preference.value
        override val userProfile: Flow<UserProfile> get() = TODO()
        override fun userProfileSnapshot(): UserProfile = TODO()
        override val crashAutoLogEnabled: Flow<Boolean> get() = TODO()

        override suspend fun setColorMode(mode: ColorMode): Unit = TODO()
        override suspend fun setDynamicColor(enabled: Boolean): Unit = TODO()
        override suspend fun setMessageAnimation(enabled: Boolean): Unit = TODO()
        override suspend fun setSidebarMode(mode: SidebarMode): Unit = TODO()
        // 滚动回弹开关写入记账（断言真值靠流回流用）
        var lastScrollBounce: Boolean? = null
        override suspend fun setScrollBounce(enabled: Boolean) { lastScrollBounce = enabled }
        override suspend fun setStyleTuningValue(styleKitId: String, key: String, value: StyleTuningValue) {
            setStyleTuningCalls += Triple(styleKitId, key, value)
            val current = effect.value
            val kitId = EffectSettings.normalizeStyleKitId(styleKitId)
            val updatedKit = current.tuningByStyleKit[kitId].orEmpty() + (key to value)
            effect.value = current.copy(tuningByStyleKit = current.tuningByStyleKit + (kitId to updatedKit))
        }
        override suspend fun resetStyleTuning(styleKitId: String) {
            resetStyleTuningCalls += styleKitId
            val current = effect.value
            val kitId = EffectSettings.normalizeStyleKitId(styleKitId)
            effect.value = current.copy(tuningByStyleKit = current.tuningByStyleKit - kitId)
        }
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
        assertEquals(ThemeSettings.DEFAULT_THEME_ID, repo.theme.value.themeId, "删选中项 → 回退品牌蓝")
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
        // 防回归：断言流发射后 uiState 真的跟着变（曾漏映射成死开关）
        val repo = FakeSettingsRepository()
        val vm = SettingsViewModel(repo)
        // uiState 用 WhileSubscribed，必须有人订阅才会收集
        val collectJob = launch { vm.uiState.collect {} }
        advanceUntilIdle()
        assertEquals(false, vm.uiState.value.scrollBounce, "默认关")
        repo.effect.value = EffectSettings(scrollBounce = true)
        advanceUntilIdle()
        assertEquals(true, vm.uiState.value.scrollBounce, "流回流后 uiState 必须同步为 true")
        collectJob.cancel()
    }

    @Test
    fun `远端节点按 capabilities 动态裁切功能入口`() = runTest {
        val repo = FakeSettingsRepository()
        val activeState = MutableStateFlow(
            com.mine.mio.core.domain.remote.ActiveServerState(
                activeNodeId = "remote-1",
                activeNodeName = "云端",
                status = com.mine.mio.core.domain.remote.ActiveServerStatus.CONNECTED,
                capabilities = setOf("core.chat", "workenv"),
            ),
        )
        val controller = object : com.mine.mio.core.domain.remote.ServerNodesController {
            override val nodes = MutableStateFlow(emptyList<com.mine.mio.core.domain.remote.RemoteServerNode>())
            override val activeState = activeState
            override suspend fun probe(draft: com.mine.mio.core.domain.remote.RemoteServerNodeDraft) = error("unused")
            override suspend fun saveNode(draft: com.mine.mio.core.domain.remote.RemoteServerNodeDraft) = error("unused")
            override suspend fun deleteNode(id: String) = error("unused")
            override suspend fun switchToLocal() = error("unused")
            override suspend fun switchToNode(id: String) = error("unused")
        }
        val vm = SettingsViewModel(repo, controller)
        val collectJob = launch { vm.uiState.collect {} }
        advanceUntilIdle()
        assertEquals(true, vm.uiState.value.showWorkEnv)
        assertEquals(true, vm.uiState.value.showNodeSecurity)
        assertEquals(false, vm.uiState.value.showKnowledge)
        assertEquals(false, vm.uiState.value.showSkills)
        assertEquals(false, vm.uiState.value.showMemory)
        assertEquals(false, vm.uiState.value.showAutomation)

        // 切回本机内核后，安全中心动态卸载不展示
        activeState.value = com.mine.mio.core.domain.remote.ActiveServerState()
        advanceUntilIdle()
        assertEquals(false, vm.uiState.value.showNodeSecurity)
        collectJob.cancel()
    }

    @Test
    fun `首帧 uiState 默认 messageAnimation 为 false 且同步继承仓库快照无首帧闪切`() = runTest {
        assertEquals(false, SettingsUiState().messageAnimation, "SettingsUiState.messageAnimation 默认值必须与 EffectSettings 一致为 false")

        val expectedTuning = mapOf(
            EffectSettings.LIQUID_GLASS_STYLE_KIT_ID to mapOf(
                "glass_blur" to StyleTuningValue.FloatVal(24f),
            ),
        )
        val repo = FakeSettingsRepository().apply {
            theme.value = ThemeSettings(colorMode = ColorMode.Dark, themeId = "amber", dynamicColor = true)
            effect.value = EffectSettings(
                avatarSurge = false,
                messageAnimation = true,
                styleKitId = EffectSettings.LIQUID_GLASS_STYLE_KIT_ID,
                tuningByStyleKit = expectedTuning,
                sidebarMode = SidebarMode.Push,
                scrollBounce = true,
            )
            font.value = FontSettings(fontGroupId = "serif-custom", fontSize = 20, fontWeight = 600)
            preference.value = PreferenceSettings(mermaid = true, html = true, autoScroll = false)
        }
        val vm = SettingsViewModel(repo)

        // 未启动任何 uiState 收集前，首帧即必须与同步快照完全一致（含非默认 messageAnimation = true，防漏映射变异）
        val initial = vm.uiState.value
        assertEquals(true, initial.messageAnimation)
        assertEquals(false, initial.avatarSurge)
        assertEquals(EffectSettings.LIQUID_GLASS_STYLE_KIT_ID, initial.styleKitId)
        assertEquals(expectedTuning, initial.styleTuningByStyleKit)
        assertEquals(SidebarMode.Push, initial.sidebarMode)
        assertEquals(true, initial.scrollBounce)
        assertEquals(ColorMode.Dark, initial.colorMode)
        assertEquals("amber", initial.themeId)
        assertEquals(true, initial.dynamicColor)
        assertEquals("serif-custom", initial.fontGroupId)
        assertEquals(20, initial.fontSize)
        assertEquals(600, initial.fontWeight)
        assertEquals(true, initial.mermaid)
        assertEquals(true, initial.html)
        assertEquals(false, initial.autoScroll)
    }

    @Test
    fun `onUpdateStyleTuning 与 onResetStyleTuning 按当前激活风格写入仓库并回流 uiState`() = runTest {
        val repo = FakeSettingsRepository().apply {
            effect.value = EffectSettings(styleKitId = EffectSettings.LIQUID_GLASS_STYLE_KIT_ID)
        }
        val vm = SettingsViewModel(repo)
        val collectJob = launch { vm.uiState.collect {} }
        advanceUntilIdle()

        vm.onUpdateStyleTuning("glass_opacity", StyleTuningValue.FloatVal(0.75f))
        advanceUntilIdle()
        assertEquals(
            listOf(Triple(EffectSettings.LIQUID_GLASS_STYLE_KIT_ID, "glass_opacity", StyleTuningValue.FloatVal(0.75f))),
            repo.setStyleTuningCalls,
        )
        assertEquals(
            StyleTuningValue.FloatVal(0.75f),
            vm.uiState.value.styleTuningByStyleKit[EffectSettings.LIQUID_GLASS_STYLE_KIT_ID]?.get("glass_opacity"),
        )

        vm.onResetStyleTuning()
        advanceUntilIdle()
        assertEquals(listOf(EffectSettings.LIQUID_GLASS_STYLE_KIT_ID), repo.resetStyleTuningCalls)
        assertNull(vm.uiState.value.styleTuningByStyleKit[EffectSettings.LIQUID_GLASS_STYLE_KIT_ID])
        collectJob.cancel()
    }

    @Test
    fun `onUpdateStyleTuning 与 onResetStyleTuning 同步锁定触发时风格不受后续切换竞态串写`() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val repo = FakeSettingsRepository().apply {
            effect.value = EffectSettings(styleKitId = EffectSettings.FLOATING_STYLE_KIT_ID)
        }
        val vm = SettingsViewModel(repo)

        // 协程尚未调度执行前切走风格：微调写入必须仍落回触发瞬间的 mio_floating（并按 step=0.05 规整）
        vm.onUpdateStyleTuning("surface_opacity", StyleTuningValue.FloatVal(0.82f))
        repo.effect.value = EffectSettings(styleKitId = EffectSettings.LIQUID_GLASS_STYLE_KIT_ID)

        // 触发重置后再切走风格：重置必须仍落回触发瞬间的 mio_liquid_glass
        vm.onResetStyleTuning()
        repo.effect.value = EffectSettings(styleKitId = EffectSettings.NEUMORPHISM_STYLE_KIT_ID)

        advanceUntilIdle()
        assertEquals(
            listOf(Triple(EffectSettings.FLOATING_STYLE_KIT_ID, "surface_opacity", StyleTuningValue.FloatVal(0.80f))),
            repo.setStyleTuningCalls,
        )
        assertEquals(listOf(EffectSettings.LIQUID_GLASS_STYLE_KIT_ID), repo.resetStyleTuningCalls)
    }

    @Test
    fun `onUpdateStyleTuning 写入侧白名单拒写未声明键与空schema风格并钳位规整越界数值`() = runTest {
        // 1. mio_floating 拒写未声明键 baseKind / evil_key / grainOpacity
        val repo = FakeSettingsRepository().apply {
            effect.value = EffectSettings(styleKitId = EffectSettings.FLOATING_STYLE_KIT_ID)
        }
        val vm = SettingsViewModel(repo)
        vm.onUpdateStyleTuning("baseKind", StyleTuningValue.TextVal("Glass"))
        vm.onUpdateStyleTuning("evil_key", StyleTuningValue.FloatVal(0.5f))
        vm.onUpdateStyleTuning("grainOpacity", StyleTuningValue.FloatVal(0.3f))
        advanceUntilIdle()
        assertTrue(repo.setStyleTuningCalls.isEmpty(), "未声明键不得写入仓库")

        // 2. 空 schema 的 mio_m3e 拒写任何键
        repo.effect.value = EffectSettings(styleKitId = EffectSettings.M3E_STYLE_KIT_ID)
        vm.onUpdateStyleTuning("surface_opacity", StyleTuningValue.FloatVal(0.8f))
        vm.onUpdateStyleTuning("bevel_strength", StyleTuningValue.FloatVal(0.5f))
        advanceUntilIdle()
        assertTrue(repo.setStyleTuningCalls.isEmpty(), "空 schema 的 mio_m3e 必须拒写任何微调键")

        // 3. 越界数值先按 schema 钳位并按 step 规整后再落盘
        repo.effect.value = EffectSettings(styleKitId = EffectSettings.FLOATING_STYLE_KIT_ID)
        vm.onUpdateStyleTuning("surface_opacity", StyleTuningValue.FloatVal(99f))
        vm.onUpdateStyleTuning("surface_opacity", StyleTuningValue.FloatVal(-5f))
        vm.onUpdateStyleTuning("surface_blur", StyleTuningValue.FloatVal(17.2f))
        advanceUntilIdle()
        assertEquals(
            listOf(
                Triple(EffectSettings.FLOATING_STYLE_KIT_ID, "surface_opacity", StyleTuningValue.FloatVal(1.0f)),
                Triple(EffectSettings.FLOATING_STYLE_KIT_ID, "surface_opacity", StyleTuningValue.FloatVal(0.45f)),
                Triple(EffectSettings.FLOATING_STYLE_KIT_ID, "surface_blur", StyleTuningValue.FloatVal(18f)),
            ),
            repo.setStyleTuningCalls,
        )
    }

    @Test
    fun `t05_真实SettingsDataStore到StyleResolver端到端脏键过滤与写入清洗`(@TempDir tempDir: Path) = runBlocking {
        val dsScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val rawStore = PreferenceDataStoreFactory.create(
                storage = OkioStorage(FileSystem.SYSTEM, PreferencesSerializer) {
                    tempDir.resolve("t05-dirty-keys.preferences_pb").toFile().toOkioPath()
                },
                scope = dsScope,
            )
            val mirror = InMemorySyncMirrorPrefs()
            // 预置含未声明脏键（baseKind / grainOpacity / evil_key）与越界值的持久化 JSON
            rawStore.edit { prefs ->
                prefs[stringPreferencesKey("style_kit_id")] = EffectSettings.FLOATING_STYLE_KIT_ID
                prefs[stringPreferencesKey("style_tuning_v1")] = """
                    {
                      "mio_floating": {
                        "baseKind": {"type": "text", "value": "Solid"},
                        "grainOpacity": {"type": "float", "value": 0.9},
                        "evil_key": {"type": "bool", "value": true},
                        "surface_opacity": {"type": "float", "value": 9.5},
                        "surface_blur": {"type": "float", "value": 24.0}
                      }
                    }
                """.trimIndent()
            }

            val settingsDs = SettingsDataStore(rawStore, mirror)
            val prefDs = PreferenceSettingsDataStore(rawStore, mirror)
            val baseRepo = SettingsRepositoryImpl(settingsDs, prefDs)
            val borderWriteCommitted = CompletableDeferred<Unit>()
            val repo = object : SettingsRepository by baseRepo {
                override suspend fun setStyleTuningValue(styleKitId: String, key: String, value: StyleTuningValue) {
                    try {
                        baseRepo.setStyleTuningValue(styleKitId, key, value)
                        if (key == "border_strength") borderWriteCommitted.complete(Unit)
                    } catch (t: Throwable) {
                        borderWriteCommitted.completeExceptionally(t)
                        throw t
                    }
                }
            }
            val vm = SettingsViewModel(repo)

            // 先经 ViewModel 尝试写入脏键与越界值，验证写入侧拦脏键且钳位合法键，并等待磁盘提交完成
            vm.onUpdateStyleTuning("evil_vm_key", StyleTuningValue.TextVal("inject"))
            vm.onUpdateStyleTuning("border_strength", StyleTuningValue.FloatVal(5.0f))
            withTimeout(5_000) { borderWriteCommitted.await() }

            val loaded = settingsDs.effectSettings.first()
            val rawFloating = loaded.tuningByStyleKit[EffectSettings.FLOATING_STYLE_KIT_ID].orEmpty()
            assertFalse(rawFloating.containsKey("evil_vm_key"), "ViewModel 写入侧必须拦截未声明键 evil_vm_key")
            assertEquals(StyleTuningValue.FloatVal(1.0f), rawFloating["border_strength"])

            // 经真实 StyleResolver.resolve 清洗读出：所有遗留脏键全被剥离，越界 surface_opacity 钳位为 1.0f
            val pack = StylePackRegistry.resolve(loaded.styleKitId)
            val baseScheme = PresetThemes.first().getColorScheme(dark = false)
            val resolved = StyleResolver.resolve(
                pack = pack,
                rawTuning = rawFloating,
                baseInput = BaseColorInput(
                    scheme = baseScheme,
                    extendColors = lightExtendColors(),
                    codeHighlightColors = lightCodeHighlightColors(baseScheme.onSurface),
                    isDark = false,
                ),
                allowGlass = true,
            )
            assertEquals(setOf("surface_opacity", "surface_blur", "border_strength"), resolved.sanitizedTuning.keys)
            assertEquals(StyleTuningValue.FloatVal(1.0f), resolved.sanitizedTuning["surface_opacity"])
            assertEquals(StyleTuningValue.FloatVal(24f), resolved.sanitizedTuning["surface_blur"])
            assertEquals(StyleTuningValue.FloatVal(1.0f), resolved.sanitizedTuning["border_strength"])
            assertNull(resolved.sanitizedTuning["baseKind"])
            assertNull(resolved.sanitizedTuning["grainOpacity"])
            assertNull(resolved.sanitizedTuning["evil_key"])
        } finally {
            withTimeout(5_000) { dsScope.coroutineContext[Job]?.cancelAndJoin() }
        }
    }
}
