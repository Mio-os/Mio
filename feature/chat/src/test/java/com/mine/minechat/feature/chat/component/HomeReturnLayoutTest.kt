package com.mine.minechat.feature.chat.component

import android.content.Context
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.flow.MutableStateFlow
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.domain.repository.SettingsRepository
import com.mine.minechat.core.model.ChatMessage
import com.mine.minechat.core.model.ChatMessagePart
import com.mine.minechat.core.model.ChatRole
import com.mine.minechat.core.model.RegexPlacement
import com.mine.minechat.core.model.RegexScript
import com.mine.minechat.core.model.MessageSource
import com.mine.minechat.core.repository.di.repositoryModule
import com.mine.minechat.feature.chat.LiveGeneration
import com.mine.minechat.feature.chat.message.DisplaySkinSnapshotStore
import com.mine.minechat.feature.chat.message.displaySkinHandle
import com.mine.minechat.feature.chat.ChatUiState
import com.mine.minechat.feature.chat.LruMap
import com.mine.minechat.feature.chat.message.MessageDisplayConfig
import com.mine.minechat.feature.chat.message.SavedScroll
import com.mine.minechat.feature.chat.message.SavedScrollStore
import com.mine.minechat.feature.chat.message.parts.richtext.FinalMarkdownCache
import com.mine.minechat.feature.chat.message.parts.richtext.FinalMarkdownDiskStore
import com.mine.minechat.feature.chat.message.parts.richtext.richcontent.RichContentHost
import com.mine.minechat.feature.chat.message.parts.richtext.richcontent.RichContentPreheat
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.koin.android.ext.koin.androidContext
import org.koin.core.context.startKoin
import org.koin.core.context.stopKoin
import org.koin.dsl.module
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w393dp-h800dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class HomeReturnLayoutTest {
    @get:Rule val compose = createComposeRule()
    @get:Rule val files = TemporaryFolder()

    @Test fun unchanged() = verify(Phase.Static)
    @Test fun runningWithoutNewText() = verify(Phase.PausedStream)
    @Test fun runningWithNewText() = verify(Phase.Growing)
    @Test fun finishesDuringReturn() = verify(Phase.Finishing)
    @Test fun finishesWithoutAnotherToken() = verify(Phase.QuietFinish)
    @Test fun finishedWhileAway() = verify(Phase.Finished)
    @Test fun waitingForFirstToken() = verify(Phase.Waiting)
    @Test fun receiptWakesParent() = verify(Phase.ReceiptRunning)
    @Test fun receiptAndParentFinished() = verify(Phase.ReceiptFinished)

    private enum class Phase { Static, Waiting, PausedStream, Growing, Finishing, QuietFinish, Finished, ReceiptRunning, ReceiptFinished }

    private fun verify(phase: Phase) {
        val context: Context = ApplicationProvider.getApplicationContext()
        startKoin {
            androidContext(context)
            modules(repositoryModule, module {
                single { FinalMarkdownCache(FinalMarkdownDiskStore(files.newFolder())) }
                single { RichContentPreheat(get<SettingsRepository>(), RichContentHost(context)) }
            })
        }
        try {
            runMatrix(phase)
        } finally {
            compose.mainClock.autoAdvance = true
            stopKoin()
        }
    }

    private fun runMatrix(phase: Phase) {
        val homeWindow = HomeChatWindow()
        val historySkin = displaySkinHandle(listOf(RegexScript("history", "history", findRegex = "/encoded block/g",
            replaceString = "historical block", placement = listOf(RegexPlacement.AI_OUTPUT), markdownOnly = true, minDepth = 2)),
            null, DisplaySkinSnapshotStore(files.newFolder()))
        var skinEnabled by mutableStateOf(false)
        val markdown = org.koin.core.context.GlobalContext.get().get<FinalMarkdownCache>()
        var mounted by mutableStateOf(false)
        val projection = MutableStateFlow(ChatUiState())
        val owner = object : LifecycleOwner {
            override val lifecycle = LifecycleRegistry.createUnsafe(this)
        }
        owner.lifecycle.currentState = Lifecycle.State.RESUMED
        var anchor: SavedScroll? = null
        val scroll = object : SavedScrollStore {
            override fun get(sessionId: String) = anchor
            override fun set(sessionId: String, value: SavedScroll) { anchor = value }
            override fun remove(sessionId: String) { anchor = null }
        }
        compose.mainClock.autoAdvance = false
        compose.setContent {
            MineChatTheme {
                val holder = rememberSaveableStateHolder()
                Box(Modifier.fillMaxSize()) {
                    if (mounted) holder.SaveableStateProvider(requireNotNull(projection.value.sessionId)) {
                        CompositionLocalProvider(LocalLifecycleOwner provides owner) {
                            val state by projection.collectAsStateWithLifecycle()
                            Box(Modifier.fillMaxSize().testTag("chat")) {
                                ChatSessionSwitcher(
                                    state, remember { LruMap(4) }, MessageDisplayConfig(avatarSurge = false),
                                    homeWindow = homeWindow, returning = remember { homeWindow.departure },
                                    skin = historySkin.takeIf { skinEnabled }, skinReady = true, macroEvaluator = null, savedScroll = scroll,
                                    onRegenerate = {}, onSwipeVersion = { _, _ -> }, onDeleteMessage = {},
                                    onEditMessage = { _, _ -> }, onLoadPage = {}, onWarmPages = {}, onJumpToLatest = {},
                                    innerPadding = PaddingValues(0.dp),
                                )
                            }
                        }
                    }
                }
            }
        }
        var caseId = phase.ordinal * 32
        for (useSkin in listOf(false, true))
        for (cold in listOf(true, false)) for (reading in listOf(false, true)) for (away in listOf(0L, 240L, 3000L, 60000L)) {
            val session = "$phase-$useSkin-$cold-$reading-$away"
            caseId++
            val history = (0..23).map { index ->
                val body = if (index == 6) (0..25).joinToString("\n\n") { if (useSkin) "encoded block $it" else "historical block $it" } else "history paragraph $index"
                row("h$index", body)
            }
            val before = phase in listOf(Phase.Waiting, Phase.PausedStream, Phase.Growing, Phase.Finishing, Phase.QuietFinish, Phase.Finished)
            val after = phase in listOf(Phase.Waiting, Phase.PausedStream, Phase.Growing, Phase.Finishing, Phase.QuietFinish, Phase.ReceiptRunning)
            val firstText = "original answer $caseId"
            val lastText = when (phase) {
                Phase.Static, Phase.Waiting -> "history paragraph 23"
                Phase.PausedStream, Phase.Finishing, Phase.QuietFinish -> firstText
                else -> "updated answer after Home"
            }
            val waiting = phase == Phase.Waiting
            val oldMessages = when {
                waiting -> history + ChatMessage("a", ChatRole.Assistant, emptyList())
                before -> history + row("a", firstText)
                else -> history
            }
            val receipt = phase == Phase.ReceiptRunning || phase == Phase.ReceiptFinished
            val currentBody = if (phase in listOf(Phase.Growing, Phase.Finished, Phase.ReceiptFinished, Phase.ReceiptRunning)) {
                "$firstText continued during Home\n\n**processed result $caseId**\n\n$lastText"
            } else lastText
            val currentMessages = when {
                waiting -> oldMessages
                phase == Phase.Static -> history
                receipt -> history + row("receipt", "child report").copy(role = ChatRole.User, source = MessageSource.SUBAGENT,
                    receiptPlacement = com.mine.minechat.core.model.ReceiptPlacement.NEW_RUN) +
                    row("a", currentBody)
                else -> history + row("a", currentBody)
            }
            val initial = ChatUiState(sessionId = session, coldSessionRestore = cold, messages = oldMessages,
                generating = before, awaitingFirstToken = waiting, liveReplyId = "a".takeIf { before })
            val initialAnchor = if (reading) SavedScroll("h6", 12,
                com.mine.minechat.feature.chat.message.SavedBodyBlock(0, 13, 12, 393, 1f, 2f)) else SavedScroll.Bottom
            compose.runOnIdle {
                skinEnabled = useSkin
                anchor = initialAnchor
                projection.value = initial
                owner.lifecycle.currentState = Lifecycle.State.RESUMED
                mounted = true
            }
            val departureText = if (reading) "historical block 13" else if (before && !waiting) firstText else "history paragraph 23"
            compose.waitUntil(15_000) { frame(); bounds(departureText) != null }
            repeat(20) { frame() }
            val oldBounds = bounds(departureText)!!
            compose.runOnIdle {
                homeWindow.leave(session)
                owner.lifecycle.currentState = Lifecycle.State.CREATED
                mounted = false
            }
            frame()
            assertTrue("Chat must have left composition", compose.onAllNodesWithTag("chat").fetchSemanticsNodes().isEmpty())
            if (receipt || phase == Phase.Finished) {
                val settled = if (after) currentMessages.dropLast(1) else currentMessages
                val live = if (after) LiveGeneration("a", session, parts = currentMessages.last().parts) else null
                kotlinx.coroutines.runBlocking { requireNotNull(homeWindow.departure).prepareTimeline(settled, 0, markdown, live) }
            }
            val halfway = away / 2
            if (halfway > 0) compose.mainClock.advanceTimeBy(halfway, ignoreFrameDuration = true)
            projection.value = initial.copy(messages = currentMessages, generating = after, liveReplyId = "a".takeIf { after })
            if (halfway > 0) compose.mainClock.advanceTimeBy(away - halfway, ignoreFrameDuration = true)
            val reentryNanos = System.nanoTime()
            compose.runOnIdle {
                owner.lifecycle.currentState = Lifecycle.State.STARTED
                mounted = true
            }
            val target = if (reading) departureText else lastText
            val start = compose.mainClock.currentTime
            frame()
            val first = bounds(target)
            val hostFirstMicros = (System.nanoTime() - reentryNanos) / 1_000
            assertNotNull("first placed frame $session text=$target", first)
            val firstBounds = requireNotNull(first)
            if (receipt && !reading) {
                val trigger = ApplicationProvider.getApplicationContext<Context>()
                    .getString(com.mine.minechat.feature.chat.R.string.event_trigger_subagent_new_run)
                assertNotNull("subagent receipt on first frame $session", bounds(trigger))
            }
            if (reading || phase == Phase.Static || phase == Phase.PausedStream) {
                assertEquals("departure bounds $session", oldBounds, firstBounds)
            }
            if (target != firstText && before && !reading) assertEquals(null, bounds(firstText))
            val firstMillis = compose.mainClock.currentTime - start
            val eventFrame = when (away) {
                0L -> 1
                240L -> 7
                else -> 15
            }
            val nextText = "new foreground text $caseId"
            var advanced = false
            var priorTop = firstBounds.top
            var maxReverse = 0f
            var largestUpStep = 0f
            fun observeAppend(): Boolean {
                val old = bounds(target)
                val next = bounds(nextText)
                if (old != null) {
                    val step = priorTop - old.top
                    if (waiting && step > 20f) assertTrue("waiting row moved separately from first token $session step=$step prev=$priorTop next=$next old=$old advanced=$advanced", !advanced && next != null)
                    largestUpStep = maxOf(largestUpStep, step)
                    if (!waiting) assertTrue("existing text jumped $largestUpStep px $session", largestUpStep <= 20f)
                    maxReverse = maxOf(maxReverse, old.top - priorTop)
                    assertTrue("old row bounced down $maxReverse px $session", maxReverse <= 2f)
                    priorTop = minOf(priorTop, old.top)
                }
                if (advanced) assertNotNull("new text regressed $session", next)
                if (next != null) advanced = true
                if (!advanced) assertNotNull("reply disappeared during append $session", old)
                return advanced
            }
            repeat(20) { index ->
                if (index == 15) compose.runOnIdle { owner.lifecycle.currentState = Lifecycle.State.RESUMED }
                if (after && index == eventFrame) compose.runOnIdle {
                    val finished = phase == Phase.Finishing || phase == Phase.QuietFinish
                    val messages = if (phase == Phase.QuietFinish) currentMessages else
                        currentMessages.dropLast(1) + row("a", if (waiting) nextText else "$currentBody\n\n$nextText")
                    projection.value = projection.value.copy(messages = messages,
                        awaitingFirstToken = false, generating = !finished, liveReplyId = "a".takeUnless { finished })
                }
                frame()
                if (reading || !after || index < eventFrame) {
                    assertEquals("frame $index $session", firstBounds, bounds(target))
                } else {
                    observeAppend()
                }
            }
            if (after && !reading && phase != Phase.QuietFinish && !advanced) {
                // Markdown parsing uses a real Default dispatcher outside the Compose test clock.
                // Observe every intervening frame until that independent append is placed.
                compose.waitUntil(5_000) {
                    frame()
                    observeAppend()
                }
                repeat(3) { frame(); assertNotNull("new foreground text regressed $session", bounds(nextText)) }
            }
            println("HOME_RETURN phase=$phase awayMs=$away skin=$useSkin cold=$cold reading=$reading firstMs=$firstMillis hostFirstUs=$hostFirstMicros " +
                "generating=$after top=${firstBounds.top} bottom=${firstBounds.bottom} maxReversePx=$maxReverse maxUpStepPx=$largestUpStep")
            compose.runOnIdle { homeWindow.returned(); mounted = false }
            frame()
        }
    }

    private fun bounds(text: String): Rect? = compose.onAllNodesWithText(text, useUnmergedTree = true)
        .fetchSemanticsNodes().filter { node -> generateSequence(node.layoutInfo) { it.parentInfo }.all { it.isPlaced } }
        .map { it.boundsInRoot }.singleOrNull { it.width > 0f && it.height > 0f }

    private fun frame() {
        compose.runOnUiThread { Snapshot.sendApplyNotifications() }
        compose.mainClock.advanceTimeByFrame()
        compose.waitForIdle()
    }

    private fun row(id: String, text: String) = ChatMessage(id, ChatRole.Assistant, listOf(ChatMessagePart.Text(text)))
}
