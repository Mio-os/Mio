package com.mine.mio.core.designsystem.theme.style

import androidx.compose.foundation.shape.CutCornerShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.theme.Dimens
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * StylePack 尺寸槽位架构契约单测：
 * 验证 5 组可替换几何槽位（shapes / spacing / icons / controls / borders）默认对齐 Dimens，
 * 且第二套风格可直接整体覆写并映射至 Material Shapes，不耦合固定底线。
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
        val sharpShapes = StylePackRegistry.Default.shapes.copy(
            xsCorner = 2.dp,
            smallCorner = 4.dp,
            mediumCorner = 6.dp,
            largeCorner = 10.dp,
        )
        val sharpCompactKit = StylePackRegistry.Default.copy(
            id = "sharp_compact",
            label = "利落硬朗",
            tokens = StylePackRegistry.Default.tokens.copy(
                shapes = sharpShapes.toStyleShapeTokens(),
                geometry = sharpShapes,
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

        val zeroShapes = MioStyleShapes(
            xsCorner = 0.dp,
            smallCorner = 0.dp,
            mediumCorner = 0.dp,
            largeCorner = 0.dp,
            groupOuterCorner = 0.dp,
            groupInnerCorner = 0.dp,
            groupItemSpacing = 4.dp,
            bubbleTailCorner = 0.dp,
        )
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
        assertEquals(22f, roundedDefault.topStart.toPx(probeSize, probeDensity), 1e-4f)
        val roundedAsym = StylePackRegistry.Default.shapes.shapeFor(24.dp, 20.dp, 16.dp, 12.dp)
        assertEquals(24f, roundedAsym.topStart.toPx(probeSize, probeDensity), 1e-4f)
        assertEquals(20f, roundedAsym.topEnd.toPx(probeSize, probeDensity), 1e-4f)
        assertEquals(16f, roundedAsym.bottomEnd.toPx(probeSize, probeDensity), 1e-4f)
        assertEquals(12f, roundedAsym.bottomStart.toPx(probeSize, probeDensity), 1e-4f)

        val cutShapes = StylePackRegistry.Default.shapes.copy(cornerCurve = CornerCurve.Cut)
        val cutUniform = cutShapes.shapeFor(14.dp)
        val cutAsym = cutShapes.shapeFor(18.dp, 12.dp, 8.dp, 4.dp)
        assertTrue("CornerCurve.Cut must produce CutCornerShape", cutUniform is CutCornerShape)
        assertTrue("CornerCurve.Cut 4-arg must produce CutCornerShape", cutAsym is CutCornerShape)
        assertEquals(14f, cutUniform.topStart.toPx(probeSize, probeDensity), 1e-4f)
        assertEquals(18f, cutAsym.topStart.toPx(probeSize, probeDensity), 1e-4f)
        assertEquals(4f, cutAsym.bottomStart.toPx(probeSize, probeDensity), 1e-4f)
    }
}
