package com.mine.mio.core.designsystem.theme.style

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.text.font.FontFamily
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.ProvideMioStyleHost
import com.mine.mio.core.model.ColorMode
import com.mine.mio.core.model.EffectSettings
import com.mine.mio.core.model.StyleTuningValue
import com.mine.mio.core.model.ThemeSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.rules.RuleChain
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class StylePackRegistryAndPrecisionTest {

    private val bootstrap = DesignSystemFakeBootstrapRule()
    private val compose = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(bootstrap).around(compose)

    @Test
    fun registryRejectsReservedLegacyClassicAndUntrimmedIdsAndBumpsRevision() {
        val basePack = DesignSystemTestFixtures.fakeFloatingPack
        val legacyPack = basePack.copy(id = "mio_classic")
        assertThrows(StylePackValidationException::class.java) {
            StylePackRegistry.register(legacyPack)
        }

        val paddedPack = basePack.copy(id = " test_padded_pack ")
        assertThrows(StylePackValidationException::class.java) {
            StylePackRegistry.register(paddedPack)
        }

        val customPack = basePack.copy(id = "test_revision_bump_pack", label = "Rev Pack")
        val revBefore = StylePackRegistry.revision.value
        try {
            StylePackRegistry.register(customPack)
            val revAfterRegister = StylePackRegistry.revision.value
            assertTrue("register must bump revision", revAfterRegister > revBefore)

            // Re-registering identical pack does not bump redundantly
            StylePackRegistry.register(customPack)
            assertEquals(revAfterRegister, StylePackRegistry.revision.value)

            assertTrue(StylePackRegistry.unregister(customPack.id))
            assertTrue("unregister must bump revision", StylePackRegistry.revision.value > revAfterRegister)
        } finally {
            StylePackRegistry.unregister(customPack.id)
        }
    }

    @Test
    fun provideMioStyleHostReactsToHotUnregisterAndFallsBackToDefaultPack() {
        val basePack = DesignSystemTestFixtures.fakeFloatingPack
        val hotPack = basePack.copy(
            id = "test_hot_unregister_pack",
            label = "Hot Unregister Pack",
            capabilities = emptySet(),
            tuningSchema = StyleTuningSchema.Empty,
            tokens = basePack.tokens.copy(
                typography = DesignSystemTestFixtures.fakeTypography(fontFamily = FontFamily.Serif),
            ),
        )
        var capturedPackId: String? = null
        var capturedFontFamily: FontFamily? = null
        var capturedSupportsWallpaper: Boolean? = null
        var capturedAvatarSurge: Boolean? = null

        try {
            StylePackRegistry.register(hotPack)
            compose.setContent {
                ProvideMioStyleHost(
                    themeSettings = ThemeSettings(colorMode = ColorMode.Light),
                    effectSettings = EffectSettings(styleKitId = hotPack.id),
                    isDark = false,
                ) {
                    capturedPackId = LocalMioStyleKit.current.id
                    capturedFontFamily = MaterialTheme.typography.bodyLarge.fontFamily
                    capturedSupportsWallpaper = LocalSurfaceEngine.current.supportsWallpaper
                    capturedAvatarSurge = LocalSurfaceEngine.current.boolSetting(StyleSettingKeys.AVATAR_SURGE)
                }
            }
            compose.waitForIdle()

            assertEquals(hotPack.id, capturedPackId)
            assertEquals(FontFamily.Serif, capturedFontFamily)
            assertEquals(false, capturedSupportsWallpaper)
            assertEquals(false, capturedAvatarSurge)

            // Hot unregister while mounted must trigger reactive fallback to primaryPackId
            compose.runOnIdle { StylePackRegistry.unregister(hotPack.id) }
            compose.waitForIdle()

            assertEquals(StylePackRegistry.primaryPackId, capturedPackId)
            assertEquals(basePack.tokens.typography.fontFamily, capturedFontFamily)
            assertEquals(true, capturedSupportsWallpaper)
            assertEquals(true, capturedAvatarSurge)
        } finally {
            StylePackRegistry.unregister(hotPack.id)
        }
    }

    @Test
    fun standaloneMioThemeResolvesAutonomousSettingsAndCapabilitiesFromPack() {
        val docFlowPack = DesignSystemTestFixtures.fakeFloatingPack.copy(
            id = "test_standalone_theme_docflow",
            label = "Standalone DocFlow",
            capabilities = emptySet(),
            tuningSchema = StyleTuningSchema.Empty,
        )
        var supportsWallpaper: Boolean? = null
        var showBubble: Boolean? = null
        var avatarSurge: Boolean? = null
        var scrollBounce: Boolean? = null

        compose.setContent {
            MioTheme(
                styleKit = docFlowPack,
                tuning = mapOf(
                    StyleSettingKeys.SHOW_MESSAGE_BUBBLE to StyleTuningValue.BoolVal(true),
                    StyleSettingKeys.AVATAR_SURGE to StyleTuningValue.BoolVal(true),
                    StyleSettingKeys.SCROLL_BOUNCE to StyleTuningValue.BoolVal(true),
                ),
            ) {
                val engine = LocalSurfaceEngine.current
                supportsWallpaper = engine.supportsWallpaper
                showBubble = engine.boolSetting(StyleSettingKeys.SHOW_MESSAGE_BUBBLE)
                avatarSurge = engine.boolSetting(StyleSettingKeys.AVATAR_SURGE)
                scrollBounce = engine.boolSetting(StyleSettingKeys.SCROLL_BOUNCE)
            }
        }
        compose.waitForIdle()

        assertFalse(requireNotNull(supportsWallpaper))
        assertFalse(requireNotNull(showBubble))
        assertFalse(requireNotNull(avatarSurge))
        assertFalse(requireNotNull(scrollBounce))
    }

    @Test
    fun floatRangeSanitizeEliminatesIeee754TailDriftAtHighRangeAndFineStep() {
        val schema = StyleTuningSchema(
            listOf(
                StyleTuningParam.FloatRange(
                    key = "fine",
                    label = "Fine",
                    min = 0f,
                    max = 100f,
                    step = 0.05f,
                    defaultValue = 50f,
                ),
            ),
        )
        val snappedHigh = (schema.sanitize(mapOf("fine" to StyleTuningValue.FloatVal(99.95f)))["fine"]
            as StyleTuningValue.FloatVal).value
        assertEquals(99.95f, snappedHigh, 0f)
        assertEquals("99.95", snappedHigh.toString())

        val snappedMid = (schema.sanitize(mapOf("fine" to StyleTuningValue.FloatVal(1.2f)))["fine"]
            as StyleTuningValue.FloatVal).value
        assertEquals(1.2f, snappedMid, 0f)
        assertEquals("1.2", snappedMid.toString())
    }
}
