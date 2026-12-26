package com.mine.mio.infra

import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ColdStartSplashBudgetTest {

    @Test
    fun `warm launch uses 600ms cap and releases as soon as coldStartReady is true without waiting for cold prep`() {
        val deadlineMs = ColdStartBootstrapCoordinator.WARM_SPLASH_MAX_MS

        assertTrue(
            resolveSplashKeepOnScreen(
                coldStartReady = false,
                nonDrawPrepReady = true,
                nowMs = 100L,
                deadlineMs = deadlineMs,
            ),
        )
        assertTrue(
            resolveSplashKeepOnScreen(
                coldStartReady = false,
                nonDrawPrepReady = true,
                nowMs = 599L,
                deadlineMs = deadlineMs,
            ),
        )
        assertFalse(
            resolveSplashKeepOnScreen(
                coldStartReady = true,
                nonDrawPrepReady = true,
                nowMs = 100L,
                deadlineMs = deadlineMs,
            ),
        )
        assertFalse(
            resolveSplashKeepOnScreen(
                coldStartReady = false,
                nonDrawPrepReady = true,
                nowMs = 600L,
                deadlineMs = deadlineMs,
            ),
        )
    }

    @Test
    fun `cold launch stays held while nonDrawPrepReady is false before 1200ms deadline and releases once both ready`() {
        val deadlineMs = ColdStartBootstrapCoordinator.COLD_SPLASH_MAX_MS

        assertTrue(
            resolveSplashKeepOnScreen(
                coldStartReady = true,
                nonDrawPrepReady = false,
                nowMs = 700L,
                deadlineMs = deadlineMs,
            ),
        )
        assertTrue(
            resolveSplashKeepOnScreen(
                coldStartReady = false,
                nonDrawPrepReady = true,
                nowMs = 700L,
                deadlineMs = deadlineMs,
            ),
        )
        assertFalse(
            resolveSplashKeepOnScreen(
                coldStartReady = true,
                nonDrawPrepReady = true,
                nowMs = 700L,
                deadlineMs = deadlineMs,
            ),
        )
    }

    @Test
    fun `hard timeout releases splash at deadlineMs even when nonDrawPrepReady or coldStartReady stalls forever`() {
        val deadlineMs = ColdStartBootstrapCoordinator.COLD_SPLASH_MAX_MS

        assertFalse(
            resolveSplashKeepOnScreen(
                coldStartReady = false,
                nonDrawPrepReady = false,
                nowMs = 1200L,
                deadlineMs = deadlineMs,
            ),
        )
        assertFalse(
            resolveSplashKeepOnScreen(
                coldStartReady = true,
                nonDrawPrepReady = false,
                nowMs = 1200L,
                deadlineMs = deadlineMs,
            ),
        )
        assertFalse(
            resolveSplashKeepOnScreen(
                coldStartReady = false,
                nonDrawPrepReady = true,
                nowMs = 1500L,
                deadlineMs = deadlineMs,
            ),
        )
    }
}
