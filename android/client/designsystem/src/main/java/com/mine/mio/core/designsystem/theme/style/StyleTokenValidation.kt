package com.mine.mio.core.designsystem.theme.style

import com.mine.mio.core.designsystem.theme.ColorPolicy

internal const val MinTouchTargetDp = 44f
internal const val MinDialogWidthDp = 240f
internal const val MinViewportEdgeGapDp = 4f
internal const val MinAvatarSizeDp = 24f
internal const val MinAvatarCompactSizeDp = 16f

internal fun validateCapabilities(
    pack: StylePack,
    errors: MutableList<String>,
) {
    if (pack.colorPolicy == ColorPolicy.Locked && StyleCapability.InkPack in pack.capabilities) {
        errors += "StylePack '${pack.id}' with ColorPolicy.Locked must not declare StyleCapability.InkPack"
    }
}

internal fun validateBaselines(
    baselines: StyleBaselines,
    errors: MutableList<String>,
) {
    fun checkFloor(name: String, value: Float, minInclusive: Float) {
        if (!value.isFinite() || value < minInclusive) {
            errors += "baselines.$name must be finite and >= $minInclusive (was $value)"
        }
    }
    checkFloor("touchTargetMin", baselines.touchTargetMin.value, MinTouchTargetDp)
    checkFloor("dialogMinWidth", baselines.dialogMinWidth.value, MinDialogWidthDp)
    checkFloor("pageSideInset", baselines.pageSideInset.value, 0f)
    checkFloor("pageBottomInset", baselines.pageBottomInset.value, 0f)
    checkFloor("anchorGap", baselines.anchorGap.value, 0f)
    checkFloor("viewportEdgeGap", baselines.viewportEdgeGap.value, MinViewportEdgeGapDp)
    checkFloor("fabClearance", baselines.fabClearance.value, 0f)
    checkFloor("bottomNavClearance", baselines.bottomNavClearance.value, 0f)
    checkFloor("segmentTabClearance", baselines.segmentTabClearance.value, 0f)
    checkFloor("avatarSize", baselines.avatarSize.value, MinAvatarSizeDp)
    checkFloor("avatarCompactSize", baselines.avatarCompactSize.value, MinAvatarCompactSizeDp)
}

internal fun validateTokens(tokens: StylePackTokens, errors: MutableList<String>) {
    val shapes = tokens.shapes
    val spacing = tokens.spacing
    val icons = tokens.icons
    val controls = tokens.controls
    val borders = tokens.borders
    val dpChecks = listOf(
        "shapes.xsCorner" to shapes.xsCorner.value, "shapes.smallCorner" to shapes.smallCorner.value,
        "shapes.mediumCorner" to shapes.mediumCorner.value, "shapes.largeCorner" to shapes.largeCorner.value,
        "shapes.groupOuterCorner" to shapes.groupOuterCorner.value, "shapes.groupInnerCorner" to shapes.groupInnerCorner.value,
        "shapes.groupItemSpacing" to shapes.groupItemSpacing.value, "shapes.bubbleTailCorner" to shapes.bubbleTailCorner.value,
        "spacing.xxs" to spacing.xxs.value, "spacing.xs" to spacing.xs.value, "spacing.sm" to spacing.sm.value,
        "spacing.s" to spacing.s.value, "spacing.compact" to spacing.compact.value, "spacing.m" to spacing.m.value,
        "spacing.l" to spacing.l.value, "spacing.xl" to spacing.xl.value, "spacing.xxl" to spacing.xxl.value,
        "spacing.pageSideInset" to spacing.pageSideInset.value, "spacing.pageBottomInset" to spacing.pageBottomInset.value,
        "icons.xs" to icons.xs.value, "icons.sm" to icons.sm.value, "icons.smMd" to icons.smMd.value,
        "icons.md" to icons.md.value, "icons.lg" to icons.lg.value,
        "controls.heightXs" to controls.heightXs.value, "controls.heightSm" to controls.heightSm.value,
        "controls.heightMd" to controls.heightMd.value, "controls.heightLg" to controls.heightLg.value,
        "controls.createToolbarHeight" to controls.createToolbarHeight.value,
        "controls.dialogMaxWidthSm" to controls.dialogMaxWidthSm.value, "controls.dialogMaxWidthMd" to controls.dialogMaxWidthMd.value,
        "controls.dialogMaxWidthLg" to controls.dialogMaxWidthLg.value, "controls.popoverMaxHeight" to controls.popoverMaxHeight.value,
        "borders.hairline" to borders.hairline.value, "borders.strong" to borders.strong.value,
    )
    for ((name, value) in dpChecks) {
        if (!value.isFinite() || value < 0f) {
            errors += "$name must be finite and >= 0 (was $value)"
        }
    }
    shapes.groupPressedCorner?.let { pressed ->
        if (!pressed.value.isFinite() || pressed.value < 0f) {
            errors += "shapes.groupPressedCorner must be finite and >= 0 (was ${pressed.value})"
        }
    }
    validateBaselines(tokens.baselines, errors)
    if (tokens.baselines.pageSideInset != spacing.pageSideInset) {
        errors += "baselines.pageSideInset (${tokens.baselines.pageSideInset}) must match spacing.pageSideInset (${spacing.pageSideInset})"
    }
    if (tokens.baselines.pageBottomInset != spacing.pageBottomInset) {
        errors += "baselines.pageBottomInset (${tokens.baselines.pageBottomInset}) must match spacing.pageBottomInset (${spacing.pageBottomInset})"
    }
    if (tokens.motion.colorTransitionMs < 0) {
        errors += "motion.colorTransitionMs must be >= 0 (was ${tokens.motion.colorTransitionMs})"
    }
    when (val fb = tokens.motion.pressFeedback) {
        is PressFeedback.Scale -> {
            if (!fb.factor.isFinite() || fb.factor <= 0f || fb.factor > 2f) {
                errors += "motion.pressFeedback.factor must be finite and in (0, 2] (was ${fb.factor})"
            }
        }
        is PressFeedback.HardOffset -> {
            if (!fb.dx.value.isFinite() || !fb.dy.value.isFinite()) {
                errors += "motion.pressFeedback HardOffset dx/dy must be finite (was ${fb.dx}, ${fb.dy})"
            }
        }
        PressFeedback.FlipInset, PressFeedback.InvertFlash, PressFeedback.None -> Unit
    }
}
