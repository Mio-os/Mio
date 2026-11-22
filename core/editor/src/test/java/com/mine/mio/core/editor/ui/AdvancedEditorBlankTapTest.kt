package com.mine.mio.core.editor.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.click
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.text.TextRange
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.editor.doc.EditorDocument
import com.mine.mio.core.editor.format.FileKind
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

// 全局文本编辑器空白区点击回归（Robolectric / JVM）：
// 覆盖单行短文点击下方空白处自动聚焦文末、空文档点击聚焦、以及只读文档不抢焦点。
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class AdvancedEditorBlankTapTest {

    @get:Rule
    val compose = createComposeRule()

    @Test
    fun `单行文档点击下方空白处自动聚焦并将光标落到文末`() {
        val doc = EditorDocument.of("第一行内容")
        compose.setContent {
            MioTheme {
                AdvancedEditorPage(
                    state = AdvancedEditorUiState(
                        loading = false,
                        document = doc,
                        title = "notes.md",
                        kind = FileKind.Text,
                        lineCount = doc.lineCount,
                        charCount = doc.length,
                    ),
                    onBack = {},
                    onSave = {},
                    onCommitBlock = { from, to, text -> doc.replaceBlock(from, to, text) },
                )
            }
        }
        compose.waitForIdle()

        val blockNode = compose.onNodeWithText("第一行内容")
        blockNode.assertIsNotFocused()

        // 点击页面下方远离文本行的大片空白处（左侧下方）
        compose.onAllNodes(isRoot())[0].performTouchInput {
            click(Offset(width * 0.15f, height * 0.72f))
        }
        compose.waitForIdle()

        blockNode.assertIsFocused()
        val sel = blockNode.fetchSemanticsNode().config[SemanticsProperties.TextSelectionRange]
        assertEquals("点击下方空白处应将光标置到文末", TextRange(5), sel)

        blockNode.performTextInput("!")
        compose.waitForIdle()
        assertEquals("第一行内容!", doc.text())
    }

    @Test
    fun `空文档点击下方空白处可聚焦并直接输入`() {
        val doc = EditorDocument.of("")
        compose.setContent {
            MioTheme {
                AdvancedEditorPage(
                    state = AdvancedEditorUiState(
                        loading = false,
                        document = doc,
                        title = "empty.txt",
                        kind = FileKind.Text,
                        lineCount = doc.lineCount,
                        charCount = doc.length,
                    ),
                    onBack = {},
                    onSave = {},
                    onCommitBlock = { from, to, text -> doc.replaceBlock(from, to, text) },
                )
            }
        }
        compose.waitForIdle()

        compose.onAllNodes(isRoot())[0].performTouchInput {
            click(Offset(width * 0.5f, height * 0.7f))
        }
        compose.waitForIdle()

        val emptyBlock = compose.onNodeWithText("")
        emptyBlock.assertIsFocused()
        emptyBlock.performTextInput("hello")
        compose.waitForIdle()
        assertEquals("hello", doc.text())
    }

    @Test
    fun `只读文档点击下方空白处不抢占焦点`() {
        val doc = EditorDocument.of("只读单行")
        compose.setContent {
            MioTheme {
                AdvancedEditorPage(
                    state = AdvancedEditorUiState(
                        loading = false,
                        document = doc,
                        title = "readonly.txt",
                        kind = FileKind.Text,
                        readOnly = true,
                        lineCount = doc.lineCount,
                        charCount = doc.length,
                    ),
                    onBack = {},
                    onSave = null,
                    onCommitBlock = { _, _, _ -> },
                )
            }
        }
        compose.waitForIdle()

        compose.onAllNodes(isRoot())[0].performTouchInput {
            click(Offset(width * 0.5f, height * 0.72f))
        }
        compose.waitForIdle()

        compose.onNodeWithText("只读单行").assertIsNotFocused()
    }
}
