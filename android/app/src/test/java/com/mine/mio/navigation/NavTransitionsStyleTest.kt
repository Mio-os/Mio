package com.mine.mio.navigation

import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import com.mine.mio.core.designsystem.theme.style.MotionParadigm
import com.mine.mio.core.designsystem.theme.style.StyleMotionTokens
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class NavTransitionsStyleTest {

    @Test
    fun instantParadigmAndReducedMotionReturnStrictNoneForAllTransitions() {
        val instantMotion = StyleMotionTokens(paradigm = MotionParadigm.Instant)
        val resolvedInstant = NavTransitions.resolve(instantMotion, reducedMotion = false)
        assertEquals(EnterTransition.None, resolvedInstant.push.targetContentEnter)
        assertEquals(ExitTransition.None, resolvedInstant.push.initialContentExit)
        assertEquals(EnterTransition.None, resolvedInstant.pop.targetContentEnter)
        assertEquals(ExitTransition.None, resolvedInstant.pop.initialContentExit)
        assertEquals(EnterTransition.None, resolvedInstant.fade.targetContentEnter)
        assertEquals(ExitTransition.None, resolvedInstant.fade.initialContentExit)

        val instantHomePush = NavTransitions.homePushFor(instantMotion, reducedMotion = false)
        val instantHomePop = NavTransitions.homePopFor(instantMotion, reducedMotion = false)
        assertEquals(EnterTransition.None, instantHomePush.targetContentEnter)
        assertEquals(ExitTransition.None, instantHomePush.initialContentExit)
        assertEquals(EnterTransition.None, instantHomePop.targetContentEnter)
        assertEquals(ExitTransition.None, instantHomePop.initialContentExit)

        val smoothMotion = StyleMotionTokens(paradigm = MotionParadigm.Smooth)
        val reducedResolved = NavTransitions.resolve(smoothMotion, reducedMotion = true)
        assertEquals(EnterTransition.None, reducedResolved.push.targetContentEnter)
        assertEquals(ExitTransition.None, reducedResolved.push.initialContentExit)
        assertEquals(EnterTransition.None, reducedResolved.pop.targetContentEnter)
        assertEquals(ExitTransition.None, reducedResolved.pop.initialContentExit)

        val reducedHomePush = NavTransitions.homePushFor(smoothMotion, reducedMotion = true)
        val reducedHomePop = NavTransitions.homePopFor(smoothMotion, reducedMotion = true)
        assertEquals(EnterTransition.None, reducedHomePush.targetContentEnter)
        assertEquals(ExitTransition.None, reducedHomePush.initialContentExit)
        assertEquals(EnterTransition.None, reducedHomePop.targetContentEnter)
        assertEquals(ExitTransition.None, reducedHomePop.initialContentExit)
    }

    @Test
    fun smoothAndExpressiveParadigmsPreserveStandardAndZoomCarrierTransitions() {
        for (paradigm in listOf(MotionParadigm.Smooth, MotionParadigm.Expressive)) {
            val motion = StyleMotionTokens(paradigm = paradigm)
            val resolved = NavTransitions.resolve(motion, reducedMotion = false)
            assertNotEquals(EnterTransition.None, resolved.push.targetContentEnter)
            assertNotEquals(ExitTransition.None, resolved.push.initialContentExit)
            assertNotEquals(EnterTransition.None, resolved.pop.targetContentEnter)
            assertNotEquals(ExitTransition.None, resolved.pop.initialContentExit)
            assertNotEquals(EnterTransition.None, resolved.fade.targetContentEnter)
            assertNotEquals(ExitTransition.None, resolved.fade.initialContentExit)
            assertEquals(NavTransitions.HomePush, NavTransitions.homePushFor(motion, reducedMotion = false))
            assertEquals(NavTransitions.HomePop, NavTransitions.homePopFor(motion, reducedMotion = false))
        }
    }
}
