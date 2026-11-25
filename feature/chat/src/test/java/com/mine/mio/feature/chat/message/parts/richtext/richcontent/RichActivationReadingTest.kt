package com.mine.mio.feature.chat.message.parts.richtext.richcontent

import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.createComposeRule
import com.mine.mio.feature.chat.message.FollowState
import com.mine.mio.feature.chat.message.ListAnchor
import com.mine.mio.feature.chat.message.ListTouchFlag
import com.mine.mio.feature.chat.message.LocalListAnchor
import com.mine.mio.feature.chat.message.MessageScrollController
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class RichActivationReadingTest {
    @get:Rule val compose = createComposeRule()

    @Test fun eachActivationEntersReadingButRecompositionKeepsANewerReturnIntent() {
        lateinit var scroll: MessageScrollController
        lateinit var activate: (RichActivationRequest) -> Unit
        var revision by mutableIntStateOf(0)
        var observedRevision = 0
        var readingStarts = 0
        val requests = mutableListOf<RichActivationRequest>()
        compose.setContent {
            val list = rememberLazyListState()
            val controller = remember { MessageScrollController(list, FollowState(24f, 12f), ListTouchFlag()) }
            val anchor = remember { ListAnchor(onRead = { readingStarts++; controller.read() }) }
            val open = remember {
                { request: RichActivationRequest ->
                    assertFalse("Reading intent must precede opening the external panel", controller.follow.isFollowing)
                    requests += request
                    Unit
                }
            }
            CompositionLocalProvider(LocalListAnchor provides anchor, LocalRichContentActivator provides open) {
                val callback = checkNotNull(rememberRichContentActivator())
                val currentRevision = revision
                SideEffect { scroll = controller; activate = callback; observedRevision = currentRevision }
            }
        }
        compose.waitForIdle()
        assertEquals(0, readingStarts)
        compose.runOnIdle { activate(RichActivationRequest.Html("first")) }
        assertEquals(1, readingStarts)
        assertEquals(1, requests.size)
        assertFalse(scroll.follow.isFollowing)

        compose.runOnIdle { scroll.requestBottom(); revision++ }
        compose.waitForIdle()
        assertEquals(1, observedRevision)
        assertEquals(1, readingStarts)
        assertTrue("An existing panel must not veto a newer return intent", scroll.follow.isFollowing)

        compose.runOnIdle { activate(RichActivationRequest.Html("second")) }
        assertEquals(2, readingStarts)
        assertEquals(2, requests.size)
        assertFalse(scroll.follow.isFollowing)
    }
}
