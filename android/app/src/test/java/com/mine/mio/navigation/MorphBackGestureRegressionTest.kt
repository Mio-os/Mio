package com.mine.mio.navigation

import com.mine.mio.AppTestStyleBootstrapApplication
import androidx.activity.OnBackPressedDispatcher
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Text
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.navigation3.runtime.NavBackStack
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.runtime.entryProvider
import androidx.navigation3.runtime.rememberNavBackStack
import androidx.navigation3.ui.NavDisplay
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.feature.chat.navigation.ChatRoute
import com.mine.mio.feature.home.navigation.HomeRoute
import com.mine.mio.feature.provider.navigation.ProviderRoute
import kotlinx.coroutines.CancellationException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

// vivo OriginOS 设置/提供商子页侧滑返回失灵双根因回归：
// 1. ChatZoomPane 在 visible ∈ (0, 1) 尚未精确归零时被卸载，onDispose 必须把 morphActive 归零；
// 2. 非预测式返回（直接 onBackPressed 产生空 progress 流）在 morph 期间也必须正常 pop，绝不静默吞掉；
// 3. 进入设置/提供商等子页后系统返回直通 NavDisplay.onBack 正常出栈。
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = AppTestStyleBootstrapApplication::class)
class MorphBackGestureRegressionTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun chatZoomPaneResetsMorphActiveOnDisposeWhenUnmountedMidAnimation() {
        var mounted by mutableStateOf(true)
        val progress = mutableFloatStateOf(0.25f)
        var morphActive = false

        compose.setContent {
            MioTheme {
                if (mounted) {
                    ChatZoomPane(
                        visible = progress,
                        onMorphActiveChanged = { morphActive = it },
                    ) {
                        Text("chat")
                    }
                }
            }
        }
        compose.waitForIdle()
        assertTrue("mid-morph visible=0.25 应激活 morphActive", morphActive)

        // 模拟 Chat→Home 退场弹簧尚未落 0 时 ChatRoute 被卸载
        compose.runOnIdle { mounted = false }
        compose.waitForIdle()
        assertFalse("ChatZoomPane 卸载后必须把 morphActive 归零，不得永久卡死 true", morphActive)
    }

    @Test
    fun nonPredictiveEmptyFlowBackPopsBothDuringMorphAndOnSettingsSubpage() {
        lateinit var dispatcher: OnBackPressedDispatcher
        lateinit var stack: NavBackStack<NavKey>
        var morphActive by mutableStateOf(false)
        var zoomNav by mutableStateOf(false)

        compose.setContent {
            val entries = rememberNavBackStack(ChatRoute)
            val backOwner = checkNotNull(LocalOnBackPressedDispatcherOwner.current)
            SideEffect {
                stack = entries
                dispatcher = backOwner.onBackPressedDispatcher
            }
            MioTheme {
                NavDisplay(
                    backStack = entries,
                    onBack = {
                        if (entries.size > 1) {
                            zoomNav = entries.last() is HomeRoute
                            entries.removeLastOrNull()
                        }
                    },
                    transitionSpec = {
                        if (initialState.key == ChatContentKey && targetState.key == HomeContentKey) {
                            NavTransitions.HomePush
                        } else {
                            NavTransitions.Push
                        }
                    },
                    popTransitionSpec = { homePopTo(zoomNav) },
                    predictivePopTransitionSpec = { homePopTo(zoomNav) },
                    entryProvider = entryProvider {
                        entry<ChatRoute> {
                            ChatZoomPane(
                                visible = chatVisibility(),
                                onMorphActiveChanged = { morphActive = it },
                            ) { Box(Modifier.fillMaxSize()) }
                        }
                        entry<HomeRoute> {
                            HomeZoomPane(visible = homeVisibility(zoomNav)) {
                                Box(Modifier.fillMaxSize())
                            }
                        }
                        entry<ProviderRoute> {
                            Box(Modifier.fillMaxSize()) { Text("provider") }
                        }
                    },
                )
                val morphInterceptEnabled = morphActive && zoomNav &&
                    (entries.lastOrNull() is HomeRoute || entries.lastOrNull() is ChatRoute)
                PredictiveBackHandler(enabled = morphInterceptEnabled) { progress ->
                    try {
                        progress.collect {}
                        if (entries.size > 1) {
                            zoomNav = entries.last() is HomeRoute
                            entries.removeLastOrNull()
                        }
                    } catch (e: CancellationException) {
                        throw e
                    }
                }
            }
        }
        compose.waitForIdle()

        // 1. Chat → Home → Provider：进入设置子页后 morphActive 归零且不拦截，非预测式返回直通 pop 回 Home
        compose.runOnIdle {
            zoomNav = true
            stack.add(HomeRoute)
        }
        compose.waitForIdle()
        assertFalse("Chat→Home 落定卸载后 morphActive 必须归零", morphActive)

        compose.runOnIdle {
            zoomNav = false
            stack.add(ProviderRoute)
        }
        compose.waitForIdle()
        compose.runOnIdle { dispatcher.onBackPressed() }
        compose.waitForIdle()
        assertEquals("提供商子页非预测式返回应退回 HomeRoute", HomeRoute, stack.last())

        // 2. 即使在 morphActive=true & zoomNav=true 窗口内发生非预测式返回（空流），也必须正常退回 ChatRoute
        compose.runOnIdle {
            morphActive = true
            zoomNav = true
        }
        compose.waitForIdle()
        compose.runOnIdle { dispatcher.onBackPressed() }
        compose.waitForIdle()
        assertEquals("morph 窗口内非预测式空流返回不得吞掉，应退回 ChatRoute", ChatRoute, stack.last())
    }
}
