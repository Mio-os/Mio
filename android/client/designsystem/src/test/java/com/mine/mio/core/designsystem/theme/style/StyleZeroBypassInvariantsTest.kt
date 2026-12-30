package com.mine.mio.core.designsystem.theme.style

import androidx.compose.animation.core.SnapSpec
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MotionScheme
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.component.resolveCompactFieldSurfaceStyle
import com.mine.mio.core.designsystem.icon.LocalMioIconPack
import com.mine.mio.core.designsystem.theme.MioTheme
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * T-A3 / T-A4：Android 风格包零绕过核心不变量单测：
 * - CompactTextField 聚焦态保留粗描边与 DirectionalBevel；
 * - DefaultChatStageRenderer.TopBar 保持 Squircle 曲率与 0dp 锐角；
 * - MotionParadigm.Instant 注入全 6 槽 SnapSpec 的 MotionScheme；
 * - StyleShapeTokens.toMaterialShapes() 全 8 槽（含 M3 1.5.0 *Increased/extraExtraLarge）归零；
 * - LocalMioIconPack 未提供时 Fail-Fast 抛 IllegalStateException。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class StyleZeroBypassInvariantsTest {

    @get:Rule
    val compose = createComposeRule()

    @Before
    fun setUp() {
        DesignSystemTestFixtures.install()
    }

    @After
    fun tearDown() {
        DesignSystemTestFixtures.reset()
    }

    @Test
    fun tA3_compactFieldFocusedPreservesThickBorderAndDirectionalBevel() {
        val focusColor = Color(0xFF1A73E8)
        val thickBase = SurfaceStyle(
            fill = SurfaceFill.Solid(Color(0xFFFFFFFF)),
            stroke = SurfaceStroke(width = 2.dp, color = Color(0xFF000000)),
            rimStroke = null,
        )
        val focusedThick = resolveCompactFieldSurfaceStyle(
            baseStyle = thickBase,
            focused = true,
            hairline = 2.dp,
            focusColor = focusColor,
        )
        assertTrue(
            "Focused border must stay >= 2.dp when base/hairline is 2.dp",
            (focusedThick.stroke?.width ?: 0.dp) >= 2.dp,
        )
        assertEquals(focusColor, focusedThick.stroke?.color)

        val bevel = SurfaceRimStroke.DirectionalBevel(
            width = 1.dp,
            lightColor = Color.White,
            darkColor = Color.Black,
        )
        val neuBase = SurfaceStyle(
            fill = SurfaceFill.Solid(Color(0xFFE5E8EC)),
            stroke = null,
            rimStroke = bevel,
        )
        val focusedNeu = resolveCompactFieldSurfaceStyle(
            baseStyle = neuBase,
            focused = true,
            hairline = 1.dp,
            focusColor = focusColor,
        )
        assertSame("Neumorphism DirectionalBevel must not be wiped on focus", bevel, focusedNeu.rimStroke)
    }

    @Test
    fun tA3_chatTopBarPillPreservesSquircleAndZeroSharpGeometry() {
        val squircleShapes = DesignSystemTestFixtures.fakeShapes(cornerCurve = CornerCurve.Squircle)
        val squirclePill = resolveChatTopBarPillShape(squircleShapes)
        assertTrue(
            "Squircle pack TopBar pill must be ContinuousRoundedCornerShape, got $squirclePill",
            squirclePill is ContinuousRoundedCornerShape,
        )

        val sharpShapes = StyleShapeTokens.fromGeometry(
            xsCorner = 0.dp,
            smallCorner = 0.dp,
            mediumCorner = 0.dp,
            largeCorner = 0.dp,
            groupOuterCorner = 0.dp,
            groupInnerCorner = 0.dp,
            groupItemSpacing = 4.dp,
            bubbleTailCorner = 0.dp,
            cornerCurve = CornerCurve.Circular,
        )
        val sharpPill = resolveChatTopBarPillShape(sharpShapes)
        val probeSize = Size(100f, 100f)
        val probeDensity = Density(1f)
        assertTrue(sharpPill is androidx.compose.foundation.shape.CornerBasedShape)
        val c = sharpPill as androidx.compose.foundation.shape.CornerBasedShape
        assertEquals(0f, c.topStart.toPx(probeSize, probeDensity), 1e-4f)
        assertEquals(0f, c.topEnd.toPx(probeSize, probeDensity), 1e-4f)
        assertEquals(0f, c.bottomEnd.toPx(probeSize, probeDensity), 1e-4f)
        assertEquals(0f, c.bottomStart.toPx(probeSize, probeDensity), 1e-4f)
    }

    @Test
    fun tA4_instantMotionParadigmProvidesAllSnapSpecsInMaterialMotionScheme() {
        val baseKit = DesignSystemTestFixtures.fakeFloatingPack
        val instantKit = baseKit.copy(
            id = "test_instant_pack",
            tokens = baseKit.tokens.copy(
                motion = baseKit.tokens.motion.copy(paradigm = MotionParadigm.Instant),
            ),
        )
        var capturedScheme: MotionScheme? = null
        compose.setContent {
            MioTheme(styleKit = instantKit) {
                capturedScheme = MaterialTheme.motionScheme
            }
        }
        compose.waitForIdle()

        val scheme = requireNotNull(capturedScheme)
        assertTrue(scheme.defaultSpatialSpec<Float>() is SnapSpec)
        assertTrue(scheme.fastSpatialSpec<Float>() is SnapSpec)
        assertTrue(scheme.slowSpatialSpec<Float>() is SnapSpec)
        assertTrue(scheme.defaultEffectsSpec<Float>() is SnapSpec)
        assertTrue(scheme.fastEffectsSpec<Float>() is SnapSpec)
        assertTrue(scheme.slowEffectsSpec<Float>() is SnapSpec)
    }

    @Test
    fun tA4_sharpGeometryZeroesAllEightMaterialShapeSlotsIncludingIncreasedVariants() {
        val sharpShapes = StyleShapeTokens.fromGeometry(
            xsCorner = 0.dp,
            smallCorner = 0.dp,
            mediumCorner = 0.dp,
            largeCorner = 0.dp,
            groupOuterCorner = 0.dp,
            groupInnerCorner = 0.dp,
            groupItemSpacing = 4.dp,
            bubbleTailCorner = 0.dp,
            cornerCurve = CornerCurve.Circular,
        )
        val m3 = sharpShapes.toMaterialShapes()
        val probeSize = Size(200f, 200f)
        val probeDensity = Density(1f)
        val allEight = listOf(
            "extraSmall" to m3.extraSmall,
            "small" to m3.small,
            "medium" to m3.medium,
            "large" to m3.large,
            "largeIncreased" to m3.largeIncreased,
            "extraLarge" to m3.extraLarge,
            "extraLargeIncreased" to m3.extraLargeIncreased,
            "extraExtraLarge" to m3.extraExtraLarge,
        )
        for ((name, shape) in allEight) {
            assertEquals("$name.topStart must be 0", 0f, shape.topStart.toPx(probeSize, probeDensity), 1e-4f)
            assertEquals("$name.topEnd must be 0", 0f, shape.topEnd.toPx(probeSize, probeDensity), 1e-4f)
            assertEquals("$name.bottomEnd must be 0", 0f, shape.bottomEnd.toPx(probeSize, probeDensity), 1e-4f)
            assertEquals("$name.bottomStart must be 0", 0f, shape.bottomStart.toPx(probeSize, probeDensity), 1e-4f)
        }
    }

    @Test
    fun tA4_localMioIconPackFailsFastWithoutProvider() {
        assertThrows(IllegalStateException::class.java) {
            compose.setContent {
                @Suppress("UNUSED_VARIABLE")
                val ignored = LocalMioIconPack.current
            }
            compose.waitForIdle()
        }
    }
}
