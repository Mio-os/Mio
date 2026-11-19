package com.mine.minechat.feature.chat

import androidx.compose.animation.core.InfiniteTransition
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Composer
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.CompositionTracer
import androidx.compose.runtime.InternalComposeApi
import androidx.compose.runtime.InternalComposeTracingApi
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.currentComposer
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.tooling.CompositionData
import androidx.compose.runtime.tooling.LocalInspectionTables
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.unit.dp
import com.mine.minechat.core.designsystem.component.ShimmerBox
import com.mine.minechat.feature.chat.background.MeshGradientBackground
import com.mine.minechat.feature.chat.component.DayTrack
import com.mine.minechat.feature.chat.composer.ComposerDecorPill
import com.mine.minechat.feature.chat.message.rememberAvatarSurgeShape
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
@OptIn(InternalComposeTracingApi::class, InternalComposeApi::class)
class ChatAnimationCompositionTest {
    @get:Rule val compose = createComposeRule()
    private val tables = mutableSetOf<CompositionData>()
    private var calls = 0

    @After fun releaseTracer() { Composer.setTracer(null) }

    private fun mount(function: String, content: @Composable () -> Unit) {
        compose.mainClock.autoAdvance = false
        Composer.setTracer(object : CompositionTracer {
            override fun isTraceInProgress() = true
            override fun traceEventEnd() = Unit
            override fun traceEventStart(key: Int, dirty1: Int, dirty2: Int, info: String) {
                if (info.startsWith("$function (")) calls++
            }
        })
        compose.setContent {
            tables.add(currentComposer.compositionData)
            CompositionLocalProvider(LocalInspectionTables provides tables) { content() }
        }
        frames(4)
        assertTrue("Missing composition trace for $function", calls > 0)
    }

    private fun frames(count: Int) {
        repeat(count) {
            compose.mainClock.advanceTimeByFrame()
            compose.waitForIdle()
        }
    }

    private fun channels(): Map<String, Float> = compose.runOnIdle {
        val transitions = mutableSetOf<InfiniteTransition>()
        fun collect(table: CompositionData) {
            for (group in table.compositionGroups) {
                group.data.filterIsInstanceTo(transitions)
                collect(group)
            }
        }
        tables.forEach(::collect)
        val animations = transitions.flatMap { it.animations }
        val values = animations.associate { it.label to (it.value as Float) }
        assertEquals("Duplicate animation channels", animations.size, values.size)
        values
    }

    private fun checkDrawOnly(vararg labels: String) {
        val before = channels()
        assertEquals("Active channels at ${compose.mainClock.currentTime}ms, calls=$calls, tables=${tables.size}", labels.toSet(), before.keys)
        val baseline = calls
        frames(23)
        val after = channels()
        labels.forEach { assertNotEquals(it, before.getValue(it), after.getValue(it)) }
        assertEquals("Animation alone re-entered the component", baseline, calls)
    }

    @Test fun pillOnlyRunsTheChannelForTheCurrentPhase() {
        val generating = mutableStateOf(false)
        val waiting = mutableStateOf(true)
        val enabled = mutableStateOf(true)
        mount("com.mine.minechat.feature.chat.composer.ComposerDecorPill") {
            ComposerDecorPill({}, {}, {}, {}, enabled.value, generating.value, waiting.value, null, null)
        }
        checkDrawOnly()
        compose.runOnIdle { generating.value = true }
        frames(4)
        checkDrawOnly("pill-pulse")
        compose.runOnIdle { waiting.value = false }
        frames(4)
        checkDrawOnly("pill-spin")
        compose.runOnIdle { enabled.value = false }
        frames(4)
        checkDrawOnly()
        compose.runOnIdle { generating.value = false; enabled.value = true }
        frames(4)
        checkDrawOnly()
    }

    @Test fun staticAvatarsStayIdleAndSurgingAvatarReusesShapesAcrossRotations() {
        val live = mutableStateOf(false)
        val samples = mutableListOf<Shape>()
        mount("com.mine.minechat.feature.chat.message.rememberAvatarSurgeShape") {
            repeat(5) { check(rememberAvatarSurgeShape(false) === CircleShape) }
            val shape = rememberAvatarSurgeShape(live.value)
            SideEffect { samples.add(shape) }
        }
        checkDrawOnly()
        compose.runOnIdle { live.value = true }
        frames(4)
        assertEquals(setOf("avatarSurgeAngle"), channels().keys)
        val start = channels().getValue("avatarSurgeAngle")
        samples.clear()
        frames(23)
        assertNotEquals(start, channels().getValue("avatarSurgeAngle"))
        frames(457)
        val distinct = java.util.Collections.newSetFromMap(java.util.IdentityHashMap<Shape, Boolean>())
        distinct.addAll(samples)
        assertTrue("Shape instances: ${distinct.size}", distinct.size <= 360)
        println("Avatar: ${samples.size} committed samples, ${distinct.size} distinct Shape instances")
        compose.runOnIdle { live.value = false }
        frames(4)
        checkDrawOnly()
        assertSame(CircleShape, samples.last())
    }

    @Test fun meshProgressAdvancesWithoutRecomposingTheBackground() {
        mount("com.mine.minechat.feature.chat.background.MeshGradientBackground") {
            MeshGradientBackground(Modifier.size(64.dp))
        }
        checkDrawOnly("blob_0_progress", "blob_1_progress", "blob_2_progress")
    }

    @Test fun shimmerProgressAdvancesWithoutRecomposingTheBox() {
        mount("com.mine.minechat.core.designsystem.component.ShimmerBox") {
            ShimmerBox(Modifier.size(64.dp))
        }
        checkDrawOnly("shimmerProgress")
    }

    @Test fun dayThumbBreathesOnlyWhileActiveWithoutRecomposingTheThumb() {
        val active = mutableStateOf(false)
        mount("com.mine.minechat.feature.chat.component.DayThumb") {
            Box(Modifier.size(160.dp)) { DayTrack(0.4f, false, active.value, "12:00") }
        }
        frames(120)
        checkDrawOnly()
        compose.runOnIdle { active.value = true }
        frames(4)
        checkDrawOnly("breathScale", "breathAlpha")
        compose.runOnIdle { active.value = false }
        frames(4)
        checkDrawOnly()
    }
}
