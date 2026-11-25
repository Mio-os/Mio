package com.mine.mio.feature.chat.message.parts

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.model.ChatMessagePart
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ProcessStepExpansionTest {
    @get:Rule val compose = createComposeRule()
    private val thinking = mutableStateOf(true)
    private val tool = mutableStateOf(true)
    private var mounted by mutableStateOf(true)
    private var outerExpanded by mutableStateOf(true)

    @Test fun pageSeedRestoresRealThinkingAndToolDetailsAfterColdRemount() {
        mountRows()
        awaitDetails(think = true, tool = true)
        compose.runOnIdle { mounted = false }
        compose.waitForIdle()
        assertFalse(hasText(Thought))
        assertFalse(hasText(Result))
        compose.runOnIdle {
            assertTrue(thinking.value)
            assertTrue(tool.value)
            mounted = true
        }
        awaitDetails(think = true, tool = true)
    }

    @Test fun innerStepStateRemainsIndependentOfNeighbourAndOuterProcessFold() {
        mountRows()
        awaitDetails(think = true, tool = true)
        compose.runOnIdle { tool.value = false }
        compose.mainClock.advanceTimeBy(1200)
        awaitDetails(think = true, tool = false)
        compose.runOnIdle { outerExpanded = false }
        compose.waitForIdle()
        compose.runOnIdle {
            assertTrue(thinking.value)
            assertFalse(tool.value)
            outerExpanded = true
        }
        awaitDetails(think = true, tool = false)
    }

    @Test fun suppliedOwnerIsUsedDirectlyAndStandaloneDefaultsAreIndependent() {
        val external = mutableStateOf(true)
        lateinit var supplied: MutableState<Boolean>
        lateinit var first: MutableState<Boolean>
        lateinit var second: MutableState<Boolean>
        compose.setContent {
            Column {
                CompositionLocalProvider(LocalProcessStepExpansion provides external) {
                    val state = rememberProcessStepExpansion()
                    SideEffect { supplied = state }
                }
                key("one") {
                    val state = rememberProcessStepExpansion()
                    SideEffect { first = state }
                }
                key("two") {
                    val state = rememberProcessStepExpansion()
                    SideEffect { second = state }
                }
            }
        }
        compose.runOnIdle {
            assertSame(external, supplied)
            assertFalse(first.value)
            assertFalse(second.value)
            first.value = true
            external.value = false
        }
        compose.runOnIdle {
            assertTrue(first.value)
            assertFalse(second.value)
            assertFalse(supplied.value)
        }
    }

    private fun mountRows() {
        compose.setContent {
            MioTheme {
                Column(Modifier.width(360.dp)) {
                    if (mounted && outerExpanded) {
                        key("thought") {
                            CompositionLocalProvider(LocalProcessStepExpansion provides thinking) {
                                FoldStepItem(ChainStep.Think(ChatMessagePart.Thinking(Thought, finishedAt = 1)))
                            }
                        }
                        key("tool") {
                            CompositionLocalProvider(LocalProcessStepExpansion provides tool) {
                                FoldStepItem(ChainStep.Tool(ChatMessagePart.Tool("plain_tool", Result, toolCallId = "restored"), emptyList()))
                            }
                        }
                    }
                }
            }
        }
    }

    private fun awaitDetails(think: Boolean, tool: Boolean) {
        compose.waitUntil(10_000) { hasText(Thought) == think && hasText(Result) == tool }
    }

    private fun hasText(text: String) = compose.onAllNodesWithText(text, substring = true, useUnmergedTree = true)
        .fetchSemanticsNodes().any { it.layoutInfo.isPlaced && it.boundsInRoot.height > 0f }

    private companion object {
        const val Thought = "RESTORED_THINKING_DETAIL"
        const val Result = "RESTORED_TOOL_DETAIL"
    }
}
