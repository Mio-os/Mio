package com.mine.mio.feature.chat.message.parts.richtext

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.unit.dp
import com.mine.mio.core.contentui.render.MarkdownDocumentBlock
import com.mine.mio.core.contentui.render.parseToArtifactCached
import com.mine.mio.core.designsystem.theme.MioTheme
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w393dp-h800dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class NestedListIndentLayoutTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun deepNestedListsPreserveReadableWidthWithoutSingleCharWrapping() {
        val markdown = """
            - Level 1 item
              - Level 2 item
                1. Level 3 ordered item
                   - Level 4 item
                     1. Level 5 ordered item
                        - Level 6 item should stay wide and readable
                          - Level 7 item should also stay wide and readable
        """.trimIndent()
        val artifact = parseToArtifactCached(markdown, latex = false)
        compose.setContent {
            MioTheme {
                Box(Modifier.width(340.dp)) {
                    Column {
                        artifact.blocks.forEach { MarkdownDocumentBlock(it, hazeState = null, htmlEnabled = true) }
                    }
                }
            }
        }
        compose.waitUntil(10000) {
            listOf("Level 6 item should stay wide and readable", "Level 7 item should also stay wide and readable").all { text ->
                compose.onAllNodesWithText(text).fetchSemanticsNodes().any { it.size.height > 0 }
            }
        }
        val level6 = compose.onNodeWithText("Level 6 item should stay wide and readable").fetchSemanticsNode().boundsInRoot
        val level7 = compose.onNodeWithText("Level 7 item should also stay wide and readable").fetchSemanticsNode().boundsInRoot
        // In 340dp (680px at xhdpi), linear + capped indent must leave >= 360px (180dp) width even at level 6-7.
        assertTrue("Level 6 text width collapsed: ${level6.width}px (left=${level6.left}px)", level6.width >= 360f)
        assertTrue("Level 7 text width collapsed: ${level7.width}px (left=${level7.left}px)", level7.width >= 360f)
        assertTrue("Level 6 height exploded into vertical single-char lines: ${level6.height}px", level6.height <= 120f)
    }
}
