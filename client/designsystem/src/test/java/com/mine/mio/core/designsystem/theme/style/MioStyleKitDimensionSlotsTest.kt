package com.mine.mio.core.designsystem.theme.style

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.model.SurfaceBaseKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * StyleKit 尺寸槽位架构契约单测：
 * 验证 5 组可替换几何槽位（shapes / spacing / icons / controls / borders）默认对齐 Dimens，
 * 且第二套风格可直接整体覆写并映射至 Material Shapes，不耦合固定底线。
 */
class MioStyleKitDimensionSlotsTest {

    @Test
    fun defaultStyleKitExposesAllFiveGeometrySlotBlocksMatchingDimens() {
        val kit = MioStyleKits.Default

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
        val sharpCompactKit = MioStyleKits.Default.copy(
            id = "sharp_compact",
            label = "利落硬朗",
            shapes = MioStyleKits.Default.shapes.copy(
                xsCorner = 2.dp,
                smallCorner = 4.dp,
                mediumCorner = 6.dp,
                largeCorner = 10.dp,
            ),
            spacing = MioStyleKits.Default.spacing.copy(m = 10.dp, l = 14.dp),
            borders = MioStyleKits.Default.borders.copy(hairline = 1.5.dp, strong = 2.5.dp),
            surfaceCapabilities = MioStyleSurfaceCapabilities(
                defaultPresetId = "solid",
                supportedKinds = listOf(SurfaceBaseKind.Solid),
            ),
        )

        assertNotEquals(MioStyleKits.Default.shapes.mediumCorner, sharpCompactKit.shapes.mediumCorner)
        assertEquals(10.dp, sharpCompactKit.spacing.m)
        assertEquals(1.5.dp, sharpCompactKit.borders.hairline)

        val m3Shapes = sharpCompactKit.shapes.toMaterialShapes()
        assertEquals(RoundedCornerShape(2.dp), m3Shapes.extraSmall)
        assertEquals(RoundedCornerShape(4.dp), m3Shapes.small)
        assertEquals(RoundedCornerShape(6.dp), m3Shapes.medium)
        assertEquals(RoundedCornerShape(10.dp), m3Shapes.large)
    }

    @Test
    fun fixedSystemTouchFloorStaysPositiveAndIndependentOfStyleKit() {
        assertTrue(Dimens.touchTargetMin >= 44.dp)
        assertEquals(MioStyleKits.Default, MioStyleKits.resolve("nonexistent_kit_id"))
    }
}
