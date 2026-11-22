package com.mine.minechat.feature.pets.runtime

import com.mine.minechat.feature.pets.model.PetEnvelope
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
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

        // 权限弹窗出现：只丢焦点，不触发 onUserLeaveHint 也不触发 onStop → 应用内保持前台
        tracker.onWindowFocusChanged(false)
        assertTrue(tracker.state.value.inForeground)

        // 用户上滑回桌面：先收 onUserLeaveHint → 立即转后台，提前无缝交接给悬浮窗
        tracker.onUserLeaveHint()
        assertFalse(tracker.state.value.inForeground)

        // 用户中途取消手势返回应用：onResume 立即恢复前台
        tracker.onResume()
        assertTrue(tracker.state.value.inForeground)

        tracker.onStop()
        assertFalse(tracker.state.value.inForeground)
        assertFalse(tracker.state.value.windowFocused)
    }

    @Test fun `host handoff keeps previous surface mounted until next host draws first frame`() {
        val fit = PetEnvelope.WindowFit(300, 400, 1f, 0f, 0f)
        val inApp = PetHostRenderState(
            active = true, windowFit = fit, inAppMounted = true, overlayMounted = false, targetHost = PetHostMode.InApp,
        )

        val toOverlay = transitionPetHost(inApp, PetHostMode.Overlay, active = true, windowFocused = false)
        assertTrue(toOverlay.nextState.inAppMounted)
        assertTrue(toOverlay.nextState.overlayMounted)
        assertEquals(PetHostMode.Overlay, toOverlay.handoffTarget)

        val steadyOverlay = toOverlay.nextState.copy(inAppMounted = false)
        val resumeUnfocused = transitionPetHost(steadyOverlay, PetHostMode.InApp, active = true, windowFocused = false)
        assertFalse(resumeUnfocused.nextState.inAppMounted)
        assertTrue(resumeUnfocused.nextState.overlayMounted)
        assertNull(resumeUnfocused.handoffTarget)

        val resumeFocused = transitionPetHost(resumeUnfocused.nextState, PetHostMode.InApp, active = true, windowFocused = true)
        assertTrue(resumeFocused.nextState.inAppMounted)
        assertTrue(resumeFocused.nextState.overlayMounted)
        assertEquals(PetHostMode.InApp, resumeFocused.handoffTarget)

        val hidden = transitionPetHost(inApp, PetHostMode.None, active = true, windowFocused = false)
        assertFalse(hidden.nextState.inAppMounted)
        assertFalse(hidden.nextState.overlayMounted)
        assertTrue(hidden.markRunningNow)
    }
}
