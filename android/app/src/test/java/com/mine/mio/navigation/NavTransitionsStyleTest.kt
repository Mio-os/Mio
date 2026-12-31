package com.mine.mio.navigation

import com.mine.mio.AppTestStyleBootstrapApplication
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.navigation3.runtime.NavBackStack
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.runtime.entryProvider
import androidx.navigation3.runtime.rememberNavBackStack
import androidx.navigation3.ui.NavDisplay
import com.mine.mio.core.designsystem.component.HomeZoomAnchor
import com.mine.mio.core.designsystem.component.LocalHomeZoomAnchor
import com.mine.mio.core.designsystem.component.computeMorphPopupFrame
import com.mine.mio.core.designsystem.motion.LocalReducedMotion
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.style.ColorSpec
import com.mine.mio.core.designsystem.theme.style.CompiledSurfacePack
import com.mine.mio.core.designsystem.theme.style.CompiledSurfaceSemantics
import com.mine.mio.core.designsystem.theme.style.FillSpec
import com.mine.mio.core.designsystem.theme.style.LocalMioStyleKit
import com.mine.mio.core.designsystem.theme.style.MotionParadigm
import com.mine.mio.core.designsystem.theme.style.PressFeedback
import com.mine.mio.core.designsystem.theme.style.StyleMotionTokens
import com.mine.mio.core.designsystem.theme.style.StyleShapeTokens
import com.mine.mio.core.designsystem.theme.style.SurfaceSlot
import com.mine.mio.core.designsystem.theme.style.SurfaceSpec
import com.mine.mio.core.designsystem.theme.style.SurfaceSpecPack
import com.mine.mio.core.designsystem.theme.style.packs.original.MioOriginalPack
import com.mine.mio.feature.chat.navigation.ChatRoute
import com.mine.mio.feature.home.navigation.HomeRoute
import com.mine.mio.feature.provider.navigation.ProviderRoute
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = AppTestStyleBootstrapApplication::class)
class NavTransitionsStyleTest {

    @get:Rule
    val compose = createComposeRule()

    private val instantPack = MioOriginalPack.copy(
        id = "test_instant_nav_pack",
        tokens = MioOriginalPack.tokens.copy(
            motion = MioOriginalPack.tokens.motion.copy(
                paradigm = MotionParadigm.Instant,
                pressFeedback = PressFeedback.None,
                colorTransitionMs = 0,
            ),
        ),
    )

    @Test
    fun instantParadigmAndReducedMotionReturnStrictNoneForAllTransitions() {
        val instantMotion = MioOriginalPack.tokens.motion.copy(paradigm = MotionParadigm.Instant)
        val resolvedInstant = NavTransitions.resolve(instantMotion, reducedMotion = false)
        assertEquals(EnterTransition.None, resolvedInstant.push.targetContentEnter)
        assertEquals(ExitTransition.None, resolvedInstant.push.initialContentExit)
        assertEquals(EnterTransition.None, resolvedInstant.pop.targetContentEnter)
        assertEquals(ExitTransition.None, resolvedInstant.pop.initialContentExit)
        assertEquals(EnterTransition.None, resolvedInstant.fade.targetContentEnter)
        assertEquals(ExitTransition.None, resolvedInstant.fade.initialContentExit)

        val instantHomePush = NavTransitions.homePushFor(instantMotion, reducedMotion = false)
        val instantHomePop = NavTransitions.homePopFor(instantMotion, reducedMotion = false)
        assertEquals(EnterTransition.None, instantHomePush.targetContentEnter)
        assertEquals(ExitTransition.None, instantHomePush.initialContentExit)
        assertEquals(EnterTransition.None, instantHomePop.targetContentEnter)
        assertEquals(ExitTransition.None, instantHomePop.initialContentExit)

        val smoothMotion = MioOriginalPack.tokens.motion.copy(paradigm = MotionParadigm.Smooth)
        val reducedResolved = NavTransitions.resolve(smoothMotion, reducedMotion = true)
        assertEquals(EnterTransition.None, reducedResolved.push.targetContentEnter)
        assertEquals(ExitTransition.None, reducedResolved.push.initialContentExit)
        assertEquals(EnterTransition.None, reducedResolved.pop.targetContentEnter)
        assertEquals(ExitTransition.None, reducedResolved.pop.initialContentExit)

        val reducedHomePush = NavTransitions.homePushFor(smoothMotion, reducedMotion = true)
        val reducedHomePop = NavTransitions.homePopFor(smoothMotion, reducedMotion = true)
        assertEquals(EnterTransition.None, reducedHomePush.targetContentEnter)
        assertEquals(ExitTransition.None, reducedHomePush.initialContentExit)
        assertEquals(EnterTransition.None, reducedHomePop.targetContentEnter)
        assertEquals(ExitTransition.None, reducedHomePop.initialContentExit)
    }

    @Test
    fun smoothAndExpressiveParadigmsPreserveStandardAndZoomCarrierTransitions() {
        for (paradigm in listOf(MotionParadigm.Smooth, MotionParadigm.Expressive)) {
            val motion = MioOriginalPack.tokens.motion.copy(paradigm = paradigm)
            val resolved = NavTransitions.resolve(motion, reducedMotion = false)
            assertNotEquals(EnterTransition.None, resolved.push.targetContentEnter)
            assertNotEquals(ExitTransition.None, resolved.push.initialContentExit)
            assertNotEquals(EnterTransition.None, resolved.pop.targetContentEnter)
            assertNotEquals(ExitTransition.None, resolved.pop.initialContentExit)
            assertNotEquals(EnterTransition.None, resolved.fade.targetContentEnter)
            assertNotEquals(ExitTransition.None, resolved.fade.initialContentExit)
            assertEquals(NavTransitions.HomePush, NavTransitions.homePushFor(motion, reducedMotion = false))
            assertEquals(NavTransitions.HomePop, NavTransitions.homePopFor(motion, reducedMotion = false))
        }
    }

    @Test
    fun instantParadigmAndReducedMotionCutDirectlyInRealNavDisplayWithZeroMorph() {
        var useReducedMotion by mutableStateOf(false)
        var useInstantPack by mutableStateOf(true)
        var zoomNav by mutableStateOf(false)
        var morphEverActive = false
        lateinit var stack: NavBackStack<NavKey>
        val observedPopTransforms = mutableListOf<ContentTransform>()

        compose.mainClock.autoAdvance = false
        try {
            compose.setContent {
                val entries = rememberNavBackStack(ChatRoute)
                SideEffect { stack = entries }
                MioTheme(styleKit = if (useInstantPack) instantPack else MioOriginalPack) {
                    CompositionLocalProvider(LocalReducedMotion provides useReducedMotion) {
                        val motionTokens = LocalMioStyleKit.current.tokens.motion
                        val reduced = LocalReducedMotion.current
                        val activeTransitions = remember(motionTokens, reduced) {
                            NavTransitions.resolve(motionTokens, reduced)
                        }
                        val activeHomePush = remember(motionTokens, reduced) {
                            NavTransitions.homePushFor(motionTokens, reduced)
                        }
                        val activeHomePop = remember(motionTokens, reduced) {
                            NavTransitions.homePopFor(motionTokens, reduced)
                        }
                        val currentTransitions by rememberUpdatedState(activeTransitions)
                        val currentHomePush by rememberUpdatedState(activeHomePush)
                        val currentHomePop by rememberUpdatedState(activeHomePop)

                        NavDisplay(
                            backStack = entries,
                            transitionSpec = {
                                when {
                                    initialState.key == ChatContentKey && targetState.key == HomeContentKey -> currentHomePush
                                    entries.size == 1 -> currentTransitions.fade
                                    else -> currentTransitions.push
                                }
                            },
                            popTransitionSpec = {
                                resolvePopTransition(zoomNav, currentTransitions, currentHomePop)
                                    .also(observedPopTransforms::add)
                            },
                            entryProvider = entryProvider {
                                entry<ChatRoute> {
                                    val instantCut = isInstantNavCut()
                                    ChatZoomPane(
                                        visible = if (instantCut) fullVisibility() else chatVisibility(),
                                        onMorphActiveChanged = { if (it) morphEverActive = true },
                                    ) {
                                        Box(Modifier.fillMaxSize()) { Text("chat-page") }
                                    }
                                }
                                entry<HomeRoute> {
                                    val instantCut = isInstantNavCut()
                                    HomeZoomPane(visible = homeVisibility(zoomNav && !instantCut)) {
                                        Box(Modifier.fillMaxSize()) { Text("home-page") }
                                    }
                                }
                                entry<ProviderRoute> {
                                    Box(Modifier.fillMaxSize()) { Text("provider-page") }
                                }
                            },
                        )
                    }
                }
            }
            frame()

            // A) MotionParadigm.Instant：Chat -> Home -> Provider -> Home -> Chat 全部首帧直切、零 morphActive
            compose.runOnIdle { zoomNav = true; stack.add(HomeRoute) }
            repeat(2) { frame() }
            assertTrue("Instant Chat->Home 应立即呈现 Home", isTextPlaced("home-page"))
            assertTrue("Instant Chat->Home 不得滞留旧 Chat 帧", compose.onAllNodesWithText("chat-page").fetchSemanticsNodes().isEmpty())
            assertFalse("Instant Chat->Home 严禁激活 morphActive", morphEverActive)

            compose.runOnIdle { zoomNav = false; stack.add(ProviderRoute) }
            repeat(2) { frame() }
            assertTrue("Instant Home->Provider 应立即呈现 Provider", isTextPlaced("provider-page"))
            assertTrue("Instant Home->Provider 不得滞留旧 Home 帧", compose.onAllNodesWithText("home-page").fetchSemanticsNodes().isEmpty())

            compose.runOnIdle { zoomNav = false; stack.removeLastOrNull() }
            repeat(2) { frame() }
            assertTrue("Instant Provider->Home 应立即返回 Home", isTextPlaced("home-page"))
            assertEquals(EnterTransition.None, observedPopTransforms.last().targetContentEnter)
            assertEquals(ExitTransition.None, observedPopTransforms.last().initialContentExit)

            compose.runOnIdle { zoomNav = true; stack.removeLastOrNull() }
            repeat(2) { frame() }
            assertTrue("Instant Home->Chat 应立即返回 Chat", isTextPlaced("chat-page"))
            assertEquals(EnterTransition.None, observedPopTransforms.last().targetContentEnter)
            assertEquals(ExitTransition.None, observedPopTransforms.last().initialContentExit)
            assertFalse("Instant 全链路严禁激活 morphActive", morphEverActive)

            // B) Smooth 风格包 + LocalReducedMotion = true：同样严格首帧直切、零 morphActive
            compose.runOnIdle {
                useInstantPack = false
                useReducedMotion = true
            }
            frame()

            compose.runOnIdle { zoomNav = true; stack.add(HomeRoute) }
            repeat(2) { frame() }
            assertTrue("ReducedMotion Chat->Home 应立即呈现 Home", isTextPlaced("home-page"))
            assertTrue("ReducedMotion Chat->Home 不得滞留旧 Chat 帧", compose.onAllNodesWithText("chat-page").fetchSemanticsNodes().isEmpty())
            assertFalse("ReducedMotion Chat->Home 严禁激活 morphActive", morphEverActive)

            compose.runOnIdle { zoomNav = true; stack.removeLastOrNull() }
            repeat(2) { frame() }
            assertTrue("ReducedMotion Home->Chat 应立即返回 Chat", isTextPlaced("chat-page"))
            assertFalse("ReducedMotion Home->Chat 严禁激活 morphActive", morphEverActive)
        } finally {
            compose.mainClock.autoAdvance = true
        }
    }

    @Test
    fun hotSwitchingStylePackBetweenSmoothAndInstantUpdatesLiveNavDisplayTransitions() {
        var activePack by mutableStateOf(MioOriginalPack)
        var zoomNav by mutableStateOf(false)
        var morphActive = false
        lateinit var stack: NavBackStack<NavKey>
        lateinit var homeProgress: State<Float>
        val popResults = mutableListOf<ContentTransform>()

        compose.mainClock.autoAdvance = false
        try {
            compose.setContent {
                val entries = rememberNavBackStack(ChatRoute)
                SideEffect { stack = entries }
                MioTheme(styleKit = activePack) {
                    val motionTokens = LocalMioStyleKit.current.tokens.motion
                    val reduced = LocalReducedMotion.current
                    val activeTransitions = remember(motionTokens, reduced) {
                        NavTransitions.resolve(motionTokens, reduced)
                    }
                    val activeHomePush = remember(motionTokens, reduced) {
                        NavTransitions.homePushFor(motionTokens, reduced)
                    }
                    val activeHomePop = remember(motionTokens, reduced) {
                        NavTransitions.homePopFor(motionTokens, reduced)
                    }
                    val currentTransitions by rememberUpdatedState(activeTransitions)
                    val currentHomePush by rememberUpdatedState(activeHomePush)
                    val currentHomePop by rememberUpdatedState(activeHomePop)

                    NavDisplay(
                        backStack = entries,
                        transitionSpec = {
                            when {
                                initialState.key == ChatContentKey && targetState.key == HomeContentKey -> currentHomePush
                                entries.size == 1 -> currentTransitions.fade
                                else -> currentTransitions.push
                            }
                        },
                        popTransitionSpec = {
                            resolvePopTransition(zoomNav, currentTransitions, currentHomePop)
                                .also(popResults::add)
                        },
                        entryProvider = entryProvider {
                            entry<ChatRoute> {
                                val instantCut = isInstantNavCut()
                                ChatZoomPane(
                                    visible = if (instantCut) fullVisibility() else chatVisibility(),
                                    onMorphActiveChanged = { morphActive = it },
                                ) {
                                    Box(Modifier.fillMaxSize()) { Text("hot-chat") }
                                }
                            }
                            entry<HomeRoute> {
                                val instantCut = isInstantNavCut()
                                val progress = homeVisibility(zoomNav && !instantCut)
                                SideEffect { homeProgress = progress }
                                HomeZoomPane(visible = progress) {
                                    Box(Modifier.fillMaxSize()) { Text("hot-home") }
                                }
                            }
                            entry<ProviderRoute> {
                                Box(Modifier.fillMaxSize()) { Text("hot-provider") }
                            }
                        },
                    )
                }
            }
            frame()

            // 1) Smooth 初始态：Chat -> Home 演进真实弹簧 morph，3 帧时必未完成；同时验证子页 pop 走 standard Pop
            compose.runOnIdle { zoomNav = true; stack.add(HomeRoute) }
            repeat(3) { frame() }
            assertTrue("Smooth 初始态 3 帧时 Home 应仍处于 morph 动画中 (progress=${homeProgress.value})", homeProgress.value < 0.99f)
            repeat((HomeEnterMillis / 16) + 8) { frame() }
            assertEquals(1f, homeProgress.value, 0.001f)

            compose.runOnIdle { zoomNav = false; stack.add(ProviderRoute) }
            repeat(30) { frame() }
            compose.runOnIdle { zoomNav = false; stack.removeLastOrNull() }
            repeat(30) { frame() }
            assertSame(
                "resolvePopTransition 普通子页退栈应返回标准 Pop 转场",
                NavTransitions.Pop,
                popResults.last(),
            )

            // 2) 运行期热切 Smooth -> Instant（不重建 NavDisplay）：Home -> Chat 立即直切，resolvePopTransition 命中 Instant HomePop
            compose.runOnIdle { activePack = instantPack }
            frame()
            compose.runOnIdle { zoomNav = true; stack.removeLastOrNull() }
            repeat(2) { frame() }
            assertTrue("热切 Instant 后 Home->Chat 应立即落定 Chat", isTextPlaced("hot-chat"))
            assertTrue("热切 Instant 后旧 Home 应立即退场", compose.onAllNodesWithText("hot-home").fetchSemanticsNodes().isEmpty())
            assertSame("热切 Instant 后 Home->Chat 应走 NavTransitions.Instant", NavTransitions.Instant, popResults.last())
            assertFalse("热切 Instant 后 morphActive 必须保持 false", morphActive)

            // 3) 运行期再热切 Instant -> Smooth：Chat -> Home 恢复平滑 morph，Home -> Chat 命中 NavTransitions.HomePop
            compose.runOnIdle { activePack = MioOriginalPack }
            frame()
            compose.runOnIdle { zoomNav = true; stack.add(HomeRoute) }
            repeat(3) { frame() }
            assertTrue("热切回 Smooth 后 Chat->Home 应恢复平滑 morph (progress=${homeProgress.value})", homeProgress.value < 0.99f)
            repeat((HomeEnterMillis / 16) + 8) { frame() }

            compose.runOnIdle { zoomNav = true; stack.removeLastOrNull() }
            repeat((HomeExitMillis / 16) + 8) { frame() }
            assertSame(
                "resolvePopTransition Home->Chat 缩放对在 Smooth 下应返回 NavTransitions.HomePop",
                NavTransitions.HomePop,
                popResults.last(),
            )
        } finally {
            compose.mainClock.autoAdvance = true
        }
    }

    private fun isTextPlaced(text: String): Boolean =
        compose.onAllNodesWithText(text).fetchSemanticsNodes().any { node ->
            generateSequence(node.layoutInfo) { it.parentInfo }.all { it.isPlaced } &&
                node.boundsInRoot.width > 0f && node.boundsInRoot.height > 0f
        }

    private fun frame() {
        compose.runOnUiThread { Snapshot.sendApplyNotifications() }
        compose.mainClock.advanceTimeByFrame()
        compose.waitForIdle()
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun homeZoomPaneZeroShadowSharpPackSkipsOuterShadowAndClipsSquareCorners() {
        val sharpZeroShadowPack = MioOriginalPack.copy(
            id = "test_homezoom_sharp_zero_shadow",
            tokens = MioOriginalPack.tokens.copy(
                shapes = StyleShapeTokens.fromGeometry(
                    xsCorner = 0.dp,
                    smallCorner = 0.dp,
                    mediumCorner = 0.dp,
                    largeCorner = 0.dp,
                    groupOuterCorner = 0.dp,
                    groupInnerCorner = 0.dp,
                    groupItemSpacing = MioOriginalPack.shapes.groupItemSpacing,
                    bubbleTailCorner = 0.dp,
                    cornerCurve = MioOriginalPack.shapes.cornerCurve,
                ),
            ),
            surfaceCompiler = { palette, isDark, tuning, allowGlass ->
                val base = MioOriginalPack.surfaceCompiler(palette, isDark, tuning, allowGlass)
                val flat = SurfaceSpec(
                    fill = FillSpec.Solid(ColorSpec.Absolute(0xFF0000FF)),
                    elevationDp = 0f,
                    outerShadows = emptyList(),
                    innerShadows = emptyList(),
                )
                val slots = SurfaceSpecPack(SurfaceSlot.entries.associateWith { flat })
                CompiledSurfacePack(
                    glassAllowedSlots = slots,
                    opaqueFallbackSlots = slots,
                    semantics = base.semantics.copy(
                        supportsGlass = false,
                        pageCanvasColor = ColorSpec.Absolute(0xFF0000FF),
                    ),
                )
            },
        )
        val controlElevatedRoundedPack = MioOriginalPack.copy(
            id = "test_homezoom_elevated_rounded",
            surfaceCompiler = { palette, isDark, tuning, allowGlass ->
                val base = MioOriginalPack.surfaceCompiler(palette, isDark, tuning, allowGlass)
                base.copy(
                    semantics = base.semantics.copy(
                        pageCanvasColor = ColorSpec.Absolute(0xFF0000FF),
                    ),
                )
            },
        )

        var useSharpZeroShadow by mutableStateOf(true)
        val anchor = HomeZoomAnchor().apply {
            pillRect = Rect(60f, 120f, 140f, 152f)
        }
        val visibleState = mutableFloatStateOf(0.5f)

        compose.setContent {
            CompositionLocalProvider(
                LocalDensity provides Density(1f),
                LocalHomeZoomAnchor provides anchor,
            ) {
                MioTheme(
                    styleKit = if (useSharpZeroShadow) sharpZeroShadowPack else controlElevatedRoundedPack,
                    darkTheme = false,
                ) {
                    Box(
                        modifier = Modifier
                            .size(200.dp, 200.dp)
                            .background(Color.White)
                            .testTag("home_zoom_stage"),
                    ) {
                        HomeZoomPane(visible = visibleState) {
                            Box(Modifier.fillMaxSize().background(Color.Blue))
                        }
                    }
                }
            }
        }
        compose.waitForIdle()

        val expectedFrame = computeMorphPopupFrame(
            anchor = anchor.pillRect,
            target = Rect(0f, 0f, 200f, 200f),
            contentSize = IntSize(200, 200),
            progress = 0.5f,
            anchorCornerPx = 0f,
            targetCornerPx = 0f,
        )
        val left = ceil(expectedFrame.left).toInt()
        val top = ceil(expectedFrame.top).toInt()
        val right = floor(expectedFrame.right).toInt()
        val bottom = floor(expectedFrame.bottom).toInt()

        fun sampleHomeZoom(): Pair<Int, Int> {
            val pixels = compose.onNodeWithTag("home_zoom_stage").captureToImage().toPixelMap()
            val corners = listOf(
                left + 1 to top + 1,
                right - 2 to top + 1,
                left + 1 to bottom - 2,
                right - 2 to bottom - 2,
            )
            val blueCorners = corners.count { (x, y) ->
                val c = pixels[x, y]
                c.blue > 0.9f && c.red < 0.1f && c.green < 0.1f
            }
            var shadowPixels = 0
            for (y in (bottom + 2)..minOf(bottom + 8, pixels.height - 1)) {
                for (x in (left + 12)..(right - 12)) {
                    val c = pixels[x, y]
                    if (c.red < 0.99f || c.green < 0.99f || c.blue < 0.99f) {
                        shadowPixels += 1
                    }
                }
            }
            return blueCorners to shadowPixels
        }

        // 1) 0dp 零阴影锐角包：4/4 锐角全蓝 + 底部外侧 0 软阴影像素
        val (sharpCorners, sharpShadow) = sampleHomeZoom()
        assertEquals("HomeZoomPane under 0dp sharp pack must clip square corners (4/4 blue)", 4, sharpCorners)
        assertEquals("HomeZoomPane under zero-shadow pack must skip outer shadow (0 pixels)", 0, sharpShadow)

        // 2) 对照组（Original 圆角 + BottomBar elevation=6dp）：检出圆角裁切与软阴影
        compose.runOnIdle { useSharpZeroShadow = false }
        compose.waitForIdle()
        val (roundedCorners, controlShadow) = sampleHomeZoom()
        assertEquals("Original control pack must have rounded anchor corners at progress=0.5 (0/4 sharp corners)", 0, roundedCorners)
        assertTrue("Original control pack must paint outer shadow below HomeZoom frame, got $controlShadow", controlShadow > 80)
    }

    @Test
    fun homeVisibilityAndChatVisibilityHonorSteppedInstantAndReducedMotionDirectly() {
        val steppedPack = MioOriginalPack.copy(
            id = "test_stepped_nav_pack",
            tokens = MioOriginalPack.tokens.copy(
                motion = MioOriginalPack.tokens.motion.copy(
                    paradigm = MotionParadigm.Stepped,
                    pressFeedback = PressFeedback.None,
                    colorTransitionMs = 0,
                ),
            ),
        )
        var activePack by mutableStateOf(instantPack)
        var reducedMotion by mutableStateOf(false)
        lateinit var stack: NavBackStack<NavKey>
        lateinit var homeState: State<Float>
        lateinit var chatState: State<Float>

        compose.mainClock.autoAdvance = false
        try {
            compose.setContent {
                val entries = rememberNavBackStack(ChatRoute)
                SideEffect { stack = entries }
                MioTheme(styleKit = activePack) {
                    CompositionLocalProvider(LocalReducedMotion provides reducedMotion) {
                        NavDisplay(
                            backStack = entries,
                            transitionSpec = { NavTransitions.HomePush },
                            popTransitionSpec = { NavTransitions.HomePop },
                            entryProvider = entryProvider {
                                entry<ChatRoute> {
                                    // 直接调用 chatVisibility()，不套外层 if(instantCut) 旁路，核验函数自身消费 mioMotion/LocalReducedMotion
                                    val v = chatVisibility()
                                    SideEffect { chatState = v }
                                    ChatZoomPane(visible = v) {
                                        Box(Modifier.fillMaxSize()) { Text("direct-chat") }
                                    }
                                }
                                entry<HomeRoute> {
                                    // 直接调用 homeVisibility(true)，核验函数自身消费 mioMotion/LocalReducedMotion
                                    val v = homeVisibility(zoomPair = true)
                                    SideEffect { homeState = v }
                                    HomeZoomPane(visible = v) {
                                        Box(Modifier.fillMaxSize()) { Text("direct-home") }
                                    }
                                }
                            },
                        )
                    }
                }
            }
            frame()

            // A) MotionParadigm.Instant：homeVisibility(true) 与 chatVisibility() 走 snap()，1 帧直达终态
            compose.runOnIdle { stack.add(HomeRoute) }
            frame()
            assertEquals("Instant homeVisibility must snap to 1f immediately", 1f, homeState.value, 0.001f)
            assertEquals("Instant chatVisibility must snap to 0f immediately", 0f, chatState.value, 0.001f)
            repeat((HomeEnterMillis / 16) + 4) { frame() }

            compose.runOnIdle { stack.removeLastOrNull() }
            frame()
            assertEquals("Instant pop chatVisibility must snap to 1f immediately", 1f, chatState.value, 0.001f)
            assertEquals("Instant pop homeVisibility must snap to 0f immediately", 0f, homeState.value, 0.001f)
            repeat((HomeExitMillis / 16) + 4) { frame() }

            // B) Smooth + LocalReducedMotion = true：同样走 snap()，1 帧直达终态
            compose.runOnIdle {
                activePack = MioOriginalPack
                reducedMotion = true
            }
            frame()
            compose.runOnIdle { stack.add(HomeRoute) }
            frame()
            assertEquals("ReducedMotion homeVisibility must snap to 1f immediately", 1f, homeState.value, 0.001f)
            assertEquals("ReducedMotion chatVisibility must snap to 0f immediately", 0f, chatState.value, 0.001f)
            repeat((HomeEnterMillis / 16) + 4) { frame() }

            compose.runOnIdle { stack.removeLastOrNull() }
            frame()
            assertEquals("ReducedMotion pop chatVisibility must snap to 1f immediately", 1f, chatState.value, 0.001f)
            assertEquals("ReducedMotion pop homeVisibility must snap to 0f immediately", 0f, homeState.value, 0.001f)
            repeat((HomeExitMillis / 16) + 4) { frame() }

            // C) MotionParadigm.Stepped + reducedMotion = false：走 4 阶离散量化短规格（160ms 内落定且每帧为 0.25 整数倍）
            compose.runOnIdle {
                activePack = steppedPack
                reducedMotion = false
            }
            frame()
            compose.runOnIdle { stack.add(HomeRoute) }
            val steppedHomeSamples = mutableListOf<Float>()
            val steppedChatSamples = mutableListOf<Float>()
            repeat(12) {
                frame()
                steppedHomeSamples += homeState.value
                steppedChatSamples += chatState.value
            }
            assertTrue(
                "Stepped homeVisibility must emit strictly 0.25-quantized steps, got $steppedHomeSamples",
                steppedHomeSamples.all { v -> abs(v * 4f - (v * 4f).roundToInt()) < 0.01f },
            )
            assertTrue(
                "Stepped chatVisibility must emit strictly 0.25-quantized steps, got $steppedChatSamples",
                steppedChatSamples.all { v -> abs(v * 4f - (v * 4f).roundToInt()) < 0.01f },
            )
            assertTrue(
                "Stepped homeVisibility must include an intermediate step before settling, got $steppedHomeSamples",
                steppedHomeSamples.any { it > 0f && it < 1f },
            )
            assertEquals(
                "Stepped homeVisibility must settle to 1f within 12 frames (~192ms < 420ms Smooth), got $steppedHomeSamples",
                1f,
                steppedHomeSamples.last(),
                0.001f,
            )
            repeat((HomeEnterMillis / 16) + 4) { frame() }

            // D) 对照组 Smooth + reducedMotion = false：仍走连续弹簧，12 帧时未落定且包含非 0.25 量化值
            compose.runOnIdle { stack.removeLastOrNull() }
            repeat((HomeExitMillis / 16) + 4) { frame() }
            compose.runOnIdle { activePack = MioOriginalPack }
            frame()
            compose.runOnIdle { stack.add(HomeRoute) }
            val smoothSamples = mutableListOf<Float>()
            repeat(8) {
                frame()
                smoothSamples += homeState.value
            }
            assertTrue(
                "Smooth control group must emit non-quantized spring progress, got $smoothSamples",
                smoothSamples.any { v -> v in 0.05f..0.95f && abs(v * 4f - (v * 4f).roundToInt()) > 0.03f },
            )
        } finally {
            compose.mainClock.autoAdvance = true
        }
    }
}
