package com.mine.mio.core.designsystem.component

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * `SettingsTabsPager` 底栏快滑与松手吸附单通道串行消费回归测试（归属 L2A `:client:designsystem`）。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class SettingsTabsPagerDragTest {

    @get:Rule
    val compose = createComposeRule()

    @Test
    fun `底栏快滑与松手吸附串行消费，外部打断后仍能继续拖动并落正位`() {
        lateinit var pagerState: PagerState
        lateinit var commands: Channel<TabsDragCommand>
        lateinit var scope: CoroutineScope

        compose.setContent {
            pagerState = rememberPagerState(initialPage = 0, pageCount = { 2 })
            commands = remember { Channel(Channel.UNLIMITED) }
            scope = rememberCoroutineScope()
            LaunchedEffect(pagerState, commands) {
                consumeTabsDragCommands(pagerState, commands)
            }
            HorizontalPager(state = pagerState, modifier = Modifier.size(300.dp)) {
                Box(Modifier.fillMaxSize())
            }
        }
        compose.waitForIdle()

        // 连发多帧快滑位移 + 松手吸附到第 1 页，同时叠加一次外部程序化切页打断
        compose.runOnIdle {
            repeat(5) { commands.trySend(TabsDragCommand.Drag(40f)) }
            commands.trySend(TabsDragCommand.Settle(1))
            scope.launch { pagerState.animateScrollToPage(0, animationSpec = TabPagerScrollSpec) }
        }
        compose.mainClock.advanceTimeBy(600L)
        compose.waitForIdle()

        // 打断后消费循环必须依然存活：再次快滑 + 吸附第 1 页应准确落位
        compose.runOnIdle {
            repeat(4) { commands.trySend(TabsDragCommand.Drag(60f)) }
            commands.trySend(TabsDragCommand.Settle(1))
        }
        compose.mainClock.advanceTimeBy(600L)
        compose.waitForIdle()

        assertEquals("外部打断后再次快滑松手应准确落到第 1 页", 1, pagerState.currentPage)
        assertTrue(
            "落位后不应残留卡在两页中间的偏移（offset=${pagerState.currentPageOffsetFraction}）",
            abs(pagerState.currentPageOffsetFraction) < 0.01f,
        )
    }
}
