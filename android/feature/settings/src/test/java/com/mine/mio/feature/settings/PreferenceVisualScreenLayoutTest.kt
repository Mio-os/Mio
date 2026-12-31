package com.mine.mio.feature.settings

import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.datastore.core.okio.OkioStorage
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.PreferencesSerializer
import com.mine.mio.core.datastore.PreferenceSettingsDataStore
import com.mine.mio.core.datastore.SettingsDataStore
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.ProvideMioStyleHost
import com.mine.mio.core.designsystem.theme.style.StyleSettingKeys
import com.mine.mio.core.designsystem.theme.style.packs.m3e.M3ePackId
import com.mine.mio.core.designsystem.theme.style.packs.neumorphism.NeumorphismPackId
import com.mine.mio.core.designsystem.theme.style.packs.original.MioOriginalPackId
import com.mine.mio.core.domain.repository.SettingsRepository
import com.mine.mio.core.model.ChatBackgroundSettings
import com.mine.mio.core.model.EffectSettings
import com.mine.mio.core.model.StyleTuningValue
import com.mine.mio.core.model.ThemeSettings
import com.mine.mio.core.repository.SettingsRepositoryImpl
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okio.FileSystem
import okio.Path.Companion.toOkioPath
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

// 外观偏好页 Compose 布局与结构守门（Robolectric）：
// 1. 保留 UI 风格（Mio 原风/纯新拟态/液态玻璃/Material 3 Expressive）、声明式风格微调、主题配色、背景与字体、动效；
// 2. T06 闭环守门：Mio 原风渲染 3 项微调，纯新拟态渲染 1 项斜面高光，M3E 空 schema 零渲染；
// 3. 反例守门：严禁回流重复「颜色模式」、旧材质大类切换（纯色/细颗粒/表面材质/材质微调）与「字体家族 / 导入字体」入口。
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class PreferenceVisualScreenLayoutTest {

    @get:Rule
    val compose = createComposeRule()

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun `外观偏好页展示风格配色背景动效且不含重复颜色模式与旧材质字体家族入口`() {
        compose.setContent {
            MioTheme {
                PreferenceVisualScreen(
                    viewModel = settingsLayoutViewModel(),
                    onBack = {},
                )
            }
        }
        compose.waitForIdle()

        compose.onNodeWithText("UI 风格").assertExists()
        compose.onNodeWithText("Mio 原风").assertExists()
        compose.onNodeWithText("纯新拟态").assertExists()
        compose.onNodeWithText("液态玻璃").assertExists()
        compose.onNodeWithText("Material 3 Expressive").assertExists()
        compose.onNodeWithText("主题配色").assertExists()
        compose.onNodeWithText("背景与字体").assertExists()
        compose.onNodeWithText("字体大小").assertExists()
        compose.onNodeWithText("字体粗细").assertExists()

        // T06: Mio 原风声明式微调（3 项材质 + 4 项 OS 自治开关）自动渲染
        compose.onNodeWithText("风格参数微调").assertExists()
        compose.onNodeWithText("表面不透明度").assertExists()
        compose.onNodeWithText("模糊半径").assertExists()
        compose.onNodeWithText("描边强度").assertExists()
        compose.onNodeWithText("显示消息气泡").assertExists()
        compose.onNodeWithText("生成时头像涌动").assertExists()

        // 0.0.2 Clean Break：旧全局「视觉动效 / 消息气泡」分区已物理移除，全部收口进各风格 OS 自治面板
        compose.onNodeWithText("视觉动效").assertDoesNotExist()
        compose.onNodeWithText("头像涌动").assertDoesNotExist()

        // 1 包 1 字体收口：外观页严禁再展示字体家族与外部字体导入入口
        compose.onNodeWithText("字体家族").assertDoesNotExist()
        compose.onNodeWithText("自定义字体").assertDoesNotExist()
        compose.onNodeWithText("新建字体").assertDoesNotExist()

        // 反例守门：旧风格名称、重复颜色模式与旧材质大类切换不得回流
        compose.onNodeWithText("经典简洁").assertDoesNotExist()
        compose.onNodeWithText("沉浸悬浮").assertDoesNotExist()
        compose.onNodeWithText("iOS 液态玻璃").assertDoesNotExist()
        compose.onNodeWithText("颜色模式").assertDoesNotExist()
        compose.onNodeWithText("表面材质").assertDoesNotExist()
        compose.onNodeWithText("材质微调").assertDoesNotExist()
        compose.onNodeWithText("细颗粒").assertDoesNotExist()
        compose.onNodeWithText("玻璃").assertDoesNotExist()
    }

    @Test
    fun `t06_M3E仅渲染OS自治开关且无材质微调滑杆`() {
        compose.setContent {
            MioTheme {
                PreferenceVisualScreen(
                    viewModel = settingsLayoutViewModel(
                        effect = EffectSettings(styleKitId = M3ePackId),
                    ),
                    onBack = {},
                )
            }
        }
        compose.waitForIdle()

        compose.onNodeWithTag("style_tuning_panel").assertExists()
        compose.onNodeWithText("显示消息气泡").assertExists()
        compose.onNodeWithText("表面不透明度").assertDoesNotExist()
        compose.onNodeWithText("斜面高光强度").assertDoesNotExist()
    }

    @Test
    fun `t07_切换纯新拟态隐藏壁纸入口且保留壁纸配置切回原风自动恢复`() {
        val savedBackground = ChatBackgroundSettings(
            activeBackground = "/tmp/saved_wallpaper.png",
            followNodeBackground = false,
        )
        val effectFlow = MutableStateFlow(EffectSettings(styleKitId = MioOriginalPackId))
        val bgFlow = MutableStateFlow(savedBackground)
        val repo = object : SettingsLayoutRepo() {
            override val effectSettings get() = effectFlow
            override val chatBackgroundSettings get() = bgFlow
            override fun effectSettingsSnapshot() = effectFlow.value
            override fun chatBackgroundSettingsSnapshot() = bgFlow.value
            override suspend fun setStyleKitId(id: String) {
                effectFlow.value = effectFlow.value.copy(styleKitId = id)
            }
        }
        val vm = SettingsViewModel(repo)

        compose.setContent {
            val activeEffect by effectFlow.collectAsState()
            ProvideMioStyleHost(
                themeSettings = ThemeSettings(),
                effectSettings = activeEffect,
                isDark = false,
            ) {
                PreferenceVisualScreen(
                    viewModel = vm,
                    onBack = {},
                )
            }
        }
        compose.waitForIdle()

        compose.onNodeWithText("聊天背景").assertExists()
        compose.onNodeWithText("图片").assertExists()

        // 切到不支持壁纸的纯新拟态：直接隐藏壁纸入口，零暂挂横幅，壁纸配置完整保留
        compose.runOnIdle { effectFlow.value = effectFlow.value.copy(styleKitId = NeumorphismPackId) }
        compose.waitForIdle()
        compose.onNodeWithText("聊天背景").assertDoesNotExist()
        assertEquals("/tmp/saved_wallpaper.png", bgFlow.value.activeBackground)

        // 切回支持壁纸的 Mio 原风：壁纸入口与已保存图片状态完整恢复
        compose.runOnIdle { effectFlow.value = effectFlow.value.copy(styleKitId = MioOriginalPackId) }
        compose.waitForIdle()
        compose.onNodeWithText("聊天背景").assertExists()
        compose.onNodeWithText("图片").assertExists()
    }

    @Test
    fun `t09_Mio原风通过OS自治调参切换消息气泡实时写回仓库`() {
        val setCalls = mutableListOf<Triple<String, String, StyleTuningValue>>()
        val repo = object : SettingsLayoutRepo(
            effect = EffectSettings(styleKitId = MioOriginalPackId),
        ) {
            override suspend fun setStyleTuningValue(styleKitId: String, key: String, value: StyleTuningValue) {
                setCalls += Triple(styleKitId, key, value)
            }
        }
        compose.setContent {
            MioTheme {
                PreferenceVisualScreen(
                    viewModel = SettingsViewModel(repo),
                    onBack = {},
                )
            }
        }
        compose.waitForIdle()

        compose.onNodeWithTag("style_tuning_toggle_${StyleSettingKeys.SHOW_MESSAGE_BUBBLE}")
            .performScrollTo()
            .performClick()
        compose.waitForIdle()

        assertEquals(
            listOf(Triple(MioOriginalPackId, StyleSettingKeys.SHOW_MESSAGE_BUBBLE, StyleTuningValue.BoolVal(false))),
            setCalls,
        )
    }

    @Test
    fun `t06_纯新拟态展示单滑杆且拖动滑杆与点击恢复默认直连ViewModel写回仓库`() {
        val setCalls = mutableListOf<Triple<String, String, StyleTuningValue>>()
        val resetCalls = mutableListOf<String>()
        val repo = object : SettingsLayoutRepo(
            effect = EffectSettings(
                styleKitId = NeumorphismPackId,
                tuningByStyleKit = mapOf(
                    NeumorphismPackId to mapOf(
                        "bevel_strength" to StyleTuningValue.FloatVal(0.4f),
                    ),
                ),
            ),
        ) {
            override suspend fun setStyleTuningValue(styleKitId: String, key: String, value: StyleTuningValue) {
                setCalls += Triple(styleKitId, key, value)
            }

            override suspend fun resetStyleTuning(styleKitId: String) {
                resetCalls += styleKitId
            }
        }
        compose.setContent {
            MioTheme {
                PreferenceVisualScreen(
                    viewModel = SettingsViewModel(repo),
                    onBack = {},
                )
            }
        }
        compose.waitForIdle()

        compose.onNodeWithText("风格参数微调").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("斜面高光强度").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("模糊半径").assertDoesNotExist()

        compose.onNodeWithTag("style_tuning_slider_bevel_strength")
            .performScrollTo()
            .performSemanticsAction(SemanticsActions.SetProgress) { it(0.65f) }
        compose.waitForIdle()

        assertEquals(
            listOf(
                Triple(
                    NeumorphismPackId,
                    "bevel_strength",
                    StyleTuningValue.FloatVal(0.65f),
                ),
            ),
            setCalls,
        )

        compose.onNodeWithTag("style_tuning_reset").performScrollTo().performClick()
        compose.waitForIdle()

        assertEquals(listOf(NeumorphismPackId), resetCalls)
    }

    @Test
    fun `t06_真实DataStore与EffectMirror闭环_拖动滑杆落盘回流UI并点击恢复默认双复位`() {
        val dsScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val rawStore = PreferenceDataStoreFactory.create(
                storage = OkioStorage(FileSystem.SYSTEM, PreferencesSerializer) {
                    File(tempFolder.root, "visual-t06-e2e.preferences_pb").toOkioPath()
                },
                scope = dsScope,
            )
            val mirror = InMemorySyncMirrorPrefs()
            val settingsDs = SettingsDataStore(rawStore, mirror)
            val prefDs = PreferenceSettingsDataStore(rawStore, mirror)
            val baseRepo = SettingsRepositoryImpl(settingsDs, prefDs)
            val dragDone = AtomicBoolean(false)
            val dragError = AtomicReference<Throwable?>(null)
            val resetDone = AtomicBoolean(false)
            val resetError = AtomicReference<Throwable?>(null)
            val repo = object : SettingsRepository by baseRepo {
                override suspend fun setStyleTuningValue(styleKitId: String, key: String, value: StyleTuningValue) {
                    try {
                        baseRepo.setStyleTuningValue(styleKitId, key, value)
                        if (key == "bevel_strength") dragDone.set(true)
                    } catch (t: Throwable) {
                        dragError.set(t)
                        throw t
                    }
                }

                override suspend fun resetStyleTuning(styleKitId: String) {
                    try {
                        baseRepo.resetStyleTuning(styleKitId)
                        resetDone.set(true)
                    } catch (t: Throwable) {
                        resetError.set(t)
                        throw t
                    }
                }
            }
            runBlocking(Dispatchers.IO) { withTimeout(5_000) { repo.setStyleKitId(NeumorphismPackId) } }
            val vm = SettingsViewModel(repo)

            compose.setContent {
                MioTheme {
                    PreferenceVisualScreen(
                        viewModel = vm,
                        onBack = {},
                    )
                }
            }
            compose.waitForIdle()

            // 初始默认值 bevel_strength = 1.0 -> 100%，未显示「已微调」
            compose.onNodeWithText("斜面高光强度").performScrollTo().assertIsDisplayed()
            compose.onNodeWithText("100%").assertExists()
            compose.onNodeWithText("已微调").assertDoesNotExist()

            // 真实拖动滑杆 -> 经 ViewModel -> SettingsRepositoryImpl -> SettingsDataStore -> EffectMirror 落盘并回流 UI
            compose.onNodeWithTag("style_tuning_slider_bevel_strength")
                .performScrollTo()
                .performSemanticsAction(SemanticsActions.SetProgress) { it(0.65f) }
            compose.waitUntil(timeoutMillis = 5_000) {
                ShadowLooper.idleMainLooper()
                dragDone.get() || dragError.get() != null
            }
            dragError.get()?.let { throw it }
            compose.waitUntil(timeoutMillis = 5_000) {
                ShadowLooper.idleMainLooper()
                compose.onAllNodesWithText("65%").fetchSemanticsNodes().isNotEmpty() &&
                    compose.onAllNodesWithText("已微调").fetchSemanticsNodes().isNotEmpty()
            }
            compose.waitForIdle()

            val persistedAfterDrag = runBlocking(Dispatchers.IO) { withTimeout(5_000) { settingsDs.effectSettings.first() } }
            assertEquals(
                StyleTuningValue.FloatVal(0.65f),
                persistedAfterDrag.tuningByStyleKit[NeumorphismPackId]?.get("bevel_strength"),
            )
            assertEquals(
                StyleTuningValue.FloatVal(0.65f),
                settingsDs.effectSettingsSnapshot().tuningByStyleKit[NeumorphismPackId]?.get("bevel_strength"),
            )
            // 全新 SettingsDataStore 重开同一文件 + Mirror，确认非内存假落盘
            val reopened = SettingsDataStore(rawStore, mirror)
            assertEquals(
                StyleTuningValue.FloatVal(0.65f),
                reopened.effectSettingsSnapshot().tuningByStyleKit[NeumorphismPackId]?.get("bevel_strength"),
            )

            // 点击「恢复默认」-> DataStore + Mirror + UI 三方同步双复位
            compose.onNodeWithTag("style_tuning_reset").performScrollTo().performClick()
            compose.waitUntil(timeoutMillis = 5_000) {
                ShadowLooper.idleMainLooper()
                resetDone.get() || resetError.get() != null
            }
            resetError.get()?.let { throw it }
            compose.waitUntil(timeoutMillis = 5_000) {
                ShadowLooper.idleMainLooper()
                compose.onAllNodesWithText("100%").fetchSemanticsNodes().isNotEmpty() &&
                    compose.onAllNodesWithText("已微调").fetchSemanticsNodes().isEmpty()
            }
            compose.waitForIdle()

            val persistedAfterReset = runBlocking(Dispatchers.IO) { withTimeout(5_000) { settingsDs.effectSettings.first() } }
            assertNull(persistedAfterReset.tuningByStyleKit[NeumorphismPackId])
            assertNull(settingsDs.effectSettingsSnapshot().tuningByStyleKit[NeumorphismPackId])
        } finally {
            dsScope.cancel()
        }
    }
}
