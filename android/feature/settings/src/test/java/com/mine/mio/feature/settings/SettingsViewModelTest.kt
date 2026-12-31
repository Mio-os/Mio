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
import com.mine.mio.core.color.lightFlowColors
import com.mine.mio.core.color.resolveBuiltInInkPack
import com.mine.mio.core.datastore.PreferenceSettingsDataStore
import com.mine.mio.core.datastore.SettingsDataStore
import com.mine.mio.core.designsystem.theme.BaseColorInput
import com.mine.mio.core.designsystem.theme.InkPackId
import com.mine.mio.core.designsystem.theme.textColors
import com.mine.mio.core.designsystem.theme.style.StylePackRegistry
import com.mine.mio.core.designsystem.theme.style.StyleResolver
import com.mine.mio.core.designsystem.theme.style.StyleSettingKeys
import com.mine.mio.core.designsystem.theme.style.StyleSystemBootstrap
import com.mine.mio.core.designsystem.theme.style.packs.MioBuiltInStylePacks
import com.mine.mio.core.designsystem.theme.style.packs.liquidglass.LiquidGlassPackId
import com.mine.mio.core.designsystem.theme.style.packs.m3e.M3ePackId
import com.mine.mio.core.designsystem.theme.style.packs.neumorphism.NeumorphismPackId
import com.mine.mio.core.designsystem.theme.style.packs.original.MioOriginalPackId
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
            reservedLegacyIds = MioBuiltInStylePacks.RESERVED_LEGACY_IDS,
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
        override suspend fun setSidebarMode(mode: SidebarMode): Unit = TODO()
        override suspend fun setStyleTuningValue(styleKitId: String, key: String, value: StyleTuningValue) {
            setStyleTuningCalls += Triple(styleKitId, key, value)
            val current = effect.value
            val kitId = styleKitId.trim()
            val updatedKit = current.tuningByStyleKit[kitId].orEmpty() + (key to value)
            effect.value = current.copy(tuningByStyleKit = current.tuningByStyleKit + (kitId to updatedKit))
        }
        override suspend fun resetStyleTuning(styleKitId: String) {
            resetStyleTuningCalls += styleKitId
            val current = effect.value
            val kitId = styleKitId.trim()
            effect.value = current.copy(tuningByStyleKit = current.tuningByStyleKit - kitId)
        }
        override suspend fun setMarkdown(enabled: Boolean): Unit = TODO()
        override suspend fun setLatex(enabled: Boolean): Unit = TODO()
        override suspend fun setMermaid(enabled: Boolean): Unit = TODO()
        override suspend fun setHtml(enabled: Boolean): Unit = TODO()
        override suspend fun setAutoScroll(enabled: Boolean): Unit = TODO()
        override suspend fun setHaptic(enabled: Boolean): Unit = TODO()
        override suspend fun setNavButton(enabled: Boolean): Unit = TODO()
        override suspend fun setRestoreLastSession(enabled: Boolean): Unit = TODO()
        override suspend fun setUserAvatar(enabled: Boolean): Unit = TODO()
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
    fun `OS自治滚动回弹与消息气泡开关经styleTuning写入仓库并回流uiState`() = runTest {
        val repo = FakeSettingsRepository().apply {
            effect.value = EffectSettings(styleKitId = MioOriginalPackId)
        }
        val vm = SettingsViewModel(repo)
        val collectJob = launch { vm.uiState.collect {} }
        advanceUntilIdle()
        vm.onUpdateStyleTuning(StyleSettingKeys.SCROLL_BOUNCE, StyleTuningValue.BoolVal(true))
        vm.onUpdateStyleTuning(StyleSettingKeys.SHOW_MESSAGE_BUBBLE, StyleTuningValue.BoolVal(false))
        advanceUntilIdle()
        assertEquals(
            StyleTuningValue.BoolVal(true),
            vm.uiState.value.styleTuningByStyleKit[MioOriginalPackId]?.get(StyleSettingKeys.SCROLL_BOUNCE),
        )
        assertEquals(
            StyleTuningValue.BoolVal(false),
            vm.uiState.value.styleTuningByStyleKit[MioOriginalPackId]?.get(StyleSettingKeys.SHOW_MESSAGE_BUBBLE),
        )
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
                capabilities = setOf("core.chat", "workspace"),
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
        // 仅有 workspace（文件/终端工具能力）而无 linux_container 时，严禁展示 Linux 容器入口
        assertEquals(false, vm.uiState.value.showContainer)
        assertEquals(true, vm.uiState.value.showNodeSecurity)
        assertEquals(false, vm.uiState.value.showKnowledge)
        assertEquals(false, vm.uiState.value.showSkills)
        assertEquals(false, vm.uiState.value.showMemory)
        assertEquals(false, vm.uiState.value.showAutomation)

        // 加入 linux_container 后（即使未安装 rootfs、无 linux_container.proot）立即展示 Linux 容器入口
        activeState.value = activeState.value.copy(
            capabilities = setOf("core.chat", "workspace", "linux_container"),
        )
        advanceUntilIdle()
        assertEquals(true, vm.uiState.value.showContainer)

        // 远端节点 CONNECTING / ERROR 且 capabilities 为空时，linux_container 等平台能力必须 Fail-Closed
        activeState.value = com.mine.mio.core.domain.remote.ActiveServerState(
            activeNodeId = "remote-2",
            status = com.mine.mio.core.domain.remote.ActiveServerStatus.CONNECTING,
        )
        advanceUntilIdle()
        assertEquals(false, vm.uiState.value.showContainer)
        activeState.value = activeState.value.copy(
            status = com.mine.mio.core.domain.remote.ActiveServerStatus.ERROR,
        )
        advanceUntilIdle()
        assertEquals(false, vm.uiState.value.showContainer)

        // 切回本机内核后，安全中心动态卸载不展示
        activeState.value = com.mine.mio.core.domain.remote.ActiveServerState()
        advanceUntilIdle()
        assertEquals(false, vm.uiState.value.showNodeSecurity)
        collectJob.cancel()
    }

    @Test
    fun `首帧 uiState 同步继承仓库快照无首帧闪切`() = runTest {
        val expectedTuning = mapOf(
            LiquidGlassPackId to mapOf(
                "glass_blur" to StyleTuningValue.FloatVal(24f),
                StyleSettingKeys.SCROLL_BOUNCE to StyleTuningValue.BoolVal(true),
            ),
        )
        val repo = FakeSettingsRepository().apply {
            theme.value = ThemeSettings(colorMode = ColorMode.Dark, themeId = "amber", dynamicColor = true)
            effect.value = EffectSettings(
                styleKitId = LiquidGlassPackId,
                tuningByStyleKit = expectedTuning,
                sidebarMode = SidebarMode.Push,
            )
            font.value = FontSettings(fontGroupId = "serif-custom", fontSize = 20, fontWeight = 600)
            preference.value = PreferenceSettings(mermaid = true, html = true, autoScroll = false)
        }
        val vm = SettingsViewModel(repo)

        // 未启动任何 uiState 收集前，首帧即必须与同步快照完全一致
        val initial = vm.uiState.value
        assertEquals(LiquidGlassPackId, initial.styleKitId)
        assertEquals(expectedTuning, initial.styleTuningByStyleKit)
        assertEquals(SidebarMode.Push, initial.sidebarMode)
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
            effect.value = EffectSettings(styleKitId = LiquidGlassPackId)
        }
        val vm = SettingsViewModel(repo)
        val collectJob = launch { vm.uiState.collect {} }
        advanceUntilIdle()

        vm.onUpdateStyleTuning("glass_opacity", StyleTuningValue.FloatVal(0.75f))
        advanceUntilIdle()
        assertEquals(
            listOf(Triple(LiquidGlassPackId, "glass_opacity", StyleTuningValue.FloatVal(0.75f))),
            repo.setStyleTuningCalls,
        )
        assertEquals(
            StyleTuningValue.FloatVal(0.75f),
            vm.uiState.value.styleTuningByStyleKit[LiquidGlassPackId]?.get("glass_opacity"),
        )

        vm.onResetStyleTuning()
        advanceUntilIdle()
        assertEquals(listOf(LiquidGlassPackId), repo.resetStyleTuningCalls)
        assertNull(vm.uiState.value.styleTuningByStyleKit[LiquidGlassPackId])
        collectJob.cancel()
    }

    @Test
    fun `onUpdateStyleTuning 与 onResetStyleTuning 同步锁定触发时风格不受后续切换竞态串写`() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val repo = FakeSettingsRepository().apply {
            effect.value = EffectSettings(styleKitId = MioOriginalPackId)
        }
        val vm = SettingsViewModel(repo)

        // 协程尚未调度执行前切走风格：微调写入必须仍落回触发瞬间的 mio_floating（并按 step=0.05 规整）
        vm.onUpdateStyleTuning("surface_opacity", StyleTuningValue.FloatVal(0.82f))
        repo.effect.value = EffectSettings(styleKitId = LiquidGlassPackId)

        // 触发重置后再切走风格：重置必须仍落回触发瞬间的 mio_liquid_glass
        vm.onResetStyleTuning()
        repo.effect.value = EffectSettings(styleKitId = NeumorphismPackId)

        advanceUntilIdle()
        assertEquals(
            listOf(Triple(MioOriginalPackId, "surface_opacity", StyleTuningValue.FloatVal(0.80f))),
            repo.setStyleTuningCalls,
        )
        assertEquals(listOf(LiquidGlassPackId), repo.resetStyleTuningCalls)
    }

    @Test
    fun `onUpdateStyleTuning 写入侧白名单拒写未声明键与空schema风格并钳位规整越界数值`() = runTest {
        // 1. mio_floating 拒写未声明键 baseKind / evil_key / grainOpacity
        val repo = FakeSettingsRepository().apply {
            effect.value = EffectSettings(styleKitId = MioOriginalPackId)
        }
        val vm = SettingsViewModel(repo)
        vm.onUpdateStyleTuning("baseKind", StyleTuningValue.TextVal("Glass"))
        vm.onUpdateStyleTuning("evil_key", StyleTuningValue.FloatVal(0.5f))
        vm.onUpdateStyleTuning("grainOpacity", StyleTuningValue.FloatVal(0.3f))
        advanceUntilIdle()
        assertTrue(repo.setStyleTuningCalls.isEmpty(), "未声明键不得写入仓库")

        // 2. M3E 拒写未声明的材质键（surface_opacity / bevel_strength）
        repo.effect.value = EffectSettings(styleKitId = M3ePackId)
        vm.onUpdateStyleTuning("surface_opacity", StyleTuningValue.FloatVal(0.8f))
        vm.onUpdateStyleTuning("bevel_strength", StyleTuningValue.FloatVal(0.5f))
        advanceUntilIdle()
        assertTrue(repo.setStyleTuningCalls.isEmpty(), "mio_m3e 必须拒写未声明的材质微调键")

        // 3. 越界数值先按 schema 钳位并按 step 规整后再落盘
        repo.effect.value = EffectSettings(styleKitId = MioOriginalPackId)
        vm.onUpdateStyleTuning("surface_opacity", StyleTuningValue.FloatVal(99f))
        vm.onUpdateStyleTuning("surface_opacity", StyleTuningValue.FloatVal(-5f))
        vm.onUpdateStyleTuning("surface_blur", StyleTuningValue.FloatVal(17.2f))
        advanceUntilIdle()
        assertEquals(
            listOf(
                Triple(MioOriginalPackId, "surface_opacity", StyleTuningValue.FloatVal(1.0f)),
                Triple(MioOriginalPackId, "surface_opacity", StyleTuningValue.FloatVal(0.45f)),
                Triple(MioOriginalPackId, "surface_blur", StyleTuningValue.FloatVal(18f)),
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
                prefs[stringPreferencesKey("style_kit_id")] = MioOriginalPackId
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
            val rawFloating = loaded.tuningByStyleKit[MioOriginalPackId].orEmpty()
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
                    textColors = textColors(baseScheme, lightExtendColors()),
                    extendColors = lightExtendColors(),
                    codeHighlightColors = lightCodeHighlightColors(baseScheme.onSurface),
                    flow = lightFlowColors(),
                    ink = resolveBuiltInInkPack(InkPackId.STANDARD),
                    isDark = false,
                ),
                allowGlass = true,
            )
            assertEquals(
                setOf(
                    "surface_opacity",
                    "surface_blur",
                    "border_strength",
                    StyleSettingKeys.SHOW_MESSAGE_BUBBLE,
                    StyleSettingKeys.AVATAR_SURGE,
                    StyleSettingKeys.MESSAGE_ANIMATION,
                    StyleSettingKeys.SCROLL_BOUNCE,
                ),
                resolved.sanitizedTuning.keys,
            )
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
