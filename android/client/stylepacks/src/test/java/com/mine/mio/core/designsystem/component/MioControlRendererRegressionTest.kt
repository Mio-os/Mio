package com.mine.mio.core.designsystem.component

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ButtonColors
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.click
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import com.mine.mio.core.designsystem.icon.LocalMioIconPack
import com.mine.mio.core.designsystem.icon.MioIconKey
import com.mine.mio.core.designsystem.theme.ColorPolicy
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.style.ChromeBlurTarget
import com.mine.mio.core.designsystem.theme.style.ColorSpec
import com.mine.mio.core.designsystem.theme.style.CompiledSurfacePack
import com.mine.mio.core.designsystem.theme.style.DefaultControlRenderer
import com.mine.mio.core.designsystem.theme.style.FillSpec
import com.mine.mio.core.designsystem.theme.style.MioControlRenderer
import com.mine.mio.core.designsystem.theme.style.PreferenceSuspensions
import com.mine.mio.core.designsystem.theme.style.ShadowLayerSpec
import com.mine.mio.core.designsystem.theme.style.StrokeSpec
import com.mine.mio.core.designsystem.theme.style.StylePack
import com.mine.mio.core.designsystem.theme.style.StylePackTokens
import com.mine.mio.core.designsystem.theme.style.StylePacksTestBootstrapRule
import com.mine.mio.core.designsystem.theme.style.StyleShapeTokens
import com.mine.mio.core.designsystem.theme.style.StyleTuningSchema
import com.mine.mio.core.designsystem.theme.style.SurfaceSlot
import com.mine.mio.core.designsystem.theme.style.SurfaceSpec
import com.mine.mio.core.designsystem.theme.style.SurfaceSpecPack
import com.mine.mio.core.designsystem.theme.style.packs.neumorphism.NeumorphismControlRenderer
import com.mine.mio.core.designsystem.theme.style.packs.neumorphism.NeumorphismPack
import com.mine.mio.core.designsystem.theme.style.passthroughTestResolveColors
import com.mine.mio.core.designsystem.theme.style.testCompiledSemantics
import com.mine.mio.core.designsystem.theme.textColors
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Task A3 评审回归测试：
 * 1. Critical #1：短文案 `MioAlertDialog` 确认按钮右缘贴齐 280dp 弹窗右内边距；
 * 2. Critical #2 & Important #3：新拟态无 `.size()` `MioFilledIconButton` 紧凑不撑爆、热区 ≥ 44dp、通栏按钮右侧边缘可点；
 * 3. Important #4：`MioModalBottomSheet` `openBottom = true` 抑制底边描边 + `dragHandle` `Dismiss`/`Expand` 无障碍语义；
 * 4. Important #5：`shadowPad` 外阴影真实像素 + `MioFilledIconButton` 消费 `tokens.shapes.pill` 直角 + 禁用色回落。
 */
@OptIn(ExperimentalMaterial3Api::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MioControlRendererRegressionTest {

    private val bootstrap = StylePacksTestBootstrapRule()
    private val compose = createComposeRule()

    @get:Rule
    val rules: RuleChain = RuleChain.outerRule(bootstrap).around(compose)

    private fun buildTestPack(
        id: String,
        overlayShape: Shape = RectangleShape,
        pillShape: Shape = RectangleShape,
        controlRenderer: MioControlRenderer = DefaultControlRenderer(),
        controlRaisedFill: Long = 0xFFFFFFFF,
    ): StylePack = StylePack(
        id = id,
        label = id,
        description = "Regression test pack",
        colorPolicy = ColorPolicy.Full,
        tuningSchema = StyleTuningSchema.Empty,
        suspensions = PreferenceSuspensions.None,
        chromeBlurTarget = ChromeBlurTarget.None,
        tokens = com.mine.mio.core.designsystem.theme.style.packs.original.MioOriginalPack.tokens.copy(
            shapes = com.mine.mio.core.designsystem.theme.style.packs.original.MioOriginalPack.tokens.shapes.copy(
                container = RectangleShape,
                control = RectangleShape,
                pill = pillShape,
                avatar = pillShape,
                bubble = overlayShape,
                overlay = overlayShape,
            ),
        ),
        controlRenderer = controlRenderer,
        resolveColors = ::passthroughTestResolveColors,
        surfaceCompiler = { _, _, _, _ ->
            val defaultSpec = SurfaceSpec(
                fill = FillSpec.Solid(ColorSpec.Absolute(0xFFFFFFFF)),
                stroke = StrokeSpec(widthDp = 2f, color = ColorSpec.Absolute(0xFF000000)),
            )
            val dialogSpec = SurfaceSpec(
                fill = FillSpec.Solid(ColorSpec.Absolute(0xFFFFFFFF)),
                stroke = StrokeSpec(widthDp = 2f, color = ColorSpec.Absolute(0xFF000000)),
                outerShadows = listOf(
                    ShadowLayerSpec(0f, 0f, 4f, 4f, ColorSpec.Absolute(0xFF000000)),
                ),
            )
            val raisedSpec = SurfaceSpec(fill = FillSpec.Solid(ColorSpec.Absolute(controlRaisedFill)))
            val specPack = SurfaceSpecPack(
                SurfaceSlot.entries.associateWith { slot ->
                    when (slot) {
                        SurfaceSlot.DialogSurface -> dialogSpec
                        SurfaceSlot.ControlRaised -> raisedSpec
                        else -> defaultSpec
                    }
                },
            )
            CompiledSurfacePack(specPack, specPack, testCompiledSemantics(supportsGlass = false))
        },
        previewCard = {},
    )

    @Test
    fun shortTextMioAlertDialogAlignsConfirmButtonToTrailingPaddingAndPreservesOuterShadow() {
        val pack = buildTestPack(id = "reg_short_dialog")

        compose.setContent {
            MioTheme(styleKit = pack, darkTheme = false) {
                MioAlertDialog(
                    onDismissRequest = {},
                    modifier = Modifier.testTag("short_dialog"),
                    title = { Text("Hi") },
                    confirmButton = {
                        MioTextButton(
                            onClick = {},
                            modifier = Modifier.testTag("short_confirm"),
                        ) { Text("OK") }
                    },
                )
            }
        }
        compose.waitForIdle()

        val dialogBounds = compose.onNodeWithTag("short_dialog").getUnclippedBoundsInRoot()
        val confirmBounds = compose.onNodeWithTag("short_confirm").getUnclippedBoundsInRoot()
        assertTrue("Dialog width must satisfy 280dp minWidth, got ${dialogBounds.width}", dialogBounds.width >= 279.dp)

        // With propagateMinConstraints = true, confirmButton aligns flush to right edge minus 24dp dialog padding.
        val trailingGap = dialogBounds.right - confirmBounds.right
        assertTrue(
            "Confirm button right edge must align near 24dp trailing padding of 280dp dialog, got gap=$trailingGap (dialog=$dialogBounds, confirm=$confirmBounds)",
            trailingGap in 20.dp..28.dp,
        )

        // Outer shadow room renders the +4dp,+4dp hard black offset shadow outside the surface box.
        val rootBounds = compose.onNode(isDialog()).getUnclippedBoundsInRoot()
        assertTrue(
            "Dialog root must preserve +4dp shadowPad room (root=${rootBounds.width}x${rootBounds.height}, box=${dialogBounds.width}x${dialogBounds.height})",
            rootBounds.width > dialogBounds.width + 2.dp && rootBounds.height > dialogBounds.height + 2.dp,
        )
        val rootPixels = compose.onNode(isDialog()).captureToImage().toPixelMap()
        val shadowCorner = rootPixels[rootPixels.width - 2, rootPixels.height - 2]
        assertTrue("Bottom-right outer shadowPad pixel must render hard black shadow, got $shadowCorner", isSolidBlack(shadowCorner))
        val bottomLeftOutsideShadow = rootPixels[0, rootPixels.height - 2]
        assertFalse("Bottom-left pixel outside +4dp X offset must not be solid black, got $bottomLeftOutsideShadow", isSolidBlack(bottomLeftOutsideShadow))
    }

    @Test
    @Config(sdk = [36], qualifiers = "w412dp-h900dp-xhdpi")
    fun neumorphismExtendedControlsRespectCompactSizeTouchTargetsEdgeClicksAndDisabledColors() {
        var wideButtonClicks = 0
        var wideTextButtonClicks = 0
        var compactFilledClicks = 0
        var textDisabledColor = Color.Unspecified
        var textUnspecifiedFallbackColor = Color.Unspecified
        var expectedDisabledToken = Color.Unspecified
        var iconDisabledColor = Color.Unspecified
        var filledDisabledColor = Color.Unspecified

        compose.setContent {
            MioTheme(styleKit = NeumorphismPack, darkTheme = false) {
                expectedDisabledToken = MaterialTheme.textColors.disabled
                val checkIcon = LocalMioIconPack.current.resolve(MioIconKey.Check)
                Column(modifier = Modifier.width(320.dp)) {
                    MioFilledIconButton(
                        onClick = { compactFilledClicks += 1 },
                        modifier = Modifier.testTag("neu_compact_filled"),
                    ) {
                        Icon(checkIcon, contentDescription = "紧凑图标")
                    }
                    MioFilledIconButton(
                        onClick = {},
                        modifier = Modifier.size(40.dp).testTag("neu_explicit_40"),
                    ) {
                        Icon(checkIcon, contentDescription = "定尺寸图标")
                    }
                    MioIconButton(
                        onClick = {},
                        modifier = Modifier.testTag("neu_icon_btn"),
                    ) {
                        Icon(checkIcon, contentDescription = "普通图标")
                    }
                    MioCheckbox(
                        checked = false,
                        onCheckedChange = {},
                        modifier = Modifier.testTag("neu_checkbox"),
                    )
                    MioRadioButton(
                        selected = false,
                        onClick = {},
                        modifier = Modifier.testTag("neu_radio"),
                    )
                    MioButton(
                        onClick = { wideButtonClicks += 1 },
                        modifier = Modifier.fillMaxWidth().testTag("neu_wide_btn"),
                    ) { Text("点") }
                    MioTextButton(
                        onClick = { wideTextButtonClicks += 1 },
                        modifier = Modifier.fillMaxWidth().testTag("neu_wide_text_btn"),
                    ) { Text("点") }
                    MioTextButton(
                        onClick = {},
                        enabled = false,
                        colors = ButtonDefaults.textButtonColors(
                            contentColor = Color.Red,
                            disabledContentColor = Color.Blue,
                        ),
                    ) {
                        textDisabledColor = LocalContentColor.current
                        Text("禁用蓝")
                    }
                    MioTextButton(
                        onClick = {},
                        enabled = false,
                        colors = ButtonColors(
                            containerColor = Color.Transparent,
                            contentColor = Color.Red,
                            disabledContainerColor = Color.Transparent,
                            disabledContentColor = Color.Unspecified,
                        ),
                    ) {
                        textUnspecifiedFallbackColor = LocalContentColor.current
                        Text("回落色")
                    }
                    MioIconButton(
                        onClick = {},
                        enabled = false,
                        colors = IconButtonDefaults.iconButtonColors(
                            contentColor = Color.Red,
                            disabledContentColor = Color.Green,
                        ),
                    ) {
                        iconDisabledColor = LocalContentColor.current
                        Icon(checkIcon, contentDescription = null)
                    }
                    MioFilledIconButton(
                        onClick = {},
                        enabled = false,
                        colors = IconButtonDefaults.filledIconButtonColors(
                            contentColor = Color.Red,
                            disabledContentColor = Color.Cyan,
                        ),
                    ) {
                        filledDisabledColor = LocalContentColor.current
                        Icon(checkIcon, contentDescription = null)
                    }
                }
            }
        }
        compose.waitForIdle()

        val compactBounds = compose.onNodeWithTag("neu_compact_filled").getUnclippedBoundsInRoot()
        assertTrue(
            "Unsized MioFilledIconButton must stay compact (44..56dp), got ${compactBounds.width}x${compactBounds.height}",
            compactBounds.width in Dimens.touchTargetMin..56.dp && compactBounds.height in Dimens.touchTargetMin..56.dp,
        )
        val explicit40Bounds = compose.onNodeWithTag("neu_explicit_40").getUnclippedBoundsInRoot()
        assertTrue(
            "Explicit 40dp MioFilledIconButton must measure 40x40dp, got ${explicit40Bounds.width}x${explicit40Bounds.height}",
            explicit40Bounds.width in 39.dp..41.dp && explicit40Bounds.height in 39.dp..41.dp,
        )
        listOf("neu_icon_btn", "neu_checkbox", "neu_radio").forEach { tag ->
            val bounds = compose.onNodeWithTag(tag).getUnclippedBoundsInRoot()
            assertTrue(
                "$tag touch target must be >= ${Dimens.touchTargetMin}, got ${bounds.width}x${bounds.height}",
                bounds.width >= Dimens.touchTargetMin && bounds.height >= Dimens.touchTargetMin,
            )
        }

        // Far-right edge click on fillMaxWidth buttons must register.
        compose.onNodeWithTag("neu_compact_filled").performTouchInput { click(center) }
        compose.onNodeWithTag("neu_wide_btn").performTouchInput { click(Offset(width - 4f, height / 2f)) }
        compose.onNodeWithTag("neu_wide_text_btn").performTouchInput { click(Offset(width - 4f, height / 2f)) }
        compose.waitForIdle()
        assertEquals(1, compactFilledClicks)
        assertEquals("Right-edge click on fillMaxWidth MioButton must trigger onClick", 1, wideButtonClicks)
        assertEquals("Right-edge click on fillMaxWidth MioTextButton must trigger onClick", 1, wideTextButtonClicks)

        // Disabled color and Color.Unspecified fallback.
        assertEquals(Color.Blue, textDisabledColor)
        assertEquals(expectedDisabledToken, textUnspecifiedFallbackColor)
        assertEquals(Color.Green, iconDisabledColor)
        assertEquals(Color.Cyan, filledDisabledColor)
    }

    @Test
    fun mioModalBottomSheetRoundedOverlayOmitsBottomBorderStroke() {
        val pack = buildTestPack(
            id = "reg_sheet_open_bottom",
            overlayShape = RoundedCornerShape(20.dp),
        )

        compose.setContent {
            MioTheme(styleKit = pack, darkTheme = false) {
                MioModalBottomSheet(
                    onDismissRequest = {},
                    modifier = Modifier.testTag("open_bottom_sheet"),
                    sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
                    contentWindowInsets = { WindowInsets(0) },
                ) {
                    Box(modifier = Modifier.fillMaxWidth().height(160.dp).padding(16.dp)) {
                        Text("无底边框抽屉")
                    }
                }
            }
        }
        compose.waitForIdle()

        val pixels = compose.onNodeWithTag("open_bottom_sheet").captureToImage().toPixelMap()
        val topMid = pixels[pixels.width / 2, 0]
        val leftMid = pixels[0, pixels.height / 2]
        val rightMid = pixels[pixels.width - 1, pixels.height / 2]
        val bottomMid = pixels[pixels.width / 2, pixels.height - 1]
        val topLeftCorner = pixels[0, 0]

        assertTrue("Top border must be drawn in solid black, got $topMid", isSolidBlack(topMid))
        assertTrue("Left border must be drawn in solid black, got $leftMid", isSolidBlack(leftMid))
        assertTrue("Right border must be drawn in solid black, got $rightMid", isSolidBlack(rightMid))
        assertFalse("Rounded 20dp top-left corner must clip corner pixel (0,0), got $topLeftCorner", isSolidBlack(topLeftCorner))
        assertTrue(
            "openBottom=true must omit bottom edge border (expect white fill, not black stroke), got $bottomMid",
            isSolidWhite(bottomMid),
        )
    }

    @Test
    @Config(sdk = [36], qualifiers = "w412dp-h800dp-xhdpi")
    fun mioModalBottomSheetDragHandleExposesDismissAndExpandSemantics() {
        val pack = buildTestPack(id = "reg_sheet_a11y", overlayShape = RoundedCornerShape(20.dp))
        lateinit var capturedSheetState: androidx.compose.material3.SheetState

        compose.setContent {
            MioTheme(styleKit = pack, darkTheme = false) {
                capturedSheetState = rememberModalBottomSheetState(skipPartiallyExpanded = false)
                MioModalBottomSheet(
                    onDismissRequest = {},
                    sheetState = capturedSheetState,
                ) {
                    Box(modifier = Modifier.fillMaxWidth().height(640.dp)) {
                        Text("可展开无障碍抽屉")
                    }
                }
            }
        }
        compose.waitForIdle()

        assertEquals(SheetValue.PartiallyExpanded, capturedSheetState.currentValue)
        compose.onNodeWithContentDescription("拖动手柄")
            .assert(SemanticsMatcher.keyIsDefined(SemanticsActions.Dismiss))
            .assert(SemanticsMatcher.keyIsDefined(SemanticsActions.Expand))

        compose.onNodeWithContentDescription("拖动手柄").performSemanticsAction(SemanticsActions.Expand)
        compose.waitForIdle()
        assertEquals(SheetValue.Expanded, capturedSheetState.currentValue)
        compose.onNodeWithContentDescription("拖动手柄")
            .assert(SemanticsMatcher.keyIsDefined(SemanticsActions.Collapse))
    }

    @Test
    fun mioFilledIconButtonConsumesRectangularPillShapeForDefaultAndNeumorphism() {
        val defaultSharpPack = buildTestPack(
            id = "reg_pill_default",
            pillShape = RectangleShape,
            controlRenderer = DefaultControlRenderer(),
        )
        val neuSharpPack = buildTestPack(
            id = "reg_pill_neu",
            pillShape = RectangleShape,
            controlRenderer = NeumorphismControlRenderer,
            controlRaisedFill = 0xFF000000,
        )

        compose.setContent {
            Column(modifier = Modifier.background(Color.Magenta).padding(8.dp)) {
                MioTheme(styleKit = defaultSharpPack, darkTheme = false) {
                    val icon = LocalMioIconPack.current.resolve(MioIconKey.Check)
                    MioFilledIconButton(
                        onClick = {},
                        colors = IconButtonDefaults.filledIconButtonColors(
                            containerColor = Color.Black,
                            contentColor = Color.White,
                        ),
                        modifier = Modifier.size(44.dp).testTag("sharp_filled_default"),
                    ) {
                        Icon(icon, contentDescription = null)
                    }
                }
                MioTheme(styleKit = neuSharpPack, darkTheme = false) {
                    val icon = LocalMioIconPack.current.resolve(MioIconKey.Check)
                    MioFilledIconButton(
                        onClick = {},
                        modifier = Modifier.size(44.dp).testTag("sharp_filled_neu"),
                    ) {
                        Icon(icon, contentDescription = null)
                    }
                }
            }
        }
        compose.waitForIdle()

        listOf("sharp_filled_default", "sharp_filled_neu").forEach { tag ->
            val pixels = compose.onNodeWithTag(tag).captureToImage().toPixelMap()
            val corner = pixels[0, 0]
            assertTrue(
                "$tag must consume tokens.shapes.pill=RectangleShape (corner (0,0) must be solid black, not circularly clipped), got $corner",
                isSolidBlack(corner),
            )
        }
    }

    @Test
    fun `neumorphism FilledIconButton maps low-contrast onError to high-contrast error tint while keeping readable onSurface`() {
        var lightDeleteTint = Color.Unspecified
        var lightErrorColor = Color.Unspecified
        var lightPrimaryColor = Color.Unspecified
        var lightOnErrorColor = Color.Unspecified
        var lightOnSurfaceColor = Color.Unspecified
        var busyDisabledActiveDeleteTint = Color.Unspecified
        var enabledInactiveTint = Color.Unspecified
        var expectedOnSurfaceVariant = Color.Unspecified
        var lowContrastFallbackTint = Color.Unspecified
        var darkDeleteTint = Color.Unspecified
        var darkErrorColor = Color.Unspecified
        var voiceTint = Color.Unspecified
        var voiceExpectedOnSurface = Color.Unspecified

        compose.setContent {
            Column {
                MioTheme(styleKit = NeumorphismPack, darkTheme = false) {
                    val scheme = MaterialTheme.colorScheme
                    lightErrorColor = scheme.error
                    lightPrimaryColor = scheme.primary
                    lightOnErrorColor = scheme.onError
                    lightOnSurfaceColor = scheme.onSurface
                    expectedOnSurfaceVariant = scheme.onSurfaceVariant
                    voiceExpectedOnSurface = scheme.onSurface
                    MioFilledIconButton(
                        onClick = {},
                        active = true,
                        colors = IconButtonDefaults.filledIconButtonColors(
                            containerColor = scheme.error,
                            contentColor = scheme.onError,
                        ),
                    ) {
                        lightDeleteTint = androidx.compose.material3.LocalContentColor.current
                    }
                    // enabled = true && active = false：必须呈现清晰 onSurfaceVariant，绝不可误落禁用态 0.38f 残影
                    MioFilledIconButton(
                        onClick = {},
                        enabled = true,
                        active = false,
                    ) {
                        enabledInactiveTint = androidx.compose.material3.LocalContentColor.current
                    }
                    // active = true && enabled = false：走 disabledContentColor（不得白字压浅母板）
                    MioFilledIconButton(
                        onClick = {},
                        enabled = false,
                        active = true,
                        colors = IconButtonDefaults.filledIconButtonColors(
                            containerColor = scheme.error,
                            contentColor = scheme.onError,
                        ),
                    ) {
                        busyDisabledActiveDeleteTint = androidx.compose.material3.LocalContentColor.current
                    }
                    // content 与 container 双双低对比（白字 + 白底）：必须安全回退 fallback（primary），不得退回不可读白字
                    MioFilledIconButton(
                        onClick = {},
                        active = true,
                        colors = IconButtonDefaults.filledIconButtonColors(
                            containerColor = Color.White,
                            contentColor = Color.White,
                        ),
                    ) {
                        lowContrastFallbackTint = androidx.compose.material3.LocalContentColor.current
                    }
                    MioFilledIconButton(
                        onClick = {},
                        active = true,
                        colors = IconButtonDefaults.filledIconButtonColors(
                            containerColor = scheme.surfaceContainerHighest,
                            contentColor = scheme.onSurface,
                        ),
                    ) {
                        voiceTint = androidx.compose.material3.LocalContentColor.current
                    }
                }
                MioTheme(styleKit = NeumorphismPack, darkTheme = true) {
                    val scheme = MaterialTheme.colorScheme
                    darkErrorColor = scheme.error
                    MioFilledIconButton(
                        onClick = {},
                        active = true,
                        colors = IconButtonDefaults.filledIconButtonColors(
                            containerColor = scheme.error,
                            contentColor = scheme.onError,
                        ),
                    ) {
                        darkDeleteTint = androidx.compose.material3.LocalContentColor.current
                    }
                }
            }
        }
        compose.waitForIdle()

        assertEquals("浅色纯新拟态删除按钮必须用高对比 error 红而非白底白字 onError", lightErrorColor, lightDeleteTint)
        assertEquals("enabled=true && active=false 必须呈现清晰 onSurfaceVariant（非 0.38f 禁用残影）", expectedOnSurfaceVariant, enabledInactiveTint)
        assertTrue(
            "active=true && enabled=false 禁用态必须采用 onSurface 禁用色系且不得泄漏白字 onError (got=$busyDisabledActiveDeleteTint)",
            busyDisabledActiveDeleteTint != lightOnErrorColor &&
                busyDisabledActiveDeleteTint.copy(alpha = 1f) == lightOnSurfaceColor,
        )
        assertEquals("content 与 container 均低对比时必须安全回退 primary 而非不可读白字", lightPrimaryColor, lowContrastFallbackTint)
        assertEquals("暗色纯新拟态删除按钮必须用高对比 error 亮红而非黑底暗字 onError", darkErrorColor, darkDeleteTint)
        assertEquals("对母板已有高对比的 onSurface 前景色必须保持原样", voiceExpectedOnSurface, voiceTint)
    }

    @Test
    fun t04_neumorphismButtonRespectsExplicitAndOrthogonalDangerColorsInLightAndDark() {
        var capturedExplicitContentColor = Color.Unspecified
        var capturedDefaultContentColor = Color.Unspecified
        var expectedErrorColor = Color.Unspecified
        var expectedPrimaryColor = Color.Unspecified
        var lightDangerResolved = Color.Unspecified
        var lightPlateColor = Color.Unspecified
        var lightOnErrorColor = Color.Unspecified
        var lightErrorToken = Color.Unspecified
        var darkDangerResolved = Color.Unspecified
        var darkPlateColor = Color.Unspecified
        var darkOnErrorColor = Color.Unspecified
        var darkErrorToken = Color.Unspecified

        compose.setContent {
            Column {
                MioTheme(styleKit = NeumorphismPack, darkTheme = false) {
                    val scheme = MaterialTheme.colorScheme
                    expectedErrorColor = scheme.error
                    expectedPrimaryColor = scheme.primary
                    lightPlateColor = scheme.surface
                    lightOnErrorColor = scheme.onError
                    lightErrorToken = scheme.error
                    MioButton(
                        onClick = {},
                        colors = ButtonDefaults.buttonColors(contentColor = expectedErrorColor),
                        modifier = Modifier.testTag("t04_neu_error_btn"),
                    ) {
                        capturedExplicitContentColor = LocalContentColor.current
                        Text("删除")
                    }
                    MioButton(
                        onClick = {},
                        colors = ButtonDefaults.buttonColors(
                            containerColor = scheme.error,
                            contentColor = scheme.onError,
                        ),
                        modifier = Modifier.testTag("t04_neu_light_orthogonal_danger"),
                    ) {
                        lightDangerResolved = LocalContentColor.current
                        Text("确认删除")
                    }
                    MioButton(
                        onClick = {},
                        modifier = Modifier.testTag("t04_neu_default_btn"),
                    ) {
                        capturedDefaultContentColor = LocalContentColor.current
                        Text("默认")
                    }
                }
                MioTheme(styleKit = NeumorphismPack, darkTheme = true) {
                    val scheme = MaterialTheme.colorScheme
                    darkPlateColor = scheme.surface
                    darkOnErrorColor = scheme.onError
                    darkErrorToken = scheme.error
                    MioButton(
                        onClick = {},
                        colors = ButtonDefaults.buttonColors(
                            containerColor = scheme.error,
                            contentColor = scheme.onError,
                        ),
                        modifier = Modifier.testTag("t04_neu_dark_orthogonal_danger"),
                    ) {
                        darkDangerResolved = LocalContentColor.current
                        Text("暗色删除")
                    }
                }
            }
        }
        compose.waitForIdle()

        assertTrue(
            "Precondition: error color must differ from primary color",
            expectedErrorColor != expectedPrimaryColor,
        )
        assertEquals(
            "T04: MioButton with explicit colors must preserve contentColor instead of overriding with scheme.primary",
            expectedErrorColor,
            capturedExplicitContentColor,
        )
        assertEquals(
            "Default MioButton without explicit colors must still use scheme.primary",
            expectedPrimaryColor,
            capturedDefaultContentColor,
        )
        assertTrue(
            "Light 标准正交危险按钮不得将白字 onError 直接印在浅母板上，须映射为 error ($lightDangerResolved)",
            lightDangerResolved != lightOnErrorColor && lightDangerResolved == lightErrorToken,
        )
        assertTrue(
            "Light 标准正交危险按钮前景色与 surface 底板 WCAG 对比度须 >= 4.5 (actual=${wcagContrastRatio(lightDangerResolved.compositeOver(lightPlateColor), lightPlateColor)})",
            wcagContrastRatio(lightDangerResolved.compositeOver(lightPlateColor), lightPlateColor) >= 4.5,
        )
        assertTrue(
            "Dark 标准正交危险按钮不得将暗红棕 onError 印在深母板上，须映射为高亮 error ($darkDangerResolved)",
            darkDangerResolved != darkOnErrorColor && darkDangerResolved == darkErrorToken,
        )
        assertTrue(
            "Dark 标准正交危险按钮前景色与 surface 底板 WCAG 对比度须 >= 4.5 (actual=${wcagContrastRatio(darkDangerResolved.compositeOver(darkPlateColor), darkPlateColor)})",
            wcagContrastRatio(darkDangerResolved.compositeOver(darkPlateColor), darkPlateColor) >= 4.5,
        )
    }

    @Test
    fun t04_neumorphismFilledIconButtonDisabledAppliesDisabledControlAlpha() {
        compose.setContent {
            MioTheme(styleKit = NeumorphismPack, darkTheme = false) {
                val checkIcon = LocalMioIconPack.current.resolve(MioIconKey.Check)
                Column {
                    Box(modifier = Modifier.background(Color.White).testTag("t04_neu_filled_disabled_on_white")) {
                        MioFilledIconButton(
                            onClick = {},
                            enabled = false,
                            modifier = Modifier.size(44.dp),
                        ) {
                            Icon(checkIcon, contentDescription = "禁用白底")
                        }
                    }
                    Box(modifier = Modifier.background(Color.Black).testTag("t04_neu_filled_disabled_on_black")) {
                        MioFilledIconButton(
                            onClick = {},
                            enabled = false,
                            modifier = Modifier.size(44.dp),
                        ) {
                            Icon(checkIcon, contentDescription = "禁用黑底")
                        }
                    }
                    Box(modifier = Modifier.background(Color.Black).testTag("t04_neu_filled_enabled_active")) {
                        MioFilledIconButton(
                            onClick = {},
                            enabled = true,
                            active = true,
                            modifier = Modifier.size(44.dp),
                        ) {
                            Icon(checkIcon, contentDescription = "启用态")
                        }
                    }
                    Box(modifier = Modifier.background(Color.Black).testTag("t04_neu_filled_disabled_active")) {
                        MioFilledIconButton(
                            onClick = {},
                            enabled = false,
                            active = true,
                            modifier = Modifier.size(44.dp),
                        ) {
                            Icon(checkIcon, contentDescription = "禁用激活态")
                        }
                    }
                }
            }
        }
        compose.waitForIdle()

        val onWhitePixels = compose.onNodeWithTag("t04_neu_filled_disabled_on_white").captureToImage().toPixelMap()
        val onBlackPixels = compose.onNodeWithTag("t04_neu_filled_disabled_on_black").captureToImage().toPixelMap()
        val sampleX = 5
        val sampleY = onWhitePixels.height / 2
        val whiteSample = onWhitePixels[sampleX, sampleY]
        val blackSample = onBlackPixels[sampleX, sampleY]
        val expectedAlphaDelta = 1f - DisabledControlAlpha
        val actualDelta = whiteSample.red - blackSample.red
        assertTrue(
            "T04: Disabled MioFilledIconButton must apply DisabledControlAlpha ($DisabledControlAlpha) so backdrop shows through (white=$whiteSample, black=$blackSample, delta=$actualDelta, expected>=$expectedAlphaDelta-0.15f)",
            actualDelta >= expectedAlphaDelta - 0.15f,
        )

        val enabledActivePixels = compose.onNodeWithTag("t04_neu_filled_enabled_active").captureToImage().toPixelMap()
        val disabledActivePixels = compose.onNodeWithTag("t04_neu_filled_disabled_active").captureToImage().toPixelMap()
        val activeCenterDiff = kotlin.math.abs(enabledActivePixels[sampleX, sampleY].red - disabledActivePixels[sampleX, sampleY].red) +
            kotlin.math.abs(enabledActivePixels[sampleX, sampleY].green - disabledActivePixels[sampleX, sampleY].green) +
            kotlin.math.abs(enabledActivePixels[sampleX, sampleY].blue - disabledActivePixels[sampleX, sampleY].blue)
        assertTrue(
            "T04: Disabled active MioFilledIconButton must visibly dim vs enabled active button (enabled=${enabledActivePixels[sampleX, sampleY]}, disabled=${disabledActivePixels[sampleX, sampleY]})",
            activeCenterDiff > 0.15f,
        )
    }

    private fun wcagContrastRatio(a: Color, b: Color): Double {
        val la = a.luminance().toDouble()
        val lb = b.luminance().toDouble()
        return (maxOf(la, lb) + 0.05) / (minOf(la, lb) + 0.05)
    }

    private fun isSolidBlack(c: Color): Boolean =
        c.alpha > 0.95f && c.red < 0.05f && c.green < 0.05f && c.blue < 0.05f

    private fun isSolidWhite(c: Color): Boolean =
        c.alpha > 0.95f && c.red > 0.95f && c.green > 0.95f && c.blue > 0.95f
}
