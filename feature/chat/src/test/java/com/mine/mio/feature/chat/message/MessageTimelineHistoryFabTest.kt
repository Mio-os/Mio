package com.mine.mio.feature.chat.message

import android.content.Context
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.test.core.app.ApplicationProvider
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.model.ChatMessage
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.ChatRole
import com.mine.mio.feature.chat.R
import com.mine.mio.feature.chat.message.presentation.RowPayload
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w393dp-h800dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MessageTimelineHistoryFabTest {
    @get:Rule val compose = createComposeRule()

    @Test fun underfilledHistoricalWindowStillOffersTheActualJumpToLatestFab() {
        val lifecycle = object : LifecycleOwner {
            val registry = LifecycleRegistry(this)
            override val lifecycle: Lifecycle get() = registry
        }
        compose.runOnUiThread { lifecycle.registry.currentState = Lifecycle.State.RESUMED }
        val messages = listOf(ChatMessage("historical", ChatRole.Assistant, listOf(ChatMessagePart.Text("short historical reply"))))
        var state: MessageTimelineState? = null
        compose.setContent {
            CompositionLocalProvider(LocalLifecycleOwner provides lifecycle) {
                MioTheme {
                    Box(Modifier.width(360.dp).height(620.dp)) {
                        MessageTimelinePage(messages, generating = false,
                            awaitingFirstToken = false, awaitingRound = false, flowNode = null, retrying = null,
                            hasOlder = false, newerCount = 100, loadingOlder = false,
                            onLoadPage = {}, onWarmPages = {}, onJumpToLatest = {}, versions = emptyMap(),
                            skin = null, macroEvaluator = null, actions = FlatMessageActions({}, { _, _ -> }, {}, { _, _ -> }),
                            modifier = Modifier, innerPadding = PaddingValues(0.dp),
                            config = MessageDisplayConfig(latexEnabled = false, htmlEnabled = false,
                                avatarSurge = false, dateTime = false, tokenStats = false),
                            sessionId = "history", savedScroll = null, contentTopInset = 0.dp,
                            readOnly = true, sentMessageId = null, onState = { current, _ -> state = current })
                    }
                }
            }
        }
        compose.waitUntil(15_000) {
            state?.let { current -> current.rows.any { it.payload is RowPayload.DocumentBlockPayload } &&
                current.list.layoutInfo.visibleItemsInfo.size == current.rows.size && !current.follow.isFollowing } == true
        }
        compose.runOnIdle {
            val current = requireNotNull(state)
            assertTrue(current.scroll.hasNewer)
            assertFalse("Historical content fits in the actual viewport", current.list.canScrollForward)
            assertFalse(current.list.canScrollBackward)
        }
        val description = ApplicationProvider.getApplicationContext<Context>().getString(R.string.chat_scroll_to_bottom)
        compose.waitUntil(10_000) {
            compose.onAllNodesWithContentDescription(description, useUnmergedTree = true).fetchSemanticsNodes()
                .any { it.boundsInRoot.width > 0f && it.boundsInRoot.height > 0f }
        }
        assertEquals(1, compose.onAllNodesWithContentDescription(description, useUnmergedTree = true).fetchSemanticsNodes().size)
    }
}
