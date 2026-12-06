package com.mine.mio.feature.chat.message

import com.mine.mio.feature.chat.viewstate.SavedScroll
import com.mine.mio.feature.chat.viewstate.SavedScrollStore
import com.mine.mio.feature.chat.viewstate.initialMessageListPosition
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import com.mine.mio.core.model.ChatMessage
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.ChatRole
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

// 统一跨页返回规则验证（去 Home 与去设置页同口径）：
// 1) 跟底离场（即使离场瞬间有在途增长探出）必存 SavedScroll.Bottom，返程直接落最新底并继续跟随；
// 2) 非跟底离场（停在中段读历史）存锚点消息坐标，返程停原位且保持非跟随。
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class UnifiedReturnPositionLayoutTest {
    @get:Rule val compose = createComposeRule()

    private class MemoryScrollStore : SavedScrollStore {
        private val map = mutableMapOf<String, SavedScroll>()
        override fun get(sessionId: String): SavedScroll? = map[sessionId]
        override fun set(sessionId: String, value: SavedScroll) { map[sessionId] = value }
        override fun remove(sessionId: String) { map.remove(sessionId) }
    }

    @Test
    fun followingDepartureSavesBottomEvenWhenTailGrewAndReturnsAtLatestBottom() {
        val store = MemoryScrollStore()
        var mounted by mutableStateOf(true)
        var messages by mutableStateOf(sampleMessages(10))
        lateinit var latestList: LazyListState
        lateinit var latestFollow: FollowState

        compose.setContent {
            if (mounted) {
                val sid = "s-follow"
                val saved = remember(sid) { store[sid] }
                val anchor = saved?.dataIndexOf(messages)
                val restoreBottom = remember(sid) { saved != null && saved.anchorId.isEmpty() }
                val initial = initialMessageListPosition(messages.size, anchor, saved?.offset ?: 0, restoreBottom)
                val list = if (restoreBottom) {
                    remember(sid) { LazyListState(initial.index, initial.offset) }
                } else {
                    rememberLazyListState(initial.index, initial.offset)
                }
                val density = LocalDensity.current
                val follow = remember {
                    FollowState(with(density) { FollowBandDp.toPx() }, with(density) { AttachBandDp.toPx() }).also {
                        if (anchor != null) it.startDetached()
                    }
                }
                val scroll = remember(list, follow) { MessageScrollController(list, follow, ListTouchFlag()) }
                val rows = remember(messages.size) { List(messages.size) { MessageReadRow(it) } }
                SideEffect { latestList = list; latestFollow = follow }
                MessageListScrollEffects(
                    scroll = scroll, sid = sid, savedScroll = store, probeSlot = 0,
                    bottomPaddingPx = 0f, sentMessageId = null, hasNewer = false,
                    positions = remember { BodyReadPositions() }, messages = messages, rows = rows,
                )
                LazyColumn(Modifier.width(360.dp).height(320.dp), state = list) {
                    items(rows.size, key = { rows[it].key(messages) }) {
                        Box(Modifier.fillMaxWidth().height(120.dp))
                    }
                }
            }
        }
        compose.waitForIdle()
        assertTrue(latestFollow.isFollowing)

        // 模拟离场去 Home（期间后台继续长出 8 条新消息），然后返回 Chat
        compose.runOnUiThread { mounted = false }
        compose.waitForIdle()
        assertEquals(SavedScroll.Bottom, store["s-follow"])

        compose.runOnUiThread {
            messages = sampleMessages(18)
            mounted = true
        }
        compose.waitForIdle()
        assertTrue("跟底离场返回后必须继续保持跟随", latestFollow.isFollowing)
        assertEquals("m17", latestList.layoutInfo.visibleItemsInfo.lastOrNull()?.key)
        assertFalse("返程首帧应已直达最新底，不再残留未滚底部", latestList.canScrollForward)
    }

    @Test
    fun detachedDepartureSavesAnchorAndReturnsAtSameMessageWithoutPullingToBottom() {
        val store = MemoryScrollStore()
        store["s-read"] = SavedScroll(anchorId = "m2", offset = 24)
        var mounted by mutableStateOf(true)
        var messages by mutableStateOf(sampleMessages(10))
        lateinit var latestList: LazyListState
        lateinit var latestFollow: FollowState

        compose.setContent {
            if (mounted) {
                val sid = "s-read"
                val saved = remember(sid) { store[sid] }
                val anchor = saved?.dataIndexOf(messages)
                val restoreBottom = remember(sid) { saved != null && saved.anchorId.isEmpty() }
                val initial = initialMessageListPosition(messages.size, anchor, saved?.offset ?: 0, restoreBottom)
                val list = if (restoreBottom) {
                    remember(sid) { LazyListState(initial.index, initial.offset) }
                } else {
                    rememberLazyListState(initial.index, initial.offset)
                }
                val density = LocalDensity.current
                val follow = remember {
                    FollowState(with(density) { FollowBandDp.toPx() }, with(density) { AttachBandDp.toPx() }).also {
                        if (anchor != null) it.startDetached()
                    }
                }
                val scroll = remember(list, follow) { MessageScrollController(list, follow, ListTouchFlag()) }
                val rows = remember(messages.size) { List(messages.size) { MessageReadRow(it) } }
                SideEffect { latestList = list; latestFollow = follow }
                MessageListScrollEffects(
                    scroll = scroll, sid = sid, savedScroll = store, probeSlot = 0,
                    bottomPaddingPx = 0f, sentMessageId = null, hasNewer = false,
                    positions = remember { BodyReadPositions() }, messages = messages, rows = rows,
                )
                LazyColumn(Modifier.width(360.dp).height(320.dp), state = list) {
                    items(rows.size, key = { rows[it].key(messages) }) {
                        Box(Modifier.fillMaxWidth().height(120.dp))
                    }
                }
            }
        }
        compose.waitForIdle()
        assertFalse(latestFollow.isFollowing)
        assertEquals("m2", latestList.layoutInfo.visibleItemsInfo.firstOrNull()?.key)

        // 离场期间后台再追加 8 条新消息，返程应稳停在 m2，绝不被拽到底部
        compose.runOnUiThread { mounted = false }
        compose.waitForIdle()
        assertEquals("m2", store["s-read"]?.anchorId)

        compose.runOnUiThread {
            messages = sampleMessages(18)
            mounted = true
        }
        compose.waitForIdle()
        assertFalse("阅读中离场返程仍应保持非跟随", latestFollow.isFollowing)
        assertEquals("m2", latestList.layoutInfo.visibleItemsInfo.firstOrNull()?.key)
        assertTrue(latestList.canScrollForward)
    }

    private fun sampleMessages(count: Int) = List(count) { i ->
        ChatMessage("m$i", ChatRole.Assistant, listOf(ChatMessagePart.Text("msg $i")))
    }
}
