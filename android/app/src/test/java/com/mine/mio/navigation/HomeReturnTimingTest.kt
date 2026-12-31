package com.mine.mio.navigation

import com.mine.mio.AppTestStyleBootstrapApplication
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Text
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.navigation3.runtime.NavBackStack
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.runtime.entryProvider
import androidx.navigation3.runtime.rememberNavBackStack
import androidx.navigation3.ui.NavDisplay
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.feature.chat.navigation.ChatRoute
import com.mine.mio.feature.home.navigation.HomeRoute
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Measures the two production pane transitions independently of parsing or IO. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = AppTestStyleBootstrapApplication::class)
class HomeReturnTimingTest {
    @get:Rule val compose = createComposeRule()

    @Test fun popStartsRevealingAnAlreadyPlacedChatAndSettlesAtTheConfiguredDuration() {
        lateinit var stack: NavBackStack<NavKey>
        lateinit var chat: State<Float>
        lateinit var home: State<Float>
        compose.mainClock.autoAdvance = false
        compose.setContent {
            val entries = rememberNavBackStack(ChatRoute)
            SideEffect { stack = entries }
            MioTheme {
                NavDisplay(backStack = entries,
                    transitionSpec = { NavTransitions.HomePush },
                    popTransitionSpec = { homePopTo(true) },
                    entryProvider = entryProvider {
                        entry<ChatRoute> {
                            val progress = chatVisibility()
                            SideEffect { chat = progress }
                            ChatZoomPane(progress) { Text("placed chat content") }
                        }
                        entry<HomeRoute> {
                            val progress = homeVisibility(true)
                            SideEffect { home = progress }
                            HomeZoomPane(progress) { Box(Modifier.fillMaxSize()) }
                        }
                    })
            }
        }
        try {
            val enterFrames = (HomeEnterMillis / 16) + 8
            val exitFrames = (HomeExitMillis / 16) + 8
            for (away in listOf(0L, 240L, 3000L, 60000L)) {
                compose.runOnIdle { stack.add(HomeRoute) }
                repeat(enterFrames) { frame() }
                assertTrue(compose.onAllNodesWithText("placed chat content").fetchSemanticsNodes().isEmpty())
                if (away > 0L) compose.mainClock.advanceTimeBy(away, ignoreFrameDuration = true)
                compose.runOnIdle { stack.removeLastOrNull() }
                val start = compose.mainClock.currentTime
                var reveal = -1L
                var settled = -1L
                var previous = 0f
                repeat(exitFrames) {
                    frame()
                    val now = compose.mainClock.currentTime - start
                    val placed = chatIsPlaced()
                    if (home.value < 0.999f && chat.value > 0f) {
                        assertTrue("uncovered chat was unplaced after $now ms", placed)
                        assertTrue("chat reversed during return", chat.value >= previous)
                        previous = chat.value
                        if (reveal < 0) reveal = now
                        if (settled < 0 && chat.value == 1f && home.value == 0f) settled = now
                    }
                }
                assertTrue("reveal=$reveal", reveal in 1L..64L)
                assertTrue("settled=$settled", settled in HomeExitMillis.toLong()..HomeExitMillis + 64L)
                assertEquals(ChatRoute, stack.last())
                println("HOME_NAV awayMs=$away firstRevealMs=$reveal settledMs=$settled")
            }
            for (pushFrames in listOf(3, 8, 14)) {
                compose.runOnIdle { stack.add(HomeRoute) }
                repeat(pushFrames) { frame() }
                assertTrue("Home must still be entering", home.value in 0f..1f && home.value < 1f)
                compose.runOnIdle { stack.removeLastOrNull() }
                var reached = false
                repeat(exitFrames) {
                    frame()
                    if (home.value < 0.999f && chat.value > 0f) {
                        assertTrue(chatIsPlaced())
                    }
                    if (chat.value == 1f && home.value == 0f) reached = true
                }
                assertTrue("interrupted push must return to Chat ($pushFrames frames)", reached)
            }
        } finally {
            compose.mainClock.autoAdvance = true
        }
    }

    private fun chatIsPlaced() = compose.onAllNodesWithText("placed chat content").fetchSemanticsNodes().any { node ->
        generateSequence(node.layoutInfo) { it.parentInfo }.all { it.isPlaced } &&
            node.boundsInRoot.width > 0f && node.boundsInRoot.height > 0f
    }

    private fun frame() {
        compose.runOnUiThread { Snapshot.sendApplyNotifications() }
        compose.mainClock.advanceTimeByFrame()
        compose.waitForIdle()
    }
}
