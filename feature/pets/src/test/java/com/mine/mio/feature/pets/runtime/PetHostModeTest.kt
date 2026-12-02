package com.mine.mio.feature.pets.runtime

import com.mine.mio.core.pets.engine.PetWindowSize
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class PetHostModeTest {
    @Test fun `resolvePetHost follows in-app and outside-app switches across foreground and background`() {
        assertEquals(PetHostMode.None, resolvePetHost(false, true, true, true, true))
        assertEquals(PetHostMode.InApp, resolvePetHost(true, true, true, false, false))
        assertEquals(PetHostMode.InApp, resolvePetHost(true, true, true, true, true))
        assertEquals(PetHostMode.None, resolvePetHost(true, true, false, true, true))
        assertEquals(PetHostMode.None, resolvePetHost(true, false, true, false, true))
        assertEquals(PetHostMode.Overlay, resolvePetHost(true, false, true, true, true))
        assertEquals(PetHostMode.Overlay, resolvePetHost(true, false, false, true, true))
        assertEquals(PetHostMode.None, resolvePetHost(true, false, true, true, false))
    }

    @Test fun `foreground tracker flips early on user leave hint and stays foreground without leave hint`() {
        val tracker = PetForegroundTracker()
        assertFalse(tracker.state.value.inForeground)

        tracker.onStart()
        tracker.onResume()
        tracker.onWindowFocusChanged(true)
        assertTrue(tracker.state.value.inForeground)
        assertTrue(tracker.state.value.windowFocused)

        tracker.onWindowFocusChanged(false)
        assertTrue(tracker.state.value.inForeground)

        tracker.onUserLeaveHint()
        assertFalse(tracker.state.value.inForeground)

        tracker.onResume()
        assertTrue(tracker.state.value.inForeground)

        tracker.onStop()
        assertFalse(tracker.state.value.inForeground)
        assertFalse(tracker.state.value.windowFocused)
    }

    @Test fun `host transition switches cleanly between in-app and overlay hosts`() {
        val size = PetWindowSize(260, 260)
        val inApp = PetHostRenderState(
            active = true, windowSize = size, inAppMounted = true, overlayMounted = false, targetHost = PetHostMode.InApp,
        )

        val toOverlay = transitionPetHost(inApp, PetHostMode.Overlay, active = true, windowFocused = false)
        assertFalse(toOverlay.nextState.inAppMounted)
        assertTrue(toOverlay.nextState.overlayMounted)
        assertTrue(toOverlay.markRunningNow)

        val resumeUnfocused = transitionPetHost(toOverlay.nextState, PetHostMode.InApp, active = true, windowFocused = false)
        assertFalse(resumeUnfocused.nextState.inAppMounted)
        assertTrue(resumeUnfocused.nextState.overlayMounted)

        val resumeFocused = transitionPetHost(resumeUnfocused.nextState, PetHostMode.InApp, active = true, windowFocused = true)
        assertTrue(resumeFocused.nextState.inAppMounted)
        assertFalse(resumeFocused.nextState.overlayMounted)
        assertTrue(resumeFocused.markRunningNow)

        val hidden = transitionPetHost(inApp, PetHostMode.None, active = true, windowFocused = false)
        assertFalse(hidden.nextState.inAppMounted)
        assertFalse(hidden.nextState.overlayMounted)
        assertTrue(hidden.markRunningNow)
    }
}
