package com.mine.minechat.feature.chat

import androidx.compose.animation.core.InfiniteTransition
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.material3.toShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Composer
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.CompositionTracer
import androidx.compose.runtime.InternalComposeApi
import androidx.compose.runtime.InternalComposeTracingApi
import androidx.compose.runtime.MutableIntState
import androidx.compose.runtime.State
import androidx.compose.runtime.currentComposer
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.tooling.CompositionData
import androidx.compose.runtime.tooling.LocalInspectionTables
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.mine.minechat.core.designsystem.component.ShimmerBox
import com.mine.minechat.core.model.AssistantHeaderDisplay
import com.mine.minechat.feature.chat.background.MeshGradientBackground
import com.mine.minechat.feature.chat.component.DayTrack
import com.mine.minechat.feature.chat.composer.ComposerDecorPill
import com.mine.minechat.feature.chat.message.MessageDisplayConfig
import com.mine.minechat.feature.chat.message.MessageHeader
import kotlin.math.abs
import kotlin.math.roundToInt
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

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

    private fun animationStates(): Map<String, State<*>> = compose.runOnIdle {
        val transitions = mutableSetOf<InfiniteTransition>()
        fun collect(table: CompositionData) {
            for (group in table.compositionGroups) {
                group.data.filterIsInstanceTo(transitions)
                collect(group)
            }
        }
        tables.forEach(::collect)
        val animations = transitions.flatMap { it.animations }
        val states = animations.associateBy { it.label }
        assertEquals("Duplicate animation channels", animations.size, states.size)
        states
    }

    private fun channels() = animationStates().mapValues { (_, state) -> state.value as Float }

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

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun generatingAvatarRotatesOnlyItsSixLobedOutlineWithoutRecomposing() {
        val live = mutableStateOf(false)
        val referenceAngle = mutableIntStateOf(0)
        val assistant = MessageDisplayConfig(assistantName = "F", dateTime = false)
        val model = assistant.copy(assistantHeader = AssistantHeaderDisplay.Model, modelName = "F")
        val selected = mutableStateOf(assistant)
        val colors = lightColorScheme(surfaceBright = Color.White, onSurface = Color.Black)
        mount("com.mine.minechat.feature.chat.message.AssistantHeaderAvatar") {
            CompositionLocalProvider(LocalDensity provides Density(2f)) {
                MaterialTheme(colorScheme = colors) {
                    Column {
                        repeat(5) { MessageHeader(isUser = false, config = assistant, createdAt = 0) }
                        Box(Modifier.size(32.dp).graphicsLayer().background(Color.Magenta).testTag("avatar")) {
                            MessageHeader(isUser = false, config = selected.value, createdAt = 0, surging = live.value)
                        }
                        Box(Modifier.size(32.dp).background(Color.Magenta).testTag("reference")) {
                            val cookie = MaterialShapes.Cookie6Sided.toShape(referenceAngle.intValue)
                            Box(Modifier.size(32.dp).clip(cookie).background(Color.White))
                        }
                    }
                }
            }
        }
        for (config in listOf(assistant, model)) {
            compose.runOnIdle { selected.value = config }
            frames(4)
            checkDrawOnly()
            val idle = avatarPixels("avatar")
            assertTrue("Missing asymmetric F glyph", idle.ink.isNotEmpty())
            compose.runOnIdle { live.value = true }
            frames(4)
            verifyAvatarRotation(idle, referenceAngle)
            compose.runOnIdle { live.value = false }
            frames(4)
            checkDrawOnly()
            assertEquals("Static avatar after generation", idle, avatarPixels("avatar"))
        }
    }

    private fun verifyAvatarRotation(idle: AvatarPixels, referenceAngle: MutableIntState) {
        val states = animationStates()
        assertEquals(setOf("avatarSurgeAngle"), states.keys)
        val rotation = states.getValue("avatarSurgeAngle")
        val startAngle = rotation.value as Float
        val startTime = compose.mainClock.currentTime
        val baseline = calls
        val outlines = mutableSetOf<Set<Int>>()
        fun advanceFrame() {
            frames(1)
            val angle = rotation.value as Float
            val elapsed = compose.mainClock.currentTime - startTime
            val expectedAngle = (startAngle + elapsed * 360f / 3000f) % 360f
            assertEquals("Angular error at ${elapsed}ms", 0f, abs((angle - expectedAngle + 540f) % 360f - 180f), .1f)
        }
        repeat(10) {
            repeat(47) { advanceFrame() }
            val angle = rotation.value as Float
            val avatar = avatarPixels("avatar")
            assertEquals("F glyph moved at ${angle}°", idle.ink, avatar.ink)
            outlines.add(avatar.outline)

            compose.runOnIdle { referenceAngle.intValue = angle.roundToInt() }
            advanceFrame()
            val reference = avatarPixels("reference")
            val difference = (avatar.outline - reference.outline).size + (reference.outline - avatar.outline).size
            assertTrue("Wrong contour at ${angle}° ($difference pixels)", difference <= avatar.area / 50)
        }
        assertTrue("Outline remained stationary", outlines.size > 1)
        assertEquals("Avatar recompositions over 480 frames", 0, calls - baseline)
    }

    private data class AvatarPixels(val area: Int, val outline: Set<Int>, val ink: Set<Int>)

    private fun avatarPixels(tag: String): AvatarPixels {
        val pixels = compose.onNodeWithTag(tag).captureToImage().toPixelMap()
        val outline = mutableSetOf<Int>()
        val ink = mutableSetOf<Int>()
        for (y in 0 until pixels.height) for (x in 0 until pixels.width) {
            val color = pixels[x, y]
            val index = y * pixels.width + x
            if (color.red - color.green < .5f) outline.add(index)
            if (color.red < .25f && color.blue < .25f) ink.add(index)
        }
        return AvatarPixels(pixels.width * pixels.height, outline, ink)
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
