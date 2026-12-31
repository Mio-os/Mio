package com.mine.mio.core.designsystem.theme.style

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.junit4.v2.createComposeRule
import com.mine.mio.core.color.PresetThemes
import com.mine.mio.core.designsystem.theme.AppTextColors
import com.mine.mio.core.designsystem.theme.BaseFlowColors
import com.mine.mio.core.designsystem.theme.CodeHighlightColors
import com.mine.mio.core.designsystem.theme.ColorPolicy
import com.mine.mio.core.designsystem.theme.ExtendColors
import com.mine.mio.core.designsystem.theme.ProvideMioStyleHost
import com.mine.mio.core.designsystem.theme.ResolvedInkColors
import com.mine.mio.core.designsystem.theme.ResolvedStyleColors
import com.mine.mio.core.designsystem.theme.codeHighlightColors
import com.mine.mio.core.designsystem.theme.extendColors
import com.mine.mio.core.designsystem.theme.flowColors
import com.mine.mio.core.designsystem.theme.inkColors
import com.mine.mio.core.designsystem.theme.style.packs.MioBuiltInStylePacks
import com.mine.mio.core.designsystem.theme.style.packs.liquidglass.LiquidGlassPack
import com.mine.mio.core.designsystem.theme.style.packs.m3e.M3ePack
import com.mine.mio.core.designsystem.theme.style.packs.neumorphism.NeumorphismPack
import com.mine.mio.core.designsystem.theme.style.packs.original.MioOriginalPack
import com.mine.mio.core.designsystem.theme.styleColors
import com.mine.mio.core.designsystem.theme.textColors
import com.mine.mio.core.model.ColorMode
import com.mine.mio.core.model.EffectSettings
import com.mine.mio.core.model.ThemeSettings
import kotlin.math.max
import kotlin.math.min
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Task A2 前置测试题：
 * - T-A06：`NeumorphismPack` 极端 Google MCU 种子色全表面/容器/outlineVariant 零穿透与明度不变量；
 * - T-A07：`LiquidGlassPack` 极端 Google MCU 种子色暗色 OLED 黑 + 炭灰 / 亮色纯白 + 浅灰阶梯零穿透；
 * - T-A09：真 `ProvideMioStyleHost` 挂载 4 套正式包与热切风格/明暗时 `LocalStyleColors` 单源一致性；
 * - T-A10：自定义风格包热注册 → 激活 → 热注销回退 `primaryPackId` 且存档无损 → 重新注册自动恢复。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class StylePackColorPolicyInvariantTest {

    private val bootstrap = StylePacksTestBootstrapRule()
    private val compose = createComposeRule()

    @get:Rule
    val rules: RuleChain = RuleChain.outerRule(bootstrap).around(compose)

    private val extremeSeeds = listOf(
        "black" to 0xFF000000L,
        "white" to 0xFFFFFFFFL,
        "magenta" to 0xFFFF00FFL,
    )

    @Test
    fun tA06_neumorphismPackEliminatesSurfaceBleedAcrossExtremeMcuSeeds() {
        assertEquals(ColorPolicy.AccentAndTint, NeumorphismPack.colorPolicy)
        assertEquals(ColorPolicy.Full, MioOriginalPack.colorPolicy)
        assertEquals(ColorPolicy.Full, M3ePack.colorPolicy)

        for ((seedLabel, seedArgb) in extremeSeeds) {
            for (isDark in listOf(false, true)) {
                val baseInput = buildMcuSeedBaseColorInput(seedArgb, isDark)
                val resolved = StyleResolver.resolve(
                    pack = NeumorphismPack,
                    rawTuning = emptyMap(),
                    baseInput = baseInput,
                    allowGlass = true,
                )
                val s = resolved.colors.colorScheme
                val label = "Neumorphism/$seedLabel/dark=$isDark"

                // 强调色跟随输入种子色
                assertEquals("$label primary must follow baseInput accent", baseInput.scheme.primary, s.primary)

                // 全量表面/容器/outlineVariant 槽位严格落入安全浮雕明度区间且零纯白/纯黑穿透
                val surfaceSlots = listOf(
                    "background" to s.background,
                    "surface" to s.surface,
                    "surfaceBright" to s.surfaceBright,
                    "surfaceDim" to s.surfaceDim,
                    "surfaceVariant" to s.surfaceVariant,
                    "surfaceContainerLowest" to s.surfaceContainerLowest,
                    "surfaceContainerLow" to s.surfaceContainerLow,
                    "surfaceContainer" to s.surfaceContainer,
                    "surfaceContainerHigh" to s.surfaceContainerHigh,
                    "surfaceContainerHighest" to s.surfaceContainerHighest,
                    "outlineVariant" to s.outlineVariant,
                )
                for ((slotName, color) in surfaceSlots) {
                    val luma = perceptualLuma(color)
                    assertNotEquals("$label.$slotName must not bleed pure White", Color.White, color)
                    assertNotEquals("$label.$slotName must not bleed pure Black", Color.Black, color)
                    if (isDark) {
                        assertTrue(
                            "$label.$slotName dark emboss luma=$luma out of [0.155, 0.22] (color=$color)",
                            luma in 0.155f..0.22f,
                        )
                    } else {
                        assertTrue(
                            "$label.$slotName light emboss luma=$luma out of [0.88, 0.925] (color=$color)",
                            luma in 0.88f..0.925f,
                        )
                    }
                }

                // codeHighlightColors 15 槽全非空有效
                val codeSlots = allCodeHighlightNamedSlots(resolved.colors.codeHighlightColors)
                assertEquals(15, codeSlots.size)
                for ((name, color) in codeSlots) {
                    assertNotEquals("$label codeHighlight.$name must be specified", Color.Unspecified, color)
                    assertTrue("$label codeHighlight.$name must be visible", color.alpha > 0f)
                }
            }
        }
    }

    @Test
    fun tA07_liquidGlassPackEliminatesSurfaceBleedAcrossExtremeMcuSeeds() {
        assertEquals(ColorPolicy.AccentAndTint, LiquidGlassPack.colorPolicy)

        for ((seedLabel, seedArgb) in extremeSeeds) {
            for (isDark in listOf(false, true)) {
                val baseInput = buildMcuSeedBaseColorInput(seedArgb, isDark)
                val resolved = StyleResolver.resolve(
                    pack = LiquidGlassPack,
                    rawTuning = emptyMap(),
                    baseInput = baseInput,
                    allowGlass = true,
                )
                val s = resolved.colors.colorScheme
                val label = "LiquidGlass/$seedLabel/dark=$isDark"

                // 强调色跟随输入种子色
                assertEquals("$label primary must follow baseInput accent", baseInput.scheme.primary, s.primary)

                if (isDark) {
                    assertEquals("$label dark background must be OLED #000000", Color.Black, s.background)
                    assertEquals("$label dark surface must be OLED #000000", Color.Black, s.surface)
                    val charcoalSlots = listOf(
                        "surfaceDim" to s.surfaceDim,
                        "surfaceBright" to s.surfaceBright,
                        "surfaceVariant" to s.surfaceVariant,
                        "surfaceContainerLowest" to s.surfaceContainerLowest,
                        "surfaceContainerLow" to s.surfaceContainerLow,
                        "surfaceContainer" to s.surfaceContainer,
                        "surfaceContainerHigh" to s.surfaceContainerHigh,
                        "surfaceContainerHighest" to s.surfaceContainerHighest,
                        "outlineVariant" to s.outlineVariant,
                    )
                    for ((slotName, color) in charcoalSlots) {
                        val luma = perceptualLuma(color)
                        val chroma = srgbChroma(color)
                        assertTrue(
                            "$label.$slotName must stay in dark charcoal luma <= 0.30 (actual=$luma, color=$color)",
                            luma in 0f..0.30f,
                        )
                        assertTrue(
                            "$label.$slotName must have low neutral chroma <= 0.04 (actual=$chroma, color=$color)",
                            chroma <= 0.04f,
                        )
                    }
                } else {
                    assertEquals("$label light surfaceBright must be #FFFFFF", Color.White, s.surfaceBright)
                    assertEquals("$label light surfaceContainerLowest must be #FFFFFF", Color.White, s.surfaceContainerLowest)
                    val lightLadderSlots = listOf(
                        "background" to s.background,
                        "surface" to s.surface,
                        "surfaceDim" to s.surfaceDim,
                        "surfaceVariant" to s.surfaceVariant,
                        "surfaceContainerLow" to s.surfaceContainerLow,
                        "surfaceContainer" to s.surfaceContainer,
                        "surfaceContainerHigh" to s.surfaceContainerHigh,
                        "surfaceContainerHighest" to s.surfaceContainerHighest,
                        "outlineVariant" to s.outlineVariant,
                    )
                    for ((slotName, color) in lightLadderSlots) {
                        val luma = perceptualLuma(color)
                        val chroma = srgbChroma(color)
                        assertTrue(
                            "$label.$slotName must stay in light gray ladder luma >= 0.78 (actual=$luma, color=$color)",
                            luma in 0.78f..0.99f,
                        )
                        assertTrue(
                            "$label.$slotName must have low neutral chroma <= 0.04 (actual=$chroma, color=$color)",
                            chroma <= 0.04f,
                        )
                    }
                }

                // codeHighlightColors 15 槽全非空有效
                val codeSlots = allCodeHighlightNamedSlots(resolved.colors.codeHighlightColors)
                assertEquals(15, codeSlots.size)
                for ((name, color) in codeSlots) {
                    assertNotEquals("$label codeHighlight.$name must be specified", Color.Unspecified, color)
                }
            }
        }
    }

    @Test
    fun tA09_provideMioStyleHostKeepsLocalStyleColorsSingleSourceAcrossPacksAndHotSwitches() {
        var activePackId by mutableStateOf(MioOriginalPack.id)
        var darkMode by mutableStateOf(false)

        var capturedStyleColors: ResolvedStyleColors? = null
        var capturedScheme: ColorScheme? = null
        var capturedTextColors: AppTextColors? = null
        var capturedExtendColors: ExtendColors? = null
        var capturedCodeColors: CodeHighlightColors? = null
        var capturedFlowColors: BaseFlowColors? = null
        var capturedInkColors: ResolvedInkColors? = null
        var capturedPackId: String? = null
        var capturedEngineColors: ResolvedStyleColors? = null

        compose.setContent {
            ProvideMioStyleHost(
                themeSettings = ThemeSettings(
                    colorMode = if (darkMode) ColorMode.Dark else ColorMode.Light,
                    themeId = PresetThemes[1].id,
                ),
                effectSettings = EffectSettings(styleKitId = activePackId),
                isDark = darkMode,
            ) {
                capturedStyleColors = MaterialTheme.styleColors
                capturedScheme = MaterialTheme.colorScheme
                capturedTextColors = MaterialTheme.textColors
                capturedExtendColors = MaterialTheme.extendColors
                capturedCodeColors = MaterialTheme.codeHighlightColors
                capturedFlowColors = MaterialTheme.flowColors
                capturedInkColors = MaterialTheme.inkColors
                capturedPackId = LocalMioStyleKit.current.id
                capturedEngineColors = LocalSurfaceEngine.current.resolved.colors
            }
        }

        val packIds = listOf(
            MioOriginalPack.id,
            NeumorphismPack.id,
            LiquidGlassPack.id,
            M3ePack.id,
            MioOriginalPack.id,
        )
        for (packId in packIds) {
            for (dark in listOf(false, true)) {
                compose.runOnIdle {
                    activePackId = packId
                    darkMode = dark
                }
                // 推进超过 360ms 配色过渡动画让 animatedColorScheme 落定
                compose.mainClock.advanceTimeBy(500L)
                compose.waitForIdle()

                val label = "pack=$packId/dark=$dark"
                val sc = requireNotNull(capturedStyleColors)
                val scheme = requireNotNull(capturedScheme)
                val engineColors = requireNotNull(capturedEngineColors)

                assertEquals("$label active pack id", packId, capturedPackId)
                assertEquals("$label MaterialTheme.textColors must match LocalStyleColors", sc.textColors, capturedTextColors)
                assertEquals("$label MaterialTheme.extendColors must match LocalStyleColors", sc.extendColors, capturedExtendColors)
                assertEquals("$label MaterialTheme.codeHighlightColors must match LocalStyleColors", sc.codeHighlightColors, capturedCodeColors)
                assertEquals("$label MaterialTheme.flowColors must match LocalStyleColors", sc.flow, capturedFlowColors)
                assertEquals("$label MaterialTheme.inkColors must match LocalStyleColors", sc.ink, capturedInkColors)
                assertColorSchemesEqualByValue("$label MaterialTheme.colorScheme vs LocalStyleColors", sc.colorScheme, scheme)
                assertColorSchemesEqualByValue("$label LocalSurfaceEngine.resolved vs LocalStyleColors", engineColors.colorScheme, sc.colorScheme)
                assertEquals("$label LocalSurfaceEngine extendColors vs LocalStyleColors", engineColors.extendColors, sc.extendColors)
                assertEquals("$label LocalSurfaceEngine codeHighlightColors vs LocalStyleColors", engineColors.codeHighlightColors, sc.codeHighlightColors)
            }
        }
    }

    @Test
    fun tA10_hotUnregisterCustomPackFallsBackToPrimaryWithoutMutatingPersistedEffectSettings() {
        val customId = "custom_hot_swap_pack_ta10"
        val customPack = MioOriginalPack.copy(
            id = customId,
            label = "热插拔测试包",
            description = "验证热注销回退 primaryPackId 且重装恢复",
        )
        var persistedEffect by mutableStateOf(EffectSettings(styleKitId = customId))
        var activePackId: String? = null

        try {
            StylePackRegistry.register(customPack)
            compose.setContent {
                ProvideMioStyleHost(
                    themeSettings = ThemeSettings(colorMode = ColorMode.Light, themeId = PresetThemes.first().id),
                    effectSettings = persistedEffect,
                    isDark = false,
                ) {
                    activePackId = LocalMioStyleKit.current.id
                }
            }
            compose.waitForIdle()
            assertEquals("Registered custom pack must activate immediately", customId, activePackId)
            assertEquals(customId, persistedEffect.styleKitId)

            // 热注销自定义包：宿主立即整包回退至 primaryPackId，且持久化 styleKitId 存档不被覆盖
            assertTrue(StylePackRegistry.unregister(customId))
            compose.waitForIdle()
            assertEquals(
                "Unregistering active custom pack must fall back to primaryPackId",
                MioBuiltInStylePacks.PRIMARY_PACK_ID,
                activePackId,
            )
            assertEquals(
                "Persisted EffectSettings.styleKitId must remain untouched after unregister",
                customId,
                persistedEffect.styleKitId,
            )

            // 重新注册同名自定义包：宿主自动恢复激活该自定义包
            StylePackRegistry.register(customPack)
            compose.waitForIdle()
            assertEquals(
                "Re-registering same custom pack ID must auto-restore activation",
                customId,
                activePackId,
            )
        } finally {
            StylePackRegistry.unregister(customId)
        }
    }

    private fun srgbChroma(color: Color): Float =
        max(color.red, max(color.green, color.blue)) - min(color.red, min(color.green, color.blue))
}
