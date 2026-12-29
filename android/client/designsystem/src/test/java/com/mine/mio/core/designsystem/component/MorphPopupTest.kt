package com.mine.mio.core.designsystem.component

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.motion.LocalReducedMotion
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.style.ColorSpec
import com.mine.mio.core.designsystem.theme.style.CompiledSurfacePack
import com.mine.mio.core.designsystem.theme.style.DesignSystemFakeBootstrapRule
import com.mine.mio.core.designsystem.theme.style.DesignSystemTestFixtures
import com.mine.mio.core.designsystem.theme.style.FillSpec
import com.mine.mio.core.designsystem.theme.style.MotionParadigm
import com.mine.mio.core.designsystem.theme.style.PressFeedback
import com.mine.mio.core.designsystem.theme.style.StyleMotionTokens
import com.mine.mio.core.designsystem.theme.style.StylePack
import com.mine.mio.core.designsystem.theme.style.StyleShapeTokens
import com.mine.mio.core.designsystem.theme.style.SurfaceSlot
import com.mine.mio.core.designsystem.theme.style.SurfaceSpec
import com.mine.mio.core.designsystem.theme.style.SurfaceSpecPack
import kotlin.math.ceil
import kotlin.math.floor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.rules.RuleChain
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

// MorphPopup 同窗浮层生命周期测试：进入后台（路由切换）时立刻从页面级 MorphOverlayHost 卸载，不留残影。
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class MorphPopupTest {

    private val bootstrap = DesignSystemFakeBootstrapRule()
    private val compose = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(bootstrap).around(compose)

    @Test
    fun `离开前台时立刻卸载浮层且不再停留收缩`() {
        var foreground by mutableStateOf(true)
        var expanded by mutableStateOf(true)
        var dismissCount = 0

        compose.setContent {
            MioTheme {
                CompositionLocalProvider(LocalNavForeground provides foreground) {
                    MorphOverlayHost(Modifier.fillMaxSize()) {
                        MorphPopup(
                            expanded = expanded,
                            onDismiss = {
                                dismissCount += 1
                                expanded = false
                            },
                            anchor = { Box(Modifier.size(40.dp)) },
                        ) {
                            Text("自动化")
                        }
                    }
                }
            }
        }
        compose.waitForIdle()
        assertTrue(
            "前台展开时菜单项应已挂到 MorphOverlayHost",
            compose.onAllNodesWithText("自动化").fetchSemanticsNodes().isNotEmpty(),
        )

        // 模拟点击「自动化」：同帧关闭菜单并切离前台（push 新路由）
        compose.runOnIdle {
            expanded = false
            foreground = false
        }
        compose.waitForIdle()
        assertTrue(
            "切离前台后浮层应立刻卸载，不得残留",
            compose.onAllNodesWithText("自动化").fetchSemanticsNodes().isEmpty(),
        )
        assertEquals(0, dismissCount)
    }

    @Test
    fun `弹窗展开态下页面切离前台会自动回调 onDismiss 并卸载`() {
        var foreground by mutableStateOf(true)
        var expanded by mutableStateOf(true)
        var dismissCount = 0

        compose.setContent {
            MioTheme {
                CompositionLocalProvider(LocalNavForeground provides foreground) {
                    MorphOverlayHost(Modifier.fillMaxSize()) {
                        MorphPopup(
                            expanded = expanded,
                            onDismiss = {
                                dismissCount += 1
                                expanded = false
                            },
                            anchor = { Box(Modifier.size(40.dp)) },
                        ) {
                            Text("后台任务")
                        }
                    }
                }
            }
        }
        compose.waitForIdle()
        assertTrue(compose.onAllNodesWithText("后台任务").fetchSemanticsNodes().isNotEmpty())

        compose.runOnIdle { foreground = false }
        compose.waitForIdle()
        assertTrue(compose.onAllNodesWithText("后台任务").fetchSemanticsNodes().isEmpty())
        assertEquals(1, dismissCount)
    }

    @Test
    fun `禁用 intrinsicWidth 且开启尺寸动画时可在同一浮层内切到含 LazyColumn 的宽面板`() {
        var page by mutableStateOf("main")

        compose.setContent {
            MioTheme {
                CompositionLocalProvider(LocalNavForeground provides true) {
                    MorphOverlayHost(Modifier.fillMaxSize()) {
                        MorphPopup(
                            expanded = true,
                            onDismiss = {},
                            maxWidth = 344.dp,
                            intrinsicWidth = false,
                            animateSizeChanges = true,
                            anchor = { Box(Modifier.size(40.dp)) },
                        ) {
                            if (page == "main") {
                                Box(Modifier.width(220.dp)) { Text("工作目录") }
                            } else {
                                LazyColumn(Modifier.width(328.dp).height(180.dp)) {
                                    items(listOf("demo-app", "notes")) { name -> Text(name) }
                                }
                            }
                        }
                    }
                }
            }
        }
        compose.waitForIdle()
        assertTrue(compose.onAllNodesWithText("工作目录").fetchSemanticsNodes().isNotEmpty())

        compose.runOnIdle { page = "directory" }
        compose.waitForIdle()
        assertTrue(compose.onAllNodesWithText("demo-app").fetchSemanticsNodes().isNotEmpty())
        assertTrue(compose.onAllNodesWithText("notes").fetchSemanticsNodes().isNotEmpty())
    }

    private fun buildSharpZeroShadowPack(): StylePack {
        val sharpShapes = DesignSystemTestFixtures.fakeShapes(
            xsCorner = 0.dp,
            smallCorner = 0.dp,
            mediumCorner = 0.dp,
            largeCorner = 0.dp,
            groupOuterCorner = 0.dp,
            groupInnerCorner = 0.dp,
            bubbleTailCorner = 0.dp,
        )
        return DesignSystemTestFixtures.fakeFloatingPack.copy(
            id = "test_sharp_zero_shadow_pack",
            tokens = DesignSystemTestFixtures.fakeFloatingPack.tokens.copy(shapes = sharpShapes),
            surfaceCompiler = { _, _, _, _ ->
                val flatWhite = SurfaceSpec(
                    fill = FillSpec.Solid(ColorSpec.Absolute(0xFFFFFFFF)),
                    elevationDp = 0f,
                    outerShadows = emptyList(),
                    innerShadows = emptyList(),
                    stroke = null,
                )
                val slots = SurfaceSpecPack(SurfaceSlot.entries.associateWith { flatWhite })
                CompiledSurfacePack(
                    glassAllowedSlots = slots,
                    opaqueFallbackSlots = slots,
                    semantics = DesignSystemTestFixtures.fakeSemantics(supportsGlass = false),
                )
            },
        )
    }

    private fun buildElevatedRoundedPack(): StylePack =
        DesignSystemTestFixtures.fakeFloatingPack.copy(
            id = "test_elevated_rounded_pack",
            surfaceCompiler = { _, _, _, _ ->
                val elevatedWhite = SurfaceSpec(
                    fill = FillSpec.Solid(ColorSpec.Absolute(0xFFFFFFFF)),
                    elevationDp = 8f,
                    outerShadows = emptyList(),
                    innerShadows = emptyList(),
                    stroke = null,
                )
                val slots = SurfaceSpecPack(SurfaceSlot.entries.associateWith { elevatedWhite })
                CompiledSurfacePack(
                    glassAllowedSlots = slots,
                    opaqueFallbackSlots = slots,
                    semantics = DesignSystemTestFixtures.fakeSemantics(supportsGlass = false),
                )
            },
        )

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun `零阴影 0dp 锐角包下 MorphPopup 零外阴影且四角严格直角裁切，有高程圆角对照组检出阴影与圆角`() {
        var useSharpZeroShadow by mutableStateOf(true)
        val sharpPack = buildSharpZeroShadowPack()
        val elevatedPack = buildElevatedRoundedPack()

        compose.setContent {
            CompositionLocalProvider(
                LocalDensity provides Density(1f),
                LocalNavForeground provides true,
            ) {
                MioTheme(styleKit = if (useSharpZeroShadow) sharpPack else elevatedPack, darkTheme = false) {
                    MorphOverlayHost(
                        modifier = Modifier
                            .size(300.dp, 300.dp)
                            .background(Color.White)
                            .testTag("popup_stage"),
                    ) {
                        Box(Modifier.fillMaxSize()) {
                            MorphPopup(
                                expanded = true,
                                onDismiss = {},
                                modifier = Modifier.offset(40.dp, 20.dp),
                                anchor = { Box(Modifier.size(40.dp, 32.dp).background(Color.White)) },
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(160.dp, 80.dp)
                                        .background(Color.Blue)
                                        .testTag("popup_menu_body"),
                                )
                            }
                        }
                    }
                }
            }
        }
        compose.waitForIdle()

        fun sampleStage(): Pair<Int, Int> {
            val stageBounds = compose.onNodeWithTag("popup_stage").fetchSemanticsNode().boundsInRoot
            val menuBounds = compose.onNodeWithTag("popup_menu_body", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
            val left = ceil(menuBounds.left - stageBounds.left).toInt()
            val top = ceil(menuBounds.top - stageBounds.top).toInt()
            val right = floor(menuBounds.right - stageBounds.left).toInt()
            val bottom = floor(menuBounds.bottom - stageBounds.top).toInt()
            val pixels = compose.onNodeWithTag("popup_stage").captureToImage().toPixelMap()

            val cornerCoords = listOf(
                left + 1 to top + 1,
                right - 2 to top + 1,
                left + 1 to bottom - 2,
                right - 2 to bottom - 2,
            )
            val blueCorners = cornerCoords.count { (x, y) ->
                val c = pixels[x, y]
                c.blue > 0.9f && c.red < 0.1f && c.green < 0.1f
            }

            var outerShadowPixels = 0
            for (y in (bottom + 2)..minOf(bottom + 10, pixels.height - 1)) {
                for (x in (left + 8)..(right - 8)) {
                    val c = pixels[x, y]
                    if (c.red < 0.99f || c.green < 0.99f || c.blue < 0.99f) {
                        outerShadowPixels += 1
                    }
                }
            }
            return blueCorners to outerShadowPixels
        }

        // 1) 0dp 零阴影锐角包：四角全部直角着色（4/4），底部外侧零软阴影像素（0）
        val (sharpCorners, sharpShadowPixels) = sampleStage()
        assertEquals("0dp sharp pack must keep all 4 corners strictly square (no rounded clip)", 4, sharpCorners)
        assertEquals("Zero-shadow pack must paint 0 outer shadow pixels below MorphPopup", 0, sharpShadowPixels)

        // 2) 对照组（elevation=8dp + 圆角）：证明像素探针能真实检出软阴影与圆角裁切（防 RF4 假绿）
        compose.runOnIdle { useSharpZeroShadow = false }
        compose.waitForIdle()
        val (roundedCorners, elevatedShadowPixels) = sampleStage()
        assertEquals("Elevated rounded control pack must clip rounded corners (0/4 sharp blue corners)", 0, roundedCorners)
        assertTrue(
            "Elevated rounded control pack must paint detectable outer soft shadow pixels, got $elevatedShadowPixels",
            elevatedShadowPixels > 100,
        )
    }

    @Test
    fun `Instant 与 LocalReducedMotion 立即收起浮层，Smooth 对照组保持收起动画`() {
        val instantPack = DesignSystemTestFixtures.fakeFloatingPack.copy(
            id = "test_instant_popup_pack",
            tokens = DesignSystemTestFixtures.fakeFloatingPack.tokens.copy(
                motion = DesignSystemTestFixtures.fakeMotion(
                    paradigm = MotionParadigm.Instant,
                    pressFeedback = PressFeedback.None,
                    colorTransitionMs = 0,
                ),
            ),
        )
        var useInstant by mutableStateOf(true)
        var reducedMotion by mutableStateOf(false)
        var expanded by mutableStateOf(true)

        compose.mainClock.autoAdvance = false
        try {
            compose.setContent {
                MioTheme(styleKit = if (useInstant) instantPack else DesignSystemTestFixtures.fakeFloatingPack) {
                    CompositionLocalProvider(
                        LocalNavForeground provides true,
                        LocalReducedMotion provides reducedMotion,
                    ) {
                        MorphOverlayHost(Modifier.size(300.dp, 300.dp)) {
                            MorphPopup(
                                expanded = expanded,
                                onDismiss = { expanded = false },
                                anchor = { Box(Modifier.size(40.dp)) },
                            ) {
                                Text("瞬间菜单")
                            }
                        }
                    }
                }
            }
            fun step(frames: Int = 2) {
                repeat(frames) {
                    compose.runOnUiThread { Snapshot.sendApplyNotifications() }
                    compose.mainClock.advanceTimeByFrame()
                    compose.waitForIdle()
                }
            }
            step(3)
            assertTrue(compose.onAllNodesWithText("瞬间菜单").fetchSemanticsNodes().isNotEmpty())

            // A) MotionParadigm.Instant：关闭后 2 帧内直接卸载
            compose.runOnIdle { expanded = false }
            step(2)
            assertTrue("Instant 模式下关闭浮层应立即卸载", compose.onAllNodesWithText("瞬间菜单").fetchSemanticsNodes().isEmpty())

            // B) Smooth + LocalReducedMotion=true：展开后关闭同样 2 帧内直接卸载
            compose.runOnIdle {
                useInstant = false
                reducedMotion = true
                expanded = true
            }
            step(3)
            assertTrue(compose.onAllNodesWithText("瞬间菜单").fetchSemanticsNodes().isNotEmpty())
            compose.runOnIdle { expanded = false }
            step(2)
            assertTrue("LocalReducedMotion=true 下关闭浮层应立即卸载", compose.onAllNodesWithText("瞬间菜单").fetchSemanticsNodes().isEmpty())

            // C) 对照组 Smooth + reducedMotion=false：关闭后 2 帧仍在收起动画中（尚未卸载）
            compose.runOnIdle {
                reducedMotion = false
                expanded = true
            }
            step(3)
            compose.runOnIdle { expanded = false }
            step(2)
            assertFalse("Smooth 对照组关闭后 2 帧应仍在收起动画中", compose.onAllNodesWithText("瞬间菜单").fetchSemanticsNodes().isEmpty())
        } finally {
            compose.mainClock.autoAdvance = true
        }
    }
}
