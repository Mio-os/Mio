package com.mine.mio.core.designsystem.theme.style

import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.CutCornerShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.style.packs.liquidglass.LiquidGlassPack
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * StylePack 尺寸槽位与单源形状契约单测（含 T09）：
 * 验证 5 组可替换几何槽位（shapes / spacing / icons / controls / borders）默认对齐 Dimens，
 * 唯一 `StyleShapeTokens`（含 `fromGeometry`）在 0dp 锐角、超椭圆快路径、可选覆写与全仓单源扩展下满足全部不变量。
 */
class MioStyleKitDimensionSlotsTest {

    @Test
    fun defaultStyleKitExposesAllFiveGeometrySlotBlocksMatchingDimens() {
        val kit = StylePackRegistry.Default

        assertEquals(Dimens.radiusXs, kit.shapes.xsCorner)
        assertEquals(Dimens.spacingXxs, kit.spacing.xxs)
        assertEquals(Dimens.spacingXs, kit.spacing.xs)
        assertEquals(Dimens.spacingM, kit.spacing.m)
        assertEquals(Dimens.spacingL, kit.spacing.l)
        assertEquals(Dimens.pageSideInset, kit.spacing.pageSideInset)

        assertEquals(Dimens.iconXs, kit.icons.xs)
        assertEquals(Dimens.iconSmall, kit.icons.sm)
        assertEquals(Dimens.iconSmMd, kit.icons.smMd)
        assertEquals(Dimens.circleButtonIconMedium, kit.icons.md)
        assertEquals(Dimens.iconMedium, kit.icons.lg)

        assertEquals(Dimens.controlHeightXs, kit.controls.heightXs)
        assertEquals(Dimens.valuePillHeight, kit.controls.heightSm)
        assertEquals(Dimens.compactFieldMinHeight, kit.controls.heightMd)
        assertEquals(Dimens.entityCardMoreSize, kit.controls.heightLg)
        assertEquals(Dimens.dialogMaxWidthSm, kit.controls.dialogMaxWidthSm)
        assertEquals(Dimens.dialogMaxWidthMd, kit.controls.dialogMaxWidthMd)
        assertEquals(Dimens.dialogMaxWidthLg, kit.controls.dialogMaxWidthLg)
        assertEquals(Dimens.popoverMaxHeight, kit.controls.popoverMaxHeight)

        assertEquals(Dimens.borderHairline, kit.borders.hairline)
        assertEquals(Dimens.borderStrong, kit.borders.strong)
    }

    @Test
    fun secondStyleKitCanSwapGeometrySlotsWithoutTouchingBusinessCode() {
        val sharpShapes = StyleShapeTokens.fromGeometry(
            xsCorner = 2.dp,
            smallCorner = 4.dp,
            mediumCorner = 6.dp,
            largeCorner = 10.dp,
            groupOuterCorner = StylePackRegistry.Default.shapes.groupOuterCorner,
            groupInnerCorner = StylePackRegistry.Default.shapes.groupInnerCorner,
            groupItemSpacing = StylePackRegistry.Default.shapes.groupItemSpacing,
        )
        val sharpCompactKit = StylePackRegistry.Default.copy(
            id = "sharp_compact",
            label = "利落硬朗",
            tokens = StylePackRegistry.Default.tokens.copy(
                shapes = sharpShapes,
                spacing = StylePackRegistry.Default.spacing.copy(m = 10.dp, l = 14.dp),
                borders = StylePackRegistry.Default.borders.copy(hairline = 1.5.dp, strong = 2.5.dp),
            ),
        )

        assertNotEquals(StylePackRegistry.Default.shapes.mediumCorner, sharpCompactKit.shapes.mediumCorner)
        assertEquals(10.dp, sharpCompactKit.spacing.m)
        assertEquals(1.5.dp, sharpCompactKit.borders.hairline)

        val m3Shapes = sharpCompactKit.tokens.shapes.toMaterialShapes()
        assertEquals(RoundedCornerShape(2.dp), m3Shapes.extraSmall)
        assertEquals(RoundedCornerShape(4.dp), m3Shapes.small)
        assertEquals(RoundedCornerShape(6.dp), m3Shapes.medium)
        assertEquals(RoundedCornerShape(10.dp), m3Shapes.large)
    }

    @Test
    fun fixedSystemTouchFloorStaysPositiveAndIndependentOfStyleKit() {
        assertTrue(Dimens.touchTargetMin >= 44.dp)
        assertEquals(StylePackRegistry.Default, StylePackRegistry.resolve("nonexistent_kit_id"))
    }

    @Test
    fun sharpZeroGeometryClampsShapeForToZeroCornersWhileRoundedAndCutPreserveRadii() {
        val probeSize = Size(100f, 100f)
        val probeDensity = Density(1f)

        val zeroShapes = StyleShapeTokens.fromGeometry(
            xsCorner = 0.dp,
            smallCorner = 0.dp,
            mediumCorner = 0.dp,
            largeCorner = 0.dp,
            groupOuterCorner = 0.dp,
            groupInnerCorner = 0.dp,
            groupItemSpacing = 4.dp,
            bubbleTailCorner = 0.dp,
        )
        assertTrue(zeroShapes.isSharpGeometry)
        val sharpUniform = zeroShapes.shapeFor(22.dp)
        assertEquals(0f, sharpUniform.topStart.toPx(probeSize, probeDensity), 1e-4f)
        assertEquals(0f, sharpUniform.topEnd.toPx(probeSize, probeDensity), 1e-4f)
        assertEquals(0f, sharpUniform.bottomEnd.toPx(probeSize, probeDensity), 1e-4f)
        assertEquals(0f, sharpUniform.bottomStart.toPx(probeSize, probeDensity), 1e-4f)

        val sharpAsymmetric = zeroShapes.shapeFor(24.dp, 20.dp, 16.dp, 12.dp)
        assertEquals(0f, sharpAsymmetric.topStart.toPx(probeSize, probeDensity), 1e-4f)
        assertEquals(0f, sharpAsymmetric.topEnd.toPx(probeSize, probeDensity), 1e-4f)
        assertEquals(0f, sharpAsymmetric.bottomEnd.toPx(probeSize, probeDensity), 1e-4f)
        assertEquals(0f, sharpAsymmetric.bottomStart.toPx(probeSize, probeDensity), 1e-4f)

        val roundedDefault = StylePackRegistry.Default.shapes.shapeFor(22.dp)
        assertFalse(StylePackRegistry.Default.shapes.isSharpGeometry)
        assertEquals(22f, roundedDefault.topStart.toPx(probeSize, probeDensity), 1e-4f)
        val roundedAsym = StylePackRegistry.Default.shapes.shapeFor(24.dp, 20.dp, 16.dp, 12.dp)
        assertEquals(24f, roundedAsym.topStart.toPx(probeSize, probeDensity), 1e-4f)
        assertEquals(20f, roundedAsym.topEnd.toPx(probeSize, probeDensity), 1e-4f)
        assertEquals(16f, roundedAsym.bottomEnd.toPx(probeSize, probeDensity), 1e-4f)
        assertEquals(12f, roundedAsym.bottomStart.toPx(probeSize, probeDensity), 1e-4f)

        val cutShapes = StyleShapeTokens.fromGeometry(cornerCurve = CornerCurve.Cut)
        val cutUniform = cutShapes.shapeFor(14.dp)
        val cutAsym = cutShapes.shapeFor(18.dp, 12.dp, 8.dp, 4.dp)
        assertTrue("CornerCurve.Cut must produce CutCornerShape", cutUniform is CutCornerShape)
        assertTrue("CornerCurve.Cut 4-arg must produce CutCornerShape", cutAsym is CutCornerShape)
        assertEquals(14f, cutUniform.topStart.toPx(probeSize, probeDensity), 1e-4f)
        assertEquals(18f, cutAsym.topStart.toPx(probeSize, probeDensity), 1e-4f)
        assertEquals(4f, cutAsym.bottomStart.toPx(probeSize, probeDensity), 1e-4f)
    }

    @Test
    fun t09_zeroSharpGeometryAutoDerivesRectangleSemanticRolesAndZeroMaterialShapes() {
        val probeSize = Size(100f, 100f)
        val probeDensity = Density(1f)
        for (curve in CornerCurve.entries) {
            val sharpTokens = StyleShapeTokens.fromGeometry(
                xsCorner = 0.dp,
                smallCorner = 0.dp,
                mediumCorner = 0.dp,
                largeCorner = 0.dp,
                groupOuterCorner = 0.dp,
                groupInnerCorner = 0.dp,
                groupItemSpacing = 8.dp,
                bubbleTailCorner = 0.dp,
                cornerCurve = curve,
            )

            assertTrue("0dp geometry ($curve) must set isSharpGeometry=true", sharpTokens.isSharpGeometry)
            assertEquals(RectangleShape, sharpTokens.container)
            assertEquals(RectangleShape, sharpTokens.control)
            assertEquals(RectangleShape, sharpTokens.pill)
            assertEquals(RectangleShape, sharpTokens.avatar)
            assertEquals(RectangleShape, sharpTokens.bubble)
            assertEquals(RectangleShape, sharpTokens.overlay)
            for (openTop in listOf(false, true)) {
                for (openBottom in listOf(false, true)) {
                    assertEquals(RectangleShape, sharpTokens.bubbleSlice(openTop = openTop, openBottom = openBottom))
                }
            }
            val m3 = sharpTokens.toMaterialShapes()
            assertEquals(RoundedCornerShape(0.dp), m3.extraSmall)
            assertEquals(RoundedCornerShape(0.dp), m3.small)
            assertEquals(RoundedCornerShape(0.dp), m3.medium)
            assertEquals(RoundedCornerShape(0.dp), m3.large)
            assertEquals(RoundedCornerShape(0.dp), m3.extraLarge)

            val derived1 = sharpTokens.shapeFor(22.dp)
            val derived4 = sharpTokens.shapeFor(24.dp, 20.dp, 16.dp, 12.dp)
            for (s in listOf(derived1, derived4)) {
                assertEquals(0f, s.topStart.toPx(probeSize, probeDensity), 1e-4f)
                assertEquals(0f, s.topEnd.toPx(probeSize, probeDensity), 1e-4f)
                assertEquals(0f, s.bottomEnd.toPx(probeSize, probeDensity), 1e-4f)
                assertEquals(0f, s.bottomStart.toPx(probeSize, probeDensity), 1e-4f)
            }
        }

        // Optional overrides remain supported on fromGeometry(...) (e.g. CutCornerShape overrides in custom packs/tests)
        val overridden = StyleShapeTokens.fromGeometry(
            container = CutCornerShape(12.dp),
            control = CutCornerShape(8.dp),
            materialMedium = CutCornerShape(8.dp),
        )
        assertEquals(CutCornerShape(12.dp), overridden.container)
        assertEquals(CutCornerShape(8.dp), overridden.control)
        assertEquals(CutCornerShape(8.dp), overridden.toMaterialShapes().medium)
        assertEquals(CircleShape, overridden.pill)
    }

    @Test
    fun t09_liquidGlassPreservesSkRRectMaterialShapesAndContinuousSquircleShapeFor() {
        val lgShapes = LiquidGlassPack.shapes
        assertSame(LiquidGlassPack.tokens.shapes, lgShapes)
        assertFalse(lgShapes.isSharpGeometry)

        val m3 = lgShapes.toMaterialShapes()
        assertTrue("LiquidGlass material extraSmall must stay RoundedCornerShape", m3.extraSmall is RoundedCornerShape)
        assertTrue("LiquidGlass material small must stay RoundedCornerShape", m3.small is RoundedCornerShape)
        assertTrue("LiquidGlass material medium must stay RoundedCornerShape for SkRRect fast path", m3.medium is RoundedCornerShape)
        assertTrue("LiquidGlass material large must stay RoundedCornerShape", m3.large is RoundedCornerShape)
        assertTrue("LiquidGlass material extraLarge must stay RoundedCornerShape", m3.extraLarge is RoundedCornerShape)

        val squircle1 = lgShapes.shapeFor(16.dp)
        val squircle4 = lgShapes.shapeFor(16.dp, 12.dp, 8.dp, 4.dp)
        assertTrue("LiquidGlass shapeFor(16.dp) must be ContinuousRoundedCornerShape", squircle1 is ContinuousRoundedCornerShape)
        assertTrue("LiquidGlass 4-arg shapeFor must be ContinuousRoundedCornerShape", squircle4 is ContinuousRoundedCornerShape)
        assertTrue("LiquidGlass container must be ContinuousRoundedCornerShape", lgShapes.container is ContinuousRoundedCornerShape)
        assertTrue("LiquidGlass control must be ContinuousRoundedCornerShape", lgShapes.control is ContinuousRoundedCornerShape)
        assertTrue("LiquidGlass bubble must be ContinuousRoundedCornerShape", lgShapes.bubble is ContinuousRoundedCornerShape)
        assertTrue("LiquidGlass overlay must be ContinuousRoundedCornerShape", lgShapes.overlay is ContinuousRoundedCornerShape)
        assertEquals(CircleShape, lgShapes.pill)
        assertEquals(CircleShape, lgShapes.avatar)
    }

    @Test
    fun t09_singleSourceMaterialThemeMioShapesAndNoDualShapeModelAcrossRepo() {
        assertSame(
            "StylePack.shapes must be the exact same StyleShapeTokens instance as StylePack.tokens.shapes",
            StylePackRegistry.Default.tokens.shapes,
            StylePackRegistry.Default.shapes,
        )
        assertTrue(
            "StylePackTokens must not retain legacy duplicate 'geometry' field",
            StylePackTokens::class.java.declaredFields.none { it.name == "geometry" },
        )
        assertThrows(ClassNotFoundException::class.java) {
            Class.forName("com.mine.mio.core.designsystem.theme.style.MioStyleShapes")
        }

        val androidRoot = locateAndroidRootDir()
        val declRegex = Regex("""(?m)^\s*(?:public\s+)?val\s+MaterialTheme\.mioShapes\b""")
        val legacyImportRegex = Regex("""(?m)^\s*import\s+com\.mine\.mio\.core\.designsystem\.theme\.mioShapes\b""")
        val declFiles = mutableListOf<String>()
        val legacyImportFiles = mutableListOf<String>()
        androidRoot.walkTopDown()
            .onEnter { it.name != "build" && it.name != ".gradle" }
            .filter { it.isFile && it.extension == "kt" }
            .forEach { file ->
                val rel = file.relativeTo(androidRoot).invariantSeparatorsPath
                val text = file.readText(Charsets.UTF_8)
                if (declRegex.containsMatchIn(text)) declFiles += rel
                if (legacyImportRegex.containsMatchIn(text)) legacyImportFiles += rel
            }

        assertEquals(
            "Repository must declare exactly one MaterialTheme.mioShapes extension (in StyleMotionHelpers.kt), found: $declFiles",
            listOf("client/designsystem/src/main/java/com/mine/mio/core/designsystem/theme/style/StyleMotionHelpers.kt"),
            declFiles,
        )
        assertTrue(
            "Zero files may import legacy com.mine.mio.core.designsystem.theme.mioShapes, found: $legacyImportFiles",
            legacyImportFiles.isEmpty(),
        )

        val shapeKt = File(androidRoot, "client/designsystem/src/main/java/com/mine/mio/core/designsystem/theme/Shape.kt")
        assertTrue("Shape.kt must exist", shapeKt.isFile)
        assertTrue(
            "Dead code AppShapes must be removed from Shape.kt",
            !shapeKt.readText(Charsets.UTF_8).contains("val AppShapes"),
        )
    }

    private fun locateAndroidRootDir(): File {
        var dir: File? = File(System.getProperty("user.dir") ?: ".").canonicalFile
        while (dir != null) {
            if (File(dir, "settings.gradle.kts").isFile && File(dir, "client/designsystem").isDirectory) return dir
            val nested = File(dir, "android")
            if (File(nested, "settings.gradle.kts").isFile && File(nested, "client/designsystem").isDirectory) return nested
            dir = dir.parentFile
        }
        error("Cannot locate android root from user.dir=${System.getProperty("user.dir")}")
    }
}
