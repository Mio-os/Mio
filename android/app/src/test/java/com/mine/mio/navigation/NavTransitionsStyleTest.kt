package com.mine.mio.navigation

import android.app.Application
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.navigation3.runtime.NavBackStack
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.runtime.entryProvider
import androidx.navigation3.runtime.rememberNavBackStack
import androidx.navigation3.ui.NavDisplay
import com.mine.mio.core.designsystem.motion.LocalReducedMotion
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.style.LocalMioStyleKit
import com.mine.mio.core.designsystem.theme.style.MotionParadigm
import com.mine.mio.core.designsystem.theme.style.PressFeedback
import com.mine.mio.core.designsystem.theme.style.StyleMotionTokens
import com.mine.mio.core.designsystem.theme.style.StylePackRegistry
import com.mine.mio.feature.chat.navigation.ChatRoute
import com.mine.mio.feature.home.navigation.HomeRoute
import com.mine.mio.feature.provider.navigation.ProviderRoute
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

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
class NavTransitionsStyleTest {

    @get:Rule
    val compose = createComposeRule()

    private val instantPack = StylePackRegistry.Original.copy(
        id = "test_instant_nav_pack",
        tokens = StylePackRegistry.Original.tokens.copy(
            motion = StyleMotionTokens(
                paradigm = MotionParadigm.Instant,
                pressFeedback = PressFeedback.None,
                colorTransitionMs = 0,
            ),
        ),
    )

    @Test
    fun instantParadigmAndReducedMotionReturnStrictNoneForAllTransitions() {
        val instantMotion = StyleMotionTokens(paradigm = MotionParadigm.Instant)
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

        val smoothMotion = StyleMotionTokens(paradigm = MotionParadigm.Smooth)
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
            val motion = StyleMotionTokens(paradigm = paradigm)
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
                MioTheme(styleKit = if (useInstantPack) instantPack else StylePackRegistry.Original) {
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
        var activePack by mutableStateOf(StylePackRegistry.Original)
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
            compose.runOnIdle { activePack = StylePackRegistry.Original }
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
}
