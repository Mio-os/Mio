package com.mine.mio.feature.chat.composer

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.component.HomeZoomAnchor
import com.mine.mio.core.designsystem.component.LocalHomeZoomAnchor
import com.mine.mio.core.designsystem.theme.ContextRingColors
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.contextRingColors
import com.mine.mio.core.designsystem.theme.style.ColorSpec
import com.mine.mio.core.designsystem.theme.style.CompiledSurfacePack
import com.mine.mio.core.designsystem.theme.style.CompiledSurfaceSemantics
import com.mine.mio.core.designsystem.theme.style.FillSpec
import com.mine.mio.core.designsystem.theme.style.MioChatStageRenderer
import com.mine.mio.core.designsystem.theme.style.StylePack
import com.mine.mio.core.designsystem.theme.style.SurfaceSlot
import com.mine.mio.core.designsystem.theme.style.SurfaceSpec
import com.mine.mio.core.designsystem.theme.style.SurfaceSpecPack
import com.mine.mio.core.designsystem.theme.style.packs.original.MioOriginalPack
import com.mine.mio.core.designsystem.theme.style.packs.original.OriginalChatStageRenderer
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.feature.chat.ChatStageTestHarness
import dev.chrisbanes.haze.HazeState
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.floor
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * T09–T11 端到端真入口测试：
 * 1. T09：像素级验证 `ComposerBar` + `OriginalChatStageRenderer` 的 1dp `BlendMode.Clear` 挖孔、
 *    上下文环（输入/输出段）与 `generating = true` 让位，以及 `BlockGraphicsLayerElement` 顺序；
 * 2. T10：单行/4行多行/附件增长与 `imeProgress`（0f/0.5f/1f）下前景视觉胶囊与挖孔环几何重合（误差 <= 1px）；
 * 3. T11：自定义 `ComposerChrome` 不消费 `LocalComposerSurfaceOverlay` 时安全降级且输入/点击保持可用。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w393dp-h840dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ComposerSurfaceOverlayTest {

    @get:Rule
    val compose = createComposeRule()

    @Before
    fun setUp() {
        ChatStageTestHarness.start()
    }

    @After
    fun tearDown() {
        ChatStageTestHarness.stop()
    }

    private fun solidWhiteComposerPack(
        id: String = "test_solid_white_composer",
        composerCustomModifier: (@Composable Modifier.(androidx.compose.ui.graphics.Shape) -> Modifier)? = null,
    ): StylePack = MioOriginalPack.copy(
        id = id,
        surfaceCompiler = { palette, isDark, tuning, allowGlass ->
            val base = MioOriginalPack.surfaceCompiler(palette, isDark, tuning, allowGlass)
            val specs = SurfaceSpecPack(
                SurfaceSlot.entries.associateWith { slot ->
                    if (slot == SurfaceSlot.Composer) {
                        SurfaceSpec(
                            fill = FillSpec.Solid(ColorSpec.Absolute(0xFFFFFFFF)),
                            customModifier = composerCustomModifier,
                        )
                    } else {
                        SurfaceSpec(fill = FillSpec.Solid(ColorSpec.Absolute(0xFFE0E0E0)))
                    }
                },
            )
            CompiledSurfacePack(specs, specs, base.semantics.copy(supportsGlass = false))
        },
    )

    private fun assertColorNear(label: String, expected: Color, actual: Color, tolerance: Float = 0.04f) {
        assertEquals("$label alpha (expected=$expected actual=$actual)", expected.alpha, actual.alpha, tolerance)
        assertEquals("$label red (expected=$expected actual=$actual)", expected.red, actual.red, tolerance)
        assertEquals("$label green (expected=$expected actual=$actual)", expected.green, actual.green, tolerance)
        assertEquals("$label blue (expected=$expected actual=$actual)", expected.blue, actual.blue, tolerance)
    }

    @Test
    fun t09_composerBarEndToEndCutoutContextRingAndGeneratingYield() {
        var generating by mutableStateOf(false)
        var capturedRingColors: ContextRingColors? = null
        lateinit var testDensity: Density

        compose.setContent {
            testDensity = LocalDensity.current
            MioTheme(styleKit = solidWhiteComposerPack(), darkTheme = false) {
                capturedRingColors = contextRingColors()
                Box(
                    modifier = Modifier
                        .width(393.dp)
                        .height(300.dp)
                        .background(Color.Magenta)
                        .testTag("composer_stage_root"),
                    contentAlignment = Alignment.BottomCenter,
                ) {
                    ComposerBar(
                        draft = "",
                        generating = generating,
                        bindings = ComposerBindings(
                            contextRing = ContextRingData(
                                inputTokens = 131_000,
                                outputTokens = 26_200,
                                windowTokens = 262_000,
                            ),
                        ),
                    )
                }
            }
        }
        compose.waitForIdle()
        // 推进超过 ContextRingAnimMs(700ms) 完成扫弧动画
        compose.mainClock.advanceTimeBy(800L)
        compose.waitForIdle()

        val ringColors = requireNotNull(capturedRingColors)
        val rootBounds = compose.onNodeWithTag("composer_stage_root").fetchSemanticsNode().boundsInRoot
        val surfaceNode = compose.onNodeWithTag("mio_chat_composer_surface", useUnmergedTree = true).fetchSemanticsNode()
        val surfaceBounds = surfaceNode.boundsInRoot

        // ⑤ 校验离屏合成层在 DrawWithCacheElement（surfaceCutoutOverlay）之前
        val surfaceMods = surfaceNode.layoutInfo.getModifierInfo().map { it.modifier.javaClass.simpleName }
        val offscreenIdx = surfaceMods.indexOfFirst { it == "BlockGraphicsLayerElement" }
        val overlayIdx = surfaceMods.indexOfLast { it == "DrawWithCacheElement" }
        assertTrue(
            "mio_chat_composer_surface must have BlockGraphicsLayerElement before DrawWithCacheElement ($surfaceMods)",
            offscreenIdx >= 0 && overlayIdx > offscreenIdx,
        )

        val ox = surfaceBounds.left - rootBounds.left
        val oy = surfaceBounds.top - rootBounds.top
        val gapPx = with(testDensity) { 1.dp.toPx() }
        val capsuleW = with(testDensity) { ComposerDimens.pillWidth.toPx() }
        val capsuleH = with(testDensity) { ComposerDimens.buttonSize.toPx() }
        val bottomInsetPx = with(testDensity) { ComposerDimens.barMargin.toPx() }
        val capsuleLeft = (surfaceBounds.width - capsuleW) / 2f
        val capsuleTop = surfaceBounds.height - bottomInsetPx - capsuleH
        val ringLeft = capsuleLeft - gapPx
        val ringTop = capsuleTop - gapPx
        val ringW = capsuleW + gapPx * 2f
        val ringH = capsuleH + gapPx * 2f
        val radius = ringH / 2f
        val straight = ringW - ringH
        val totalPerimeter = straight * 2f + 2f * PI.toFloat() * radius

        // 采样坐标（2px 描边覆盖 [c-1, c+1]，向圆弧/底边内侧偏 0.5px 后取 floor 恒落在 100% 满覆盖像素内，零圆弧外缘 AA 漂移）
        val nineOClockX = floor(ox + ringLeft + 0.5f).toInt()
        val nineOClockY = floor(oy + ringTop + radius).toInt()
        val threeOClockX = floor(ox + ringLeft + ringW - 0.5f).toInt()
        val threeOClockY = nineOClockY
        val outputArcX = floor(ox + ringLeft + ringW / 2f - 0.05f * totalPerimeter).toInt()
        val outputArcY = floor(oy + ringTop + ringH - 0.5f).toInt()
        // 胶囊内上方（距胶囊顶 8dp，避开底部 8..12dp 把手线）
        val pillUpperCenterX = floor(ox + surfaceBounds.width / 2f).toInt()
        val pillUpperCenterY = floor(oy + capsuleTop + with(testDensity) { 8.dp.toPx() }).toInt()

        val idlePixels = compose.onNodeWithTag("composer_stage_root").captureToImage().toPixelMap()
        // ① 9 点位 1dp 缝透出 Color.Magenta
        assertColorNear("9 o'clock 1dp cutout gap must reveal Magenta backdrop", Color.Magenta, idlePixels[nineOClockX, nineOClockY])
        // ② 胶囊中心偏上保持白底（只挖 1dp 缝、不挖实心）
        assertColorNear("Upper capsule center must keep white bubble surface", Color.White, idlePixels[pillUpperCenterX, pillUpperCenterY])
        // ③ 3 点位输入段 [0, 0.5] 与底边输出段 [0.5, 0.6]
        assertColorNear("3 o'clock input segment [0, 0.5] must paint ringColors.input", ringColors.input, idlePixels[threeOClockX, threeOClockY])
        assertColorNear("Output segment [0.5, 0.6] must paint ringColors.output", ringColors.output, idlePixels[outputArcX, outputArcY])

        // ④ 切换 generating = true 后上下文环让位，3 点位与输出段退回透出的 Magenta，且 1dp 挖孔仍保留
        compose.runOnIdle { generating = true }
        compose.mainClock.advanceTimeBy(100L)
        compose.waitForIdle()

        val generatingPixels = compose.onNodeWithTag("composer_stage_root").captureToImage().toPixelMap()
        assertColorNear("generating=true 3 o'clock must yield context ring back to Magenta cutout", Color.Magenta, generatingPixels[threeOClockX, threeOClockY])
        assertColorNear("generating=true output segment must yield back to Magenta cutout", Color.Magenta, generatingPixels[outputArcX, outputArcY])
        assertColorNear("generating=true 9 o'clock 1dp cutout must stay open", Color.Magenta, generatingPixels[nineOClockX, nineOClockY])
        assertColorNear("generating=true upper capsule center must still keep white bubble surface", Color.White, generatingPixels[pillUpperCenterX, pillUpperCenterY])
    }

    @Test
    fun t10_multilineAndAttachmentsKeepPillAndRingGeometryAligned() {
        var draft by mutableStateOf("单行草稿")
        var attachments by mutableStateOf<List<ChatMessagePart>>(emptyList())
        var capturedRing: DecorPillRingGeometry? = null
        val homeAnchor = HomeZoomAnchor()
        lateinit var testDensity: Density

        val spyPack = solidWhiteComposerPack(
            id = "test_geometry_spy_composer",
            composerCustomModifier = {
                this.drawWithCache {
                    capturedRing = decorPillRingGeometry(bottomInset = ComposerDimens.barMargin)
                    onDrawWithContent { drawContent() }
                }
            },
        )

        compose.setContent {
            testDensity = LocalDensity.current
            CompositionLocalProvider(LocalHomeZoomAnchor provides homeAnchor) {
                MioTheme(styleKit = spyPack, darkTheme = false) {
                    Box(
                        modifier = Modifier
                            .width(393.dp)
                            .height(480.dp)
                            .background(Color.Magenta)
                            .testTag("t10_stage_root"),
                        contentAlignment = Alignment.BottomCenter,
                    ) {
                        ComposerBar(
                            draft = draft,
                            attachments = attachments,
                            bindings = ComposerBindings(onDraftChange = { draft = it }),
                        )
                    }
                }
            }
        }

        fun verifyAlignedAndReturnSurfaceHeight(stage: String): Float {
            compose.waitForIdle()
            val rootBounds = compose.onNodeWithTag("t10_stage_root").fetchSemanticsNode().boundsInRoot
            val pixels = compose.onNodeWithTag("t10_stage_root").captureToImage().toPixelMap()
            val surfaceRect = compose.onNodeWithTag("mio_chat_composer_surface", useUnmergedTree = true)
                .fetchSemanticsNode().boundsInRoot
            val pillNodeRect = compose.onNodeWithTag("mio_chat_decor_pill", useUnmergedTree = true)
                .fetchSemanticsNode().boundsInRoot
            val topTouchPx = with(testDensity) { 3.dp.toPx() }
            val bottomTouchPx = with(testDensity) { 12.dp.toPx() }
            val gapPx = with(testDensity) { 1.dp.toPx() }
            val visualFromNode = Rect(
                left = pillNodeRect.left,
                top = pillNodeRect.top + topTouchPx,
                right = pillNodeRect.right,
                bottom = pillNodeRect.bottom - bottomTouchPx,
            )
            val visualFromAnchor = homeAnchor.pillRect
            assertTrue("$stage: LocalHomeZoomAnchor.pillRect must be non-empty ($visualFromAnchor)", visualFromAnchor.width > 0f && visualFromAnchor.height > 0f)
            assertEquals("$stage: anchor vs node left", visualFromNode.left, visualFromAnchor.left, 1f)
            assertEquals("$stage: anchor vs node top", visualFromNode.top, visualFromAnchor.top, 1f)
            assertEquals("$stage: anchor vs node right", visualFromNode.right, visualFromAnchor.right, 1f)
            assertEquals("$stage: anchor vs node bottom", visualFromNode.bottom, visualFromAnchor.bottom, 1f)

            val ring = requireNotNull(capturedRing) { "$stage: decorPillRingGeometry must be captured" }
            val ringCenterX = surfaceRect.left + ring.left + ring.width / 2f
            val ringCenterY = surfaceRect.top + ring.top + ring.height / 2f
            assertTrue(
                "$stage: horizontal center drift > 1px (ringX=$ringCenterX anchorX=${visualFromAnchor.center.x} nodeX=${visualFromNode.center.x})",
                abs(ringCenterX - visualFromAnchor.center.x) <= 1f && abs(ringCenterX - visualFromNode.center.x) <= 1f,
            )
            assertTrue(
                "$stage: vertical center drift > 1px (ringY=$ringCenterY anchorY=${visualFromAnchor.center.y} nodeY=${visualFromNode.center.y})",
                abs(ringCenterY - visualFromAnchor.center.y) <= 1f && abs(ringCenterY - visualFromNode.center.y) <= 1f,
            )

            // 直接基于前景真实 visualFromAnchor 采样真实渲染的 1dp 挖孔与胶囊内白底，捕获 ComposerBar 侧高度缓存陈旧或 bottomInset 漂移
            val nineOClockX = floor(visualFromAnchor.left - rootBounds.left - gapPx + 0.5f).toInt()
            val threeOClockX = floor(visualFromAnchor.right - rootBounds.left + gapPx - 0.5f).toInt()
            val midY = floor(visualFromAnchor.center.y - rootBounds.top).toInt()
            val pillUpperX = floor(visualFromAnchor.center.x - rootBounds.left).toInt()
            val pillUpperY = floor(visualFromAnchor.top - rootBounds.top + with(testDensity) { 8.dp.toPx() }).toInt()
            assertColorNear("$stage: 9 o'clock 1dp cutout around visual pill must reveal Magenta", Color.Magenta, pixels[nineOClockX, midY])
            assertColorNear("$stage: 3 o'clock 1dp cutout around visual pill must reveal Magenta", Color.Magenta, pixels[threeOClockX, midY])
            assertColorNear("$stage: upper capsule center must keep solid White bubble surface", Color.White, pixels[pillUpperX, pillUpperY])
            return surfaceRect.height
        }

        val singleLineHeight = verifyAlignedAndReturnSurfaceHeight("single-line")

        compose.runOnIdle { draft = "第 1 行草稿\n第 2 行草稿\n第 3 行草稿\n第 4 行草稿" }
        val multiLineHeight = verifyAlignedAndReturnSurfaceHeight("4-line")
        assertTrue("4-line draft must grow surface height ($singleLineHeight -> $multiLineHeight)", multiLineHeight > singleLineHeight)

        compose.runOnIdle { attachments = listOf(ChatMessagePart.Document("file:///tmp/demo.txt", "demo.txt")) }
        val withAttachmentHeight = verifyAlignedAndReturnSurfaceHeight("with-attachment")
        assertTrue("Adding document attachment must grow surface height ($multiLineHeight -> $withAttachmentHeight)", withAttachmentHeight > multiLineHeight)
    }

    @Test
    fun t10_composerChromeImeProgressPreservesBottomInsetAlignment() {
        var imeProgress by mutableFloatStateOf(0f)
        var capturedRing: DecorPillRingGeometry? = null
        val homeAnchor = HomeZoomAnchor()
        lateinit var testDensity: Density

        val spyPack = solidWhiteComposerPack(
            id = "test_ime_progress_spy",
            composerCustomModifier = {
                this.drawWithCache {
                    capturedRing = decorPillRingGeometry(bottomInset = ComposerDimens.barMargin)
                    onDrawWithContent { drawContent() }
                }
            },
        )

        compose.setContent {
            testDensity = LocalDensity.current
            CompositionLocalProvider(LocalHomeZoomAnchor provides homeAnchor) {
                MioTheme(styleKit = spyPack, darkTheme = false) {
                    Box(
                        modifier = Modifier.width(393.dp).height(240.dp),
                        contentAlignment = Alignment.BottomCenter,
                    ) {
                        OriginalChatStageRenderer.ComposerChrome(
                            hazeState = null,
                            hasFocusedInput = true,
                            imeProgress = imeProgress,
                            attachmentsSlot = {},
                            inputSlot = { Box(Modifier.fillMaxWidth().height(48.dp)) },
                            bottomRowSlot = {
                                ComposerBottomRow(
                                    modelChip = {},
                                    onAttachTap = {},
                                    onPillDoubleClick = {},
                                    onPillVoiceStart = {},
                                    onPillVoiceEnd = {},
                                    messageAnimation = false,
                                    generating = false,
                                    awaitingFirstToken = false,
                                    attachmentMenu = {},
                                    onSendClick = {},
                                    onCancelGenerate = {},
                                    topInset = 3.dp,
                                    bottomInset = 12.dp,
                                )
                            },
                        )
                    }
                }
            }
        }

        val expectedBottomInsetPx = with(testDensity) { 12.dp.toPx() }
        val topTouchPx = with(testDensity) { 3.dp.toPx() }
        val surfaceBottoms = mutableMapOf<Float, Float>()

        for (progress in listOf(0f, 0.5f, 1f)) {
            compose.runOnIdle { imeProgress = progress }
            compose.waitForIdle()
            compose.onRoot().captureToImage()

            val surfaceRect = compose.onNodeWithTag("mio_chat_composer_surface", useUnmergedTree = true)
                .fetchSemanticsNode().boundsInRoot
            val pillNodeRect = compose.onNodeWithTag("mio_chat_decor_pill", useUnmergedTree = true)
                .fetchSemanticsNode().boundsInRoot
            val visualFromNode = Rect(
                left = pillNodeRect.left,
                top = pillNodeRect.top + topTouchPx,
                right = pillNodeRect.right,
                bottom = pillNodeRect.bottom - expectedBottomInsetPx,
            )
            val visualFromAnchor = homeAnchor.pillRect

            surfaceBottoms[progress] = surfaceRect.bottom
            assertEquals(
                "imeProgress=$progress: surfaceRect.bottom - anchor.bottom must stay 12dp",
                expectedBottomInsetPx,
                surfaceRect.bottom - visualFromAnchor.bottom,
                1f,
            )
            assertEquals(
                "imeProgress=$progress: surfaceRect.bottom - nodeVisual.bottom must stay 12dp",
                expectedBottomInsetPx,
                surfaceRect.bottom - visualFromNode.bottom,
                1f,
            )

            val ring = requireNotNull(capturedRing)
            val ringCenterX = surfaceRect.left + ring.left + ring.width / 2f
            val ringCenterY = surfaceRect.top + ring.top + ring.height / 2f
            assertTrue(
                "imeProgress=$progress: ring center must stay aligned with visualPillRect within 1px",
                abs(ringCenterX - visualFromAnchor.center.x) <= 1f &&
                    abs(ringCenterY - visualFromAnchor.center.y) <= 1f,
            )
        }

        assertTrue(
            "imeProgress 0f -> 1f must actually shift composer surface downward ($surfaceBottoms)",
            surfaceBottoms.getValue(1f) > surfaceBottoms.getValue(0f) + expectedBottomInsetPx * 0.8f,
        )
    }

    @Test
    fun t11_customComposerChromeIgnoringOverlayRendersAndStaysInteractive() {
        var draft by mutableStateOf("")
        val homeAnchor = HomeZoomAnchor()
        var capturedRingColors: ContextRingColors? = null
        lateinit var testDensity: Density

        val customPack = MioOriginalPack.copy(
            id = "test_custom_composer_no_overlay",
            label = "Custom Composer No Overlay",
            description = "Custom ComposerChrome intentionally ignores LocalComposerSurfaceOverlay",
            chatStageRenderer = object : MioChatStageRenderer by OriginalChatStageRenderer {
                @Composable
                override fun ComposerChrome(
                    hazeState: HazeState?,
                    hasFocusedInput: Boolean,
                    imeProgress: Float,
                    modifier: Modifier,
                    attachmentsSlot: @Composable () -> Unit,
                    inputSlot: @Composable () -> Unit,
                    bottomRowSlot: @Composable () -> Unit,
                ) {
                    Column(
                        modifier = modifier
                            .fillMaxWidth()
                            .background(Color.White)
                            .testTag("custom_composer_no_overlay"),
                    ) {
                        attachmentsSlot()
                        inputSlot()
                        bottomRowSlot()
                    }
                }
            },
        )

        compose.setContent {
            testDensity = LocalDensity.current
            CompositionLocalProvider(LocalHomeZoomAnchor provides homeAnchor) {
                MioTheme(styleKit = customPack, darkTheme = false) {
                    capturedRingColors = contextRingColors()
                    Box(
                        modifier = Modifier
                            .width(393.dp)
                            .height(300.dp)
                            .background(Color.Magenta)
                            .testTag("t11_stage_root"),
                        contentAlignment = Alignment.BottomCenter,
                    ) {
                        ComposerBar(
                            draft = draft,
                            bindings = ComposerBindings(
                                onDraftChange = { draft = it },
                                contextRing = ContextRingData(131_000, 26_200, 262_000),
                            ),
                        )
                    }
                }
            }
        }
        compose.waitForIdle()
        compose.mainClock.advanceTimeBy(800L)
        compose.waitForIdle()

        compose.onNodeWithTag("custom_composer_no_overlay").assertIsDisplayed()
        assertTrue(
            "Custom ComposerChrome ignoring overlay must NOT render mio_chat_composer_surface",
            compose.onAllNodesWithTag("mio_chat_composer_surface", useUnmergedTree = true).fetchSemanticsNodes().isEmpty(),
        )

        val ringColors = requireNotNull(capturedRingColors)
        assertNotEquals("Test backdrop must distinguish ringColors.input from White", Color.White, ringColors.input)
        val rootBounds = compose.onNodeWithTag("t11_stage_root").fetchSemanticsNode().boundsInRoot
        val visualPill = homeAnchor.pillRect
        assertTrue("LocalHomeZoomAnchor.pillRect must be non-empty ($visualPill)", visualPill.width > 0f && visualPill.height > 0f)
        val gapPx = with(testDensity) { 1.dp.toPx() }
        val nineOClockX = floor(visualPill.left - rootBounds.left - gapPx + 0.5f).toInt()
        val threeOClockX = floor(visualPill.right - rootBounds.left + gapPx - 0.5f).toInt()
        val midY = floor(visualPill.center.y - rootBounds.top).toInt()

        val pixels = compose.onNodeWithTag("t11_stage_root").captureToImage().toPixelMap()
        assertColorNear(
            "Custom Chrome 9 o'clock outside pill must stay solid White (zero BlendMode.Clear punch-through)",
            Color.White,
            pixels[nineOClockX, midY],
        )
        assertColorNear(
            "Custom Chrome 3 o'clock outside pill must stay solid White (zero BlendMode.Clear or contextRing draw)",
            Color.White,
            pixels[threeOClockX, midY],
        )

        compose.onNodeWithTag("mio_chat_input").assertIsDisplayed().performTextInput("custom chrome safe")
        compose.waitForIdle()
        assertEquals("custom chrome safe", draft)

        compose.onNodeWithTag("mio_chat_decor_pill").assertIsDisplayed().performClick()
        compose.waitForIdle()
    }
}
