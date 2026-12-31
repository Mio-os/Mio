package com.mine.mio.core.designsystem.theme.style

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.shape.CornerBasedShape
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.component.EntityCard
import com.mine.mio.core.designsystem.component.ModelCard
import com.mine.mio.core.designsystem.theme.ColorPolicy
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.ProvideMioStyleHost
import com.mine.mio.core.designsystem.theme.mioBaselines
import com.mine.mio.core.model.ColorMode
import com.mine.mio.core.model.EffectSettings
import com.mine.mio.core.model.ModelInfo
import com.mine.mio.core.model.StyleTuningValue
import com.mine.mio.core.model.ThemeSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Wave 2 契约回归与负向守卫（T3 / T5 / T6 / T8 designsystem 侧）。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class Wave2ContractAndAutonomyTest {

    private val bootstrap = DesignSystemFakeBootstrapRule()
    private val compose = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(bootstrap).around(compose)

    @Test
    fun t5_mioControlRendererHasZeroNonUnitQueryHooks() {
        val nonUnitMethods = MioControlRenderer::class.java.declaredMethods
            .filterNot { it.isSynthetic || it.name.endsWith("\$default") }
            .filter { it.returnType != Void.TYPE }
            .map { "${it.name}:${it.returnType.simpleName}" }
        assertTrue(
            "MioControlRenderer must declare ZERO non-Unit style query hooks, found: $nonUnitMethods",
            nonUnitMethods.isEmpty(),
        )
    }

    @Test
    fun d2_dimensObjectPhysicallyDeleted() {
        assertThrows(ClassNotFoundException::class.java) {
            Class.forName("com.mine.mio.core.designsystem.theme.Dimens")
        }
    }

    @Test
    fun d3_preferenceSuspensionsPhysicallyDeleted() {
        val stillPresent = runCatching {
            Class.forName("com.mine.mio.core.designsystem.theme.style.PreferenceSuspensions")
        }.isSuccess
        assertTrue(
            "PreferenceSuspensions.kt must be physically deleted",
            !stillPresent,
        )
    }

    @Test
    fun t3_stylePackValidatorRejectsOutOfBoundsAndNonFiniteBaselinesFailClosed() {
        val base = DesignSystemTestFixtures.fakeClassicPack
        val badBaselines = listOf(
            "touch_lt_44" to DesignSystemTestFixtures.fakeBaselines(touchTargetMin = 43.dp),
            "dialog_lt_240" to DesignSystemTestFixtures.fakeBaselines(dialogMinWidth = 239.dp),
            "viewport_lt_4" to DesignSystemTestFixtures.fakeBaselines(viewportEdgeGap = 3.dp),
            "anchor_neg" to DesignSystemTestFixtures.fakeBaselines(anchorGap = (-1).dp),
            "page_side_neg" to DesignSystemTestFixtures.fakeBaselines(pageSideInset = (-1).dp),
            "page_bottom_neg" to DesignSystemTestFixtures.fakeBaselines(pageBottomInset = (-1).dp),
            "fab_neg" to DesignSystemTestFixtures.fakeBaselines(fabClearance = (-1).dp),
            "bottom_nav_neg" to DesignSystemTestFixtures.fakeBaselines(bottomNavClearance = (-1).dp),
            "segment_tab_neg" to DesignSystemTestFixtures.fakeBaselines(segmentTabClearance = (-1).dp),
            "avatar_lt_24" to DesignSystemTestFixtures.fakeBaselines(avatarSize = 23.dp),
            "avatar_compact_lt_16" to DesignSystemTestFixtures.fakeBaselines(avatarCompactSize = 15.dp),
            "nan_touch" to DesignSystemTestFixtures.fakeBaselines(touchTargetMin = Float.NaN.dp),
            "inf_anchor" to DesignSystemTestFixtures.fakeBaselines(anchorGap = Float.POSITIVE_INFINITY.dp),
        )
        for ((suffix, invalid) in badBaselines) {
            val badPack = base.copy(
                id = "t3_bad_$suffix",
                tokens = base.tokens.copy(baselines = invalid),
            )
            assertThrows(
                "Expected StylePackValidationException for invalid baseline '$suffix'",
                StylePackValidationException::class.java,
            ) {
                StylePackRegistry.register(badPack)
            }
        }
    }

    @Test
    fun t3_stylePackValidatorRejectsPageInsetMismatchBetweenBaselinesAndSpacing() {
        val base = DesignSystemTestFixtures.fakeClassicPack
        val sideMismatch = base.copy(
            id = "t3_mismatch_side_inset",
            tokens = base.tokens.copy(
                baselines = base.tokens.baselines.copy(pageSideInset = 24.dp),
                spacing = base.tokens.spacing.copy(pageSideInset = 16.dp),
            ),
        )
        val sideEx = assertThrows(StylePackValidationException::class.java) {
            StylePackRegistry.register(sideMismatch)
        }
        assertTrue(
            "Expected pageSideInset mismatch message, got: ${sideEx.message}",
            sideEx.message.orEmpty().contains("pageSideInset"),
        )

        val bottomMismatch = base.copy(
            id = "t3_mismatch_bottom_inset",
            tokens = base.tokens.copy(
                baselines = base.tokens.baselines.copy(pageBottomInset = 12.dp),
                spacing = base.tokens.spacing.copy(pageBottomInset = 8.dp),
            ),
        )
        val bottomEx = assertThrows(StylePackValidationException::class.java) {
            StylePackRegistry.register(bottomMismatch)
        }
        assertTrue(
            "Expected pageBottomInset mismatch message, got: ${bottomEx.message}",
            bottomEx.message.orEmpty().contains("pageBottomInset"),
        )
    }

    @Test
    fun t6_lockedColorPolicyRejectsInkPackCapabilityFailClosed() {
        val base = DesignSystemTestFixtures.fakeClassicPack
        val fixedInput = DesignSystemTestFixtures.fakeBaseColorInput(isDark = false)
        val fixedDarkInput = DesignSystemTestFixtures.fakeBaseColorInput(isDark = true)
        val illegalPack = base.copy(
            id = "t6_locked_with_inkpack",
            colorPolicy = ColorPolicy.Locked,
            capabilities = setOf(StyleCapability.InkPack),
            resolveColors = { input, _ ->
                val chosen = if (input.isDark) fixedDarkInput else fixedInput
                base.resolveColors(chosen, emptyMap())
            },
        )
        val ex = assertThrows(StylePackValidationException::class.java) {
            StylePackRegistry.register(illegalPack)
        }
        assertTrue(
            "Error must mention Locked / InkPack conflict, got: ${ex.message}",
            ex.message.orEmpty().contains("InkPack"),
        )
    }

    @Test
    fun t5_baselinesSurfaceSemanticsFieldColorsAndGroupedItemShapeFollowActivePack() {
        val customBaselines = DesignSystemTestFixtures.fakeBaselines(
            touchTargetMin = 48.dp,
            dialogMinWidth = 310.dp,
            anchorGap = 14.dp,
            viewportEdgeGap = 20.dp,
            bottomNavClearance = 92.dp,
            avatarSize = 52.dp,
            avatarCompactSize = 36.dp,
        )
        val customSelectedFg = Color(0xFFAA1188)
        val customFieldBg = Color(0xFF223344)
        val customFieldBorder = Color(0xFF556677)
        val customFieldFocused = Color(0xFF11AA22)
        val customFieldReadOnly = Color(0xFF8899AA)

        val touchstone = DesignSystemTestFixtures.fakeClassicPack.copy(
            id = "t5_touchstone_pack",
            tokens = DesignSystemTestFixtures.fakeTokens(
                shapes = DesignSystemTestFixtures.fakeShapes(
                    groupOuterCorner = 24.dp,
                    groupInnerCorner = 4.dp,
                    groupPressedCorner = 8.dp,
                ),
                baselines = customBaselines,
            ),
            surfaceCompiler = { _, _, _, _ ->
                val pack = DesignSystemTestFixtures.fakeFlatSurfacePack()
                CompiledSurfacePack(
                    glassAllowedSlots = pack,
                    opaqueFallbackSlots = pack,
                    semantics = DesignSystemTestFixtures.fakeSemantics().copy(
                        selectedCardContentColor = ColorSpec.Absolute(0xFFAA1188),
                        fieldContainerColor = ColorSpec.Absolute(0xFF223344),
                        fieldBorderColor = ColorSpec.Absolute(0xFF556677),
                        fieldFocusedBorderColor = ColorSpec.Absolute(0xFF11AA22),
                        fieldReadOnlyBorderColor = ColorSpec.Absolute(0xFF8899AA),
                    ),
                )
            },
        )
        StylePackRegistry.register(touchstone)
        try {
            var activeId by mutableStateOf(DesignSystemTestFixtures.PRIMARY_PACK_ID)
            var observedBaselines: StyleBaselines? = null
            var observedSelectedFg: Color? = null
            var observedFieldContainer: Color? = null
            var observedFieldBorder: Color? = null
            var observedFieldFocused: Color? = null
            var observedFieldReadOnly: Color? = null

            compose.setContent {
                ProvideMioStyleHost(
                    themeSettings = ThemeSettings(colorMode = ColorMode.Light),
                    effectSettings = EffectSettings(styleKitId = activeId),
                    isDark = false,
                ) {
                    observedBaselines = MaterialTheme.mioBaselines
                    val engine = LocalSurfaceEngine.current
                    observedSelectedFg = engine.selectedCardContentColor()
                    observedFieldContainer = engine.fieldContainerColor()
                    observedFieldBorder = engine.fieldBorderColor()
                    observedFieldFocused = engine.fieldFocusedBorderColor()
                    observedFieldReadOnly = engine.fieldReadOnlyBorderColor()
                }
            }
            compose.waitForIdle()
            assertEquals(DesignSystemTestFixtures.fakeBaselines(), observedBaselines)

            compose.runOnIdle { activeId = touchstone.id }
            compose.waitForIdle()
            assertEquals(customBaselines, observedBaselines)
            assertEquals(customSelectedFg, observedSelectedFg)
            assertEquals(customFieldBg, observedFieldContainer)
            assertEquals(customFieldBorder, observedFieldBorder)
            assertEquals(customFieldFocused, observedFieldFocused)
            assertEquals(customFieldReadOnly, observedFieldReadOnly)

            // Verify pure groupedItemShape for M3E-like pressed corner and 0dp sharp geometry
            val density = Density(1f)
            val probeSize = Size(100f, 100f)
            val pressedShape = touchstone.shapes.groupedItemShape(
                grouped = true,
                isFirst = true,
                isLast = false,
                isPressed = true,
            ) as CornerBasedShape
            assertEquals(8f, pressedShape.topStart.toPx(probeSize, density), 0.01f)
            assertEquals(8f, pressedShape.bottomEnd.toPx(probeSize, density), 0.01f)

            val restFirst = touchstone.shapes.groupedItemShape(
                grouped = true,
                isFirst = true,
                isLast = false,
                isPressed = false,
            ) as CornerBasedShape
            assertEquals(24f, restFirst.topStart.toPx(probeSize, density), 0.01f)
            assertEquals(4f, restFirst.bottomEnd.toPx(probeSize, density), 0.01f)

            val sharpShapes = DesignSystemTestFixtures.fakeShapes(
                xsCorner = 0.dp,
                smallCorner = 0.dp,
                mediumCorner = 0.dp,
                largeCorner = 0.dp,
                groupOuterCorner = 0.dp,
                groupInnerCorner = 0.dp,
                bubbleTailCorner = 0.dp,
                groupPressedCorner = 8.dp,
            )
            assertEquals(
                RectangleShape,
                sharpShapes.groupedItemShape(grouped = true, isFirst = true, isLast = false, isPressed = true),
            )
        } finally {
            StylePackRegistry.unregister(touchstone.id)
        }
    }

    @Test
    fun t5_entityCardAndModelCardConsumeCustomSelectedSemanticsAndGroupedShapeInHost() {
        val customSelectedFg = Color(0xFFAA1188)
        val customBaselines = DesignSystemTestFixtures.fakeBaselines(
            touchTargetMin = 48.dp,
            dialogMinWidth = 310.dp,
            anchorGap = 14.dp,
            viewportEdgeGap = 20.dp,
            bottomNavClearance = 92.dp,
            avatarSize = 52.dp,
            avatarCompactSize = 36.dp,
        )
        val recordedSelectedShapes = mutableListOf<Shape>()
        val touchstone = DesignSystemTestFixtures.fakeClassicPack.copy(
            id = "t5_real_cards_pack",
            tokens = DesignSystemTestFixtures.fakeTokens(
                shapes = DesignSystemTestFixtures.fakeShapes(
                    groupOuterCorner = 24.dp,
                    groupInnerCorner = 4.dp,
                    groupPressedCorner = 8.dp,
                ),
                baselines = customBaselines,
            ),
            surfaceCompiler = { _, _, _, _ ->
                val basePack = DesignSystemTestFixtures.fakeFlatSurfacePack()
                val spied = SurfaceSpecPack(
                    SurfaceSlot.entries.associateWith { slot ->
                        val spec = basePack[slot]
                        if (slot == SurfaceSlot.CardSelected) {
                            spec.copy(customModifier = { shape -> recordedSelectedShapes += shape; this })
                        } else {
                            spec
                        }
                    },
                )
                CompiledSurfacePack(
                    glassAllowedSlots = spied,
                    opaqueFallbackSlots = spied,
                    semantics = DesignSystemTestFixtures.fakeSemantics().copy(
                        selectedCardContentColor = ColorSpec.Absolute(0xFFAA1188),
                    ),
                )
            },
        )
        StylePackRegistry.register(touchstone)
        try {
            var entityClicks = 0
            var modelClicks = 0
            var modelCardTrailingContentColor: Color? = null
            var observedBaselines: StyleBaselines? = null
            compose.setContent {
                ProvideMioStyleHost(
                    themeSettings = ThemeSettings(colorMode = ColorMode.Light),
                    effectSettings = EffectSettings(styleKitId = touchstone.id),
                    isDark = false,
                ) {
                    observedBaselines = MaterialTheme.mioBaselines
                    Column {
                        EntityCard(
                            title = "选中实体卡片",
                            selected = true,
                            grouped = true,
                            isFirst = true,
                            isLast = false,
                            onClick = { entityClicks += 1 },
                            modifier = Modifier.testTag("t5_entity_card"),
                        )
                        ModelCard(
                            model = ModelInfo(
                                id = "m-t5",
                                wireId = "gpt-5",
                                name = "选中模型卡片",
                                providerId = "p-t5",
                                providerName = "OpenAI",
                            ),
                            selected = true,
                            isFirst = false,
                            isLast = true,
                            onClick = { modelClicks += 1 },
                            trailing = {
                                modelCardTrailingContentColor = LocalContentColor.current
                            },
                            modifier = Modifier.testTag("t5_model_card"),
                        )
                    }
                }
            }
            compose.waitForIdle()

            assertEquals(customBaselines, observedBaselines)
            assertEquals(
                "ModelCard(selected = true) must provide custom selectedCardContentColor via LocalContentColor",
                customSelectedFg,
                modelCardTrailingContentColor,
            )
            compose.onNodeWithText("选中实体卡片").assertIsDisplayed()
            compose.onNodeWithText("选中模型卡片").assertIsDisplayed()
            compose.onNodeWithTag("t5_entity_card").performClick()
            compose.onNodeWithTag("t5_model_card").performClick()
            assertEquals(1, entityClicks)
            assertEquals(1, modelClicks)

            val density = Density(1f)
            val probeSize = Size(200f, 80f)
            val cornerShapes = recordedSelectedShapes.filterIsInstance<CornerBasedShape>()
            assertTrue(
                "EntityCard(first) must paint CardSelected with topStart=24dp, bottomEnd=4dp, got $cornerShapes",
                cornerShapes.any { s ->
                    s.topStart.toPx(probeSize, density) == 24f && s.bottomEnd.toPx(probeSize, density) == 4f
                },
            )
            assertTrue(
                "ModelCard(last) must paint CardSelected with topStart=4dp, bottomEnd=24dp, got $cornerShapes",
                cornerShapes.any { s ->
                    s.topStart.toPx(probeSize, density) == 4f && s.bottomEnd.toPx(probeSize, density) == 24f
                },
            )
        } finally {
            StylePackRegistry.unregister(touchstone.id)
        }
    }

    @Test
    fun t8_resolveStyleBoolSettingReturnsFalseForUndeclaredAndHostileInjectedKeys() {
        val docFlowPack = DesignSystemTestFixtures.fakeClassicPack.copy(
            id = "t8_docflow_pack",
            tuningSchema = StyleTuningSchema.Empty,
        )
        val hostileTuning = mapOf(
            StyleSettingKeys.SHOW_MESSAGE_BUBBLE to StyleTuningValue.BoolVal(true),
            StyleSettingKeys.AVATAR_SURGE to StyleTuningValue.BoolVal(true),
            StyleSettingKeys.SCROLL_BOUNCE to StyleTuningValue.BoolVal(true),
            "__proto__" to StyleTuningValue.BoolVal(true),
        )
        assertFalse(resolveStyleBoolSetting(docFlowPack, hostileTuning, StyleSettingKeys.SHOW_MESSAGE_BUBBLE))
        assertFalse(resolveStyleBoolSetting(docFlowPack, hostileTuning, StyleSettingKeys.AVATAR_SURGE))
        assertFalse(resolveStyleBoolSetting(docFlowPack, hostileTuning, StyleSettingKeys.SCROLL_BOUNCE))
        assertTrue(docFlowPack.tuningSchema.sanitize(hostileTuning).isEmpty())

        val fullPack = DesignSystemTestFixtures.fakeFloatingPack
        assertTrue(resolveStyleBoolSetting(fullPack, emptyMap(), StyleSettingKeys.SHOW_MESSAGE_BUBBLE))
        assertFalse(
            resolveStyleBoolSetting(
                fullPack,
                mapOf(StyleSettingKeys.SHOW_MESSAGE_BUBBLE to StyleTuningValue.BoolVal(false)),
                StyleSettingKeys.SHOW_MESSAGE_BUBBLE,
            ),
        )
    }
}
