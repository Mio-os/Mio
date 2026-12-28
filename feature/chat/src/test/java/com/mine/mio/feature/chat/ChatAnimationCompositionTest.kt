package com.mine.mio.feature.chat

import androidx.compose.animation.core.InfiniteTransition
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.tooling.CompositionData
import androidx.compose.runtime.tooling.LocalInspectionTables
import androidx.compose.ui.FrameRateCategory
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.component.ShimmerBox
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.domain.api.MioApi
import com.mine.mio.core.domain.api.MioAssetPorts
import com.mine.mio.core.domain.api.MioMediaPorts
import com.mine.mio.core.model.AssistantHeaderDisplay
import com.mine.mio.core.model.ChatMessage
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.ChatRole
import com.mine.mio.feature.chat.background.MeshGradientBackground
import com.mine.mio.feature.chat.component.DayTrack
import com.mine.mio.feature.chat.composer.ComposerBar
import com.mine.mio.feature.chat.composer.ComposerBindings
import com.mine.mio.feature.chat.composer.ComposerDecorPill
import com.mine.mio.feature.chat.message.ChatMessageListTestTag
import com.mine.mio.feature.chat.message.MessageDisplayConfig
import com.mine.mio.feature.chat.message.MessageGenerationState
import com.mine.mio.feature.chat.message.MessageHeader
import com.mine.mio.feature.chat.message.MessageList
import com.mine.mio.feature.chat.message.resolveMessageListHighFrameRate
import kotlin.math.abs
import kotlin.math.roundToInt
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.core.context.startKoin
import org.koin.core.context.stopKoin
import org.koin.dsl.module
import org.robolectric.RobolectricTestRunner
import java.lang.reflect.Proxy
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
        mount("com.mine.mio.feature.chat.composer.ComposerDecorPill") {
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
        mount("com.mine.mio.feature.chat.message.AssistantHeaderAvatar") {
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
        mount("com.mine.mio.feature.chat.background.MeshGradientBackground") {
            MeshGradientBackground(Modifier.size(64.dp))
        }
        checkDrawOnly("blob_0_progress", "blob_1_progress", "blob_2_progress")
    }

    @Test fun shimmerProgressAdvancesWithoutRecomposingTheBox() {
        mount("com.mine.mio.core.designsystem.component.ShimmerBox") {
            ShimmerBox(Modifier.size(64.dp))
        }
        checkDrawOnly("shimmerProgress")
    }

    @Test fun dayThumbBreathesOnlyWhileActiveWithoutRecomposingTheThumb() {
        val active = mutableStateOf(false)
        mount("com.mine.mio.feature.chat.component.DayThumb") {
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

    @Test fun thinkingOnlyTurnDoesNotActivateHighFrameRateUntilBodyStreams() {
        compose.mainClock.autoAdvance = false
        val userMsg = ChatMessage("u1", ChatRole.User, listOf(ChatMessagePart.Text("开始推理")))
        var messages by mutableStateOf(
            listOf(
                userMsg,
                ChatMessage("a1", ChatRole.Assistant, listOf(ChatMessagePart.Thinking("纯思考阶段……", createdAt = 1_000L))),
            ),
        )
        var generating by mutableStateOf(true)
        compose.setContent {
            MioTheme {
                Box(Modifier.width(360.dp).height(640.dp)) {
                    MessageList(
                        messages = messages,
                        generation = MessageGenerationState(generating = generating),
                        innerPadding = PaddingValues(bottom = 80.dp),
                        sessionId = "s-arr-narrow",
                        config = MessageDisplayConfig(avatarSurge = false),
                    )
                }
            }
        }
        frames(6)

        fun collectPreferredFrameRateStrings(): List<String> {
            val listNode = compose.onNodeWithTag(ChatMessageListTestTag).fetchSemanticsNode()
            val hits = mutableListOf<String>()
            var cur: androidx.compose.ui.layout.LayoutInfo? = listNode.layoutInfo
            while (cur != null) {
                for (mi in cur.getModifierInfo()) {
                    val s = mi.modifier.toString()
                    if (s.contains("FrameRate", ignoreCase = true) || s.contains("frameRate", ignoreCase = true)) {
                        hits.add(s)
                    }
                }
                cur = cur.parentInfo
            }
            return hits
        }

        fun isHighFrameRate(modifiers: List<String>): Boolean =
            modifiers.any { it.contains("frameRate=-4.0") || it.contains("High") }

        val thinkingModifiers = collectPreferredFrameRateStrings()
        assertTrue("Expected preferredFrameRate modifier on MessageListBody host: $thinkingModifiers", thinkingModifiers.isNotEmpty())
        assertFalse(
            "Thinking-only turn without active body must NOT vote FrameRateCategory.High ($thinkingModifiers)",
            isHighFrameRate(thinkingModifiers),
        )

        // First body token arrives -> must immediately vote FrameRateCategory.High.
        compose.runOnIdle {
            messages = listOf(
                userMsg,
                ChatMessage(
                    "a1",
                    ChatRole.Assistant,
                    listOf(
                        ChatMessagePart.Thinking("纯思考阶段……", createdAt = 1_000L, finishedAt = 2_000L),
                        ChatMessagePart.Text("正文开始流式吐字"),
                    ),
                ),
            )
        }
        frames(4)
        val bodyModifiers = collectPreferredFrameRateStrings()
        assertTrue(
            "Active streaming body must vote FrameRateCategory.High ($bodyModifiers)",
            isHighFrameRate(bodyModifiers),
        )

        // Generation settles -> must release back to Default.
        compose.runOnIdle { generating = false }
        frames(4)
        val settledModifiers = collectPreferredFrameRateStrings()
        assertFalse(
            "Settled idle feed must release FrameRateCategory.High ($settledModifiers)",
            isHighFrameRate(settledModifiers),
        )
        // Pure contract guard: scrolling still requests High even when not body-streaming.
        assertTrue(resolveMessageListHighFrameRate(bodyStreaming = false, isScrollInProgress = true))
        assertTrue(resolveMessageListHighFrameRate(bodyStreaming = true, isScrollInProgress = false))
        assertFalse(resolveMessageListHighFrameRate(bodyStreaming = false, isScrollInProgress = false))
    }

    private inline fun <reified T : Any> stubInterface(): T =
        Proxy.newProxyInstance(T::class.java.classLoader, arrayOf(T::class.java)) { _, _, _ -> null } as T

    @Test fun composerBarDecouplesOffscreenSurfaceFromInteractiveForegroundAndHandlesInput() {
        compose.mainClock.autoAdvance = false
        val stubAssets = MioAssetPorts(
            workEnvs = stubInterface(),
            workspaces = stubInterface(),
            workEnvFiles = stubInterface(),
            knowledgeBases = stubInterface(),
            knowledgeIndex = stubInterface(),
            memory = stubInterface(),
            presets = stubInterface(),
            regexes = stubInterface(),
            regexGroups = stubInterface(),
            skills = stubInterface(),
            attachments = stubInterface(),
            nodeFiles = stubInterface(),
        )
        val stubMedia = MioMediaPorts(
            library = stubInterface(),
            voiceProfiles = stubInterface(),
            asr = stubInterface(),
            tts = stubInterface(),
            geminiVoices = stubInterface(),
            advancedImageProfiles = stubInterface(),
            videoProfiles = stubInterface(),
            imageGeneration = stubInterface(),
            advancedImageGeneration = stubInterface(),
            comfyDefinitions = stubInterface(),
            comfyProfileTest = stubInterface(),
            comfyImageJobs = stubInterface(),
            videoGeneration = stubInterface(),
        )
        val stubMioApi = Proxy.newProxyInstance(
            MioApi::class.java.classLoader,
            arrayOf(MioApi::class.java),
        ) { _, method, _ ->
            when (method.name) {
                "getAssets" -> stubAssets
                "getMedia" -> stubMedia
                else -> null
            }
        } as MioApi

        stopKoin()
        startKoin { modules(module { single<MioApi> { stubMioApi } }) }
        try {
            var draft by mutableStateOf("")
            var sendClicks = 0
            compose.setContent {
                MioTheme {
                    Box(Modifier.width(393.dp).height(400.dp)) {
                        ComposerBar(
                            draft = draft,
                            generating = true,
                            awaitingFirstToken = false,
                            bindings = ComposerBindings(
                                onDraftChange = { draft = it },
                                onSendClick = { sendClicks++ },
                            ),
                        )
                    }
                }
            }
            frames(6)

            // Neither mio_chat_input nor mio_chat_decor_pill may live under a BlockGraphicsLayerElement
            // (CompositingStrategy.Offscreen) ancestor inside ComposerBubbleColumn; Offscreen belongs exclusively
            // to the background glass/hole sibling layer.
            fun ancestorModifierNames(tag: String): List<String> {
                val node = compose.onNodeWithTag(tag).fetchSemanticsNode()
                val names = mutableListOf<String>()
                var cur = node.layoutInfo.parentInfo
                while (cur != null) {
                    for (mi in cur.getModifierInfo()) {
                        names.add(mi.modifier.javaClass.simpleName + ":" + mi.modifier.toString())
                    }
                    cur = cur.parentInfo
                }
                return names
            }

            val pillAncestors = ancestorModifierNames("mio_chat_decor_pill")
            assertFalse(
                "ComposerDecorPill must NOT sit under ComposerBubbleColumn's Offscreen BlockGraphicsLayerElement ($pillAncestors)",
                pillAncestors.any { it.startsWith("BlockGraphicsLayerElement:") },
            )
            val inputAncestors = ancestorModifierNames("mio_chat_input")
            assertFalse(
                "ComposerTextInput must NOT sit under ComposerBubbleColumn's Offscreen BlockGraphicsLayerElement ($inputAncestors)",
                inputAncestors.any { it.startsWith("BlockGraphicsLayerElement:") },
            )

            // Also verify the decoupled sibling background Box DOES still own BlockGraphicsLayerElement (prevents RF4 pass if Offscreen deleted).
            val bgModifiers = compose.onNodeWithTag("mio_chat_composer_surface").fetchSemanticsNode()
                .layoutInfo.getModifierInfo()
                .map { it.modifier.javaClass.simpleName }
            assertTrue(
                "ComposerBubbleColumn must still render its background Offscreen BlockGraphicsLayerElement sibling for drawDecorPillHole ($bgModifiers)",
                bgModifiers.contains("BlockGraphicsLayerElement"),
            )

            // Interactive input & pill remain responsive after decoupling.
            compose.onNodeWithTag("mio_chat_input").assertIsDisplayed().performTextInput("hello mio")
            frames(4)
            assertEquals("hello mio", draft)
            compose.onNodeWithTag("mio_chat_decor_pill").assertIsDisplayed().performClick()
            frames(4)
        } finally {
            stopKoin()
        }
    }
}
