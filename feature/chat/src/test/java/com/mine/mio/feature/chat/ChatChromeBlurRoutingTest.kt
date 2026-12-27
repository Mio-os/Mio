package com.mine.mio.feature.chat

import com.mine.mio.core.designsystem.theme.style.ChromeBlurTarget
import com.mine.mio.core.model.ChatBackgroundSettings
import com.mine.mio.core.model.NodeBackground
import com.mine.mio.feature.chat.background.hasActiveChatRichBackground
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatChromeBlurRoutingTest {

    @Test
    fun `backgroundOnly without rich background disables all blur sources`() {
        val routing = resolveChatBlurRouting(ChromeBlurTarget.BackgroundOnly, hasRichBackground = false)
        assertFalse(routing.backgroundSourceActive)
        assertFalse(routing.messageListChromeSourceActive)
        assertFalse(routing.bubbleHazeActive)
        assertEquals(ChatChromeHazeSource.None, routing.chromeHazeSource)
    }

    @Test
    fun `backgroundOnly with rich background samples background only`() {
        val routing = resolveChatBlurRouting(ChromeBlurTarget.BackgroundOnly, hasRichBackground = true)
        assertTrue(routing.backgroundSourceActive)
        assertFalse(routing.messageListChromeSourceActive)
        assertTrue(routing.bubbleHazeActive)
        assertEquals(ChatChromeHazeSource.BackgroundOnly, routing.chromeHazeSource)
    }

    @Test
    fun `liveContent activates isolated messageList chrome source regardless of background`() {
        for (hasRichBackground in listOf(false, true)) {
            val routing = resolveChatBlurRouting(ChromeBlurTarget.LiveContent, hasRichBackground)
            assertTrue(routing.backgroundSourceActive)
            assertTrue(routing.messageListChromeSourceActive)
            assertTrue(routing.bubbleHazeActive)
            assertEquals(ChatChromeHazeSource.LiveContent, routing.chromeHazeSource)
        }
    }

    @Test
    fun `none target disables all blur sources regardless of background`() {
        for (hasRichBackground in listOf(false, true)) {
            val routing = resolveChatBlurRouting(ChromeBlurTarget.None, hasRichBackground)
            assertFalse(routing.backgroundSourceActive)
            assertFalse(routing.messageListChromeSourceActive)
            assertFalse(routing.bubbleHazeActive)
            assertEquals(ChatChromeHazeSource.None, routing.chromeHazeSource)
        }
    }

    @Test
    fun `hasActiveChatRichBackground resolves local node and suspension states`() {
        val emptySettings = ChatBackgroundSettings(followNodeBackground = false)
        assertFalse(hasActiveChatRichBackground(emptySettings, NodeBackground(), isLandscape = false, suspendsWallpaper = false))

        val blankLocalImage = ChatBackgroundSettings(followNodeBackground = false, activeBackground = "   ")
        assertFalse(hasActiveChatRichBackground(blankLocalImage, NodeBackground(), isLandscape = false, suspendsWallpaper = false))

        val localGradient = ChatBackgroundSettings(followNodeBackground = false, useGradientBackground = true)
        assertTrue(hasActiveChatRichBackground(localGradient, NodeBackground(), isLandscape = false, suspendsWallpaper = false))
        assertFalse(hasActiveChatRichBackground(localGradient, NodeBackground(), isLandscape = false, suspendsWallpaper = true))

        val localImage = ChatBackgroundSettings(followNodeBackground = false, activeBackground = "/tmp/bg.jpg")
        assertTrue(hasActiveChatRichBackground(localImage, NodeBackground(), isLandscape = false, suspendsWallpaper = false))
        assertFalse(hasActiveChatRichBackground(localImage, NodeBackground(), isLandscape = false, suspendsWallpaper = true))

        val followNode = ChatBackgroundSettings(followNodeBackground = true)
        val nodeSolid = NodeBackground(mode = NodeBackground.MODE_SOLID, solidColor = "#112233")
        assertFalse(hasActiveChatRichBackground(followNode, nodeSolid, isLandscape = false, suspendsWallpaper = false))

        val nodeGradient = NodeBackground(mode = NodeBackground.MODE_GRADIENT)
        assertTrue(hasActiveChatRichBackground(followNode, nodeGradient, isLandscape = false, suspendsWallpaper = false))
        assertFalse(hasActiveChatRichBackground(followNode, nodeGradient, isLandscape = false, suspendsWallpaper = true))

        val nodeImage = NodeBackground(mode = NodeBackground.MODE_IMAGE, portraitPath = "/tmp/portrait.jpg")
        assertTrue(hasActiveChatRichBackground(followNode, nodeImage, isLandscape = false, suspendsWallpaper = false))
        assertTrue(hasActiveChatRichBackground(followNode, nodeImage, isLandscape = true, suspendsWallpaper = false))
        assertFalse(hasActiveChatRichBackground(followNode, nodeImage, isLandscape = false, suspendsWallpaper = true))

        val nodeEmptyImage = NodeBackground(mode = NodeBackground.MODE_IMAGE, portraitPath = " ", landscapePath = "")
        assertFalse(hasActiveChatRichBackground(followNode, nodeEmptyImage, isLandscape = false, suspendsWallpaper = false))
    }
}
