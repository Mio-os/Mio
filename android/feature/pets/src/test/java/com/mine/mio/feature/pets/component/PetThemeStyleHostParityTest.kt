package com.mine.mio.feature.pets.component

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.junit4.createComposeRule
import com.mine.mio.core.color.PresetThemes
import com.mine.mio.core.designsystem.theme.CustomTextFonts
import com.mine.mio.core.designsystem.theme.LocalBodyFonts
import com.mine.mio.core.designsystem.theme.ProvideMioStyleHost
import com.mine.mio.core.designsystem.theme.style.LocalMioStyleKit
import com.mine.mio.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.mio.core.designsystem.theme.style.StylePack
import com.mine.mio.core.designsystem.theme.style.StyleSettingKeys
import com.mine.mio.core.designsystem.theme.style.StyleSystemBootstrap
import com.mine.mio.core.designsystem.theme.style.SurfaceSlot
import com.mine.mio.core.designsystem.theme.style.SurfaceStyle
import com.mine.mio.core.designsystem.theme.style.packs.liquidglass.LiquidGlassPack
import com.mine.mio.core.designsystem.theme.style.packs.neumorphism.NeumorphismPack
import com.mine.mio.core.designsystem.theme.styleColors
import com.mine.mio.core.domain.repository.SettingsRepository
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
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * T03 真入口双根同源测试：同帧并排渲染 PetTheme 与 ProvideMioStyleHost（切换至纯新拟态 + 自定义 bevel_strength），
 * 断言两棵根树的 StylePack、SurfaceEngine 槽位、清洗微调、非破坏性暂挂投影、正文排版与配色完全一致。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class PetThemeStyleHostParityTest {

    @get:Rule
    val compose = createComposeRule()

    private data class ColorSchemeSnapshot(
        val slots: Map<com.mine.mio.core.designsystem.theme.ThemeColorSlot, Color>,
    ) {
        companion object {
            fun from(scheme: ColorScheme): ColorSchemeSnapshot = ColorSchemeSnapshot(
                slots = com.mine.mio.core.designsystem.theme.ThemeColorSlot.entries.associateWith { it.read(scheme) },
            )
        }
    }

    private data class RootSnapshot(
        val pack: StylePack,
        val sanitizedTuning: Map<String, StyleTuningValue>,
        val cardSurface: SurfaceStyle,
        val dialogSurface: SurfaceStyle,
        val supportsWallpaper: Boolean,
        val scrollBounce: Boolean,
        val avatarSurge: Boolean,
        val bodyFonts: CustomTextFonts,
        val colorScheme: ColorSchemeSnapshot,
    )

    @Test
    fun t03_petThemeAndProvideMioStyleHostProduceIdenticalStyleStateUnderNeumorphismTuning() {
        assertTrue(StyleSystemBootstrap.isInitialized)
        val theme = ThemeSettings(colorMode = ColorMode.Light, themeId = PresetThemes[1].id)
        val effect = EffectSettings(
            styleKitId = NeumorphismPack.id,
            tuningByStyleKit = mapOf(
                NeumorphismPack.id to mapOf(
                    "bevel_strength" to StyleTuningValue.FloatVal(0.35f),
                    StyleSettingKeys.AVATAR_SURGE to StyleTuningValue.BoolVal(true),
                    StyleSettingKeys.SCROLL_BOUNCE to StyleTuningValue.BoolVal(true),
                ),
            ),
        )
        val font = FontSettings(fontSize = 20, fontWeight = 600)
        val fakeRepo = FakePetsSettingsRepo(theme = theme, effect = effect, font = font)

        var hostSnapshot: RootSnapshot? = null
        var petSnapshot: RootSnapshot? = null

        compose.setContent {
            val liveEffect by fakeRepo.effectSettings.collectAsState(initial = fakeRepo.effectSettingsSnapshot())
            ProvideMioStyleHost(
                themeSettings = theme,
                effectSettings = liveEffect,
                fontSettings = font,
                isDark = false,
                allowGlass = true,
            ) {
                val engine = LocalSurfaceEngine.current
                hostSnapshot = RootSnapshot(
                    pack = LocalMioStyleKit.current,
                    sanitizedTuning = engine.resolved.sanitizedTuning,
                    cardSurface = engine.surface(SurfaceSlot.Card, null),
                    dialogSurface = engine.surface(SurfaceSlot.DialogSurface, null),
                    supportsWallpaper = engine.supportsWallpaper,
                    scrollBounce = engine.boolSetting(StyleSettingKeys.SCROLL_BOUNCE),
                    avatarSurge = engine.boolSetting(StyleSettingKeys.AVATAR_SURGE),
                    bodyFonts = LocalBodyFonts.current,
                    colorScheme = ColorSchemeSnapshot.from(MaterialTheme.styleColors.colorScheme),
                )
            }
            PetTheme(settings = fakeRepo) {
                val engine = LocalSurfaceEngine.current
                petSnapshot = RootSnapshot(
                    pack = LocalMioStyleKit.current,
                    sanitizedTuning = engine.resolved.sanitizedTuning,
                    cardSurface = engine.surface(SurfaceSlot.Card, null),
                    dialogSurface = engine.surface(SurfaceSlot.DialogSurface, null),
                    supportsWallpaper = engine.supportsWallpaper,
                    scrollBounce = engine.boolSetting(StyleSettingKeys.SCROLL_BOUNCE),
                    avatarSurge = engine.boolSetting(StyleSettingKeys.AVATAR_SURGE),
                    bodyFonts = LocalBodyFonts.current,
                    colorScheme = ColorSchemeSnapshot.from(MaterialTheme.styleColors.colorScheme),
                )
            }
        }
        compose.waitForIdle()

        val initialHost = requireNotNull(hostSnapshot)
        val initialPet = requireNotNull(petSnapshot)

        assertEquals(NeumorphismPack, initialPet.pack)
        assertEquals(StyleTuningValue.FloatVal(0.35f), initialPet.sanitizedTuning["bevel_strength"])
        assertFalse(initialPet.supportsWallpaper)
        assertTrue(initialPet.scrollBounce)
        assertEquals(initialHost, initialPet)

        // 运行期动态向 effectFlow 发射新风格包与微调值，验证 PetTheme 与 ProvideMioStyleHost 同步热更新（非首帧一次性快照）
        val switchedEffect = EffectSettings(
            styleKitId = LiquidGlassPack.id,
            tuningByStyleKit = mapOf(
                LiquidGlassPack.id to mapOf(
                    "glass_opacity" to StyleTuningValue.FloatVal(0.85f),
                    "glass_blur" to StyleTuningValue.FloatVal(16f),
                    StyleSettingKeys.AVATAR_SURGE to StyleTuningValue.BoolVal(true),
                    StyleSettingKeys.SCROLL_BOUNCE to StyleTuningValue.BoolVal(true),
                ),
            ),
        )
        compose.runOnIdle { fakeRepo.emitEffect(switchedEffect) }
        compose.waitForIdle()

        val switchedHost = requireNotNull(hostSnapshot)
        val switchedPet = requireNotNull(petSnapshot)
        assertEquals(LiquidGlassPack, switchedPet.pack)
        assertEquals(StyleTuningValue.FloatVal(0.85f), switchedPet.sanitizedTuning["glass_opacity"])
        assertEquals(StyleTuningValue.FloatVal(16f), switchedPet.sanitizedTuning["glass_blur"])
        assertTrue(switchedPet.supportsWallpaper)
        assertNotEquals(initialPet, switchedPet)
        assertEquals(switchedHost, switchedPet)

        // 同风格包内再次动态更新微调值，验证双根继续同源同步
        val retunedEffect = switchedEffect.copy(
            tuningByStyleKit = mapOf(
                LiquidGlassPack.id to mapOf(
                    "glass_opacity" to StyleTuningValue.FloatVal(0.55f),
                    "glass_blur" to StyleTuningValue.FloatVal(28f),
                ),
            ),
        )
        compose.runOnIdle { fakeRepo.emitEffect(retunedEffect) }
        compose.waitForIdle()

        val retunedHost = requireNotNull(hostSnapshot)
        val retunedPet = requireNotNull(petSnapshot)
        assertEquals(StyleTuningValue.FloatVal(0.55f), retunedPet.sanitizedTuning["glass_opacity"])
        assertEquals(StyleTuningValue.FloatVal(28f), retunedPet.sanitizedTuning["glass_blur"])
        assertEquals(retunedHost, retunedPet)
    }

    private class FakePetsSettingsRepo(
        theme: ThemeSettings,
        effect: EffectSettings,
        font: FontSettings,
    ) : SettingsRepository {
        private val themeFlow = MutableStateFlow(theme)
        private val effectFlow = MutableStateFlow(effect)
        private val preferenceFlow = MutableStateFlow(PreferenceSettings())
        private val fontFlow = MutableStateFlow(font)
        private val profileFlow = MutableStateFlow(UserProfile())

        fun emitEffect(next: EffectSettings) {
            effectFlow.value = next
        }

        override val themeSettings: Flow<ThemeSettings> get() = themeFlow
        override val effectSettings: Flow<EffectSettings> get() = effectFlow
        override val preferenceSettings: Flow<PreferenceSettings> get() = preferenceFlow
        override val fontSettings: Flow<FontSettings> get() = fontFlow
        override val userProfile: Flow<UserProfile> get() = profileFlow
        override val crashAutoLogEnabled: Flow<Boolean> get() = MutableStateFlow(false)

        override fun themeSettingsSnapshot(): ThemeSettings = themeFlow.value
        override fun effectSettingsSnapshot(): EffectSettings = effectFlow.value
        override fun fontSettingsSnapshot(): FontSettings = fontFlow.value
        override fun preferenceSettingsSnapshot(): PreferenceSettings = preferenceFlow.value
        override fun userProfileSnapshot(): UserProfile = profileFlow.value

        override suspend fun setColorMode(mode: ColorMode) = Unit
        override suspend fun setThemeId(id: String) = Unit
        override suspend fun setDynamicColor(enabled: Boolean) = Unit
        override suspend fun createCustomTheme(theme: CustomTheme) = Unit
        override suspend fun updateCustomTheme(theme: CustomTheme): Boolean = false
        override suspend fun deleteCustomTheme(id: String) = Unit
        override suspend fun setSidebarMode(mode: SidebarMode) = Unit
        override suspend fun setMarkdown(enabled: Boolean) = Unit
        override suspend fun setLatex(enabled: Boolean) = Unit
        override suspend fun setMermaid(enabled: Boolean) = Unit
        override suspend fun setHtml(enabled: Boolean) = Unit
        override suspend fun setAutoScroll(enabled: Boolean) = Unit
        override suspend fun setHaptic(enabled: Boolean) = Unit
        override suspend fun setNavButton(enabled: Boolean) = Unit
        override suspend fun setRestoreLastSession(enabled: Boolean) = Unit
        override suspend fun setUserAvatar(enabled: Boolean) = Unit
        override suspend fun setAssistantHeader(display: AssistantHeaderDisplay) = Unit
        override suspend fun setDateTime(enabled: Boolean) = Unit
        override suspend fun setTokenStats(enabled: Boolean) = Unit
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
