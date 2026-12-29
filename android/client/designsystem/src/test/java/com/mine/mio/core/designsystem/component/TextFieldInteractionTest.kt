package com.mine.mio.core.designsystem.component

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.style.DesignSystemFakeBootstrapRule
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.rules.RuleChain
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

// 单行/多行公共输入框交互回归（Robolectric / JVM）：
// 覆盖单行横滑获焦保视口、密码掩码同步、紧凑框同步、以及多行框外层裁剪与列表出屏保状态。
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class TextFieldInteractionTest {

    private val bootstrap = DesignSystemFakeBootstrapRule()
    private val compose = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(bootstrap).around(compose)

    private val longSingleLine = (1..200).joinToString("") { "0123456789" }

    private fun selectionOf(tag: String) =
        compose.onNodeWithTag(tag).fetchSemanticsNode().config[SemanticsProperties.TextSelectionRange]

    @Test
    fun `单行TextFieldState横滑至中段后获焦并落光标不回跳开头`() {
        val state = androidx.compose.foundation.text.input.TextFieldState(
            initialText = longSingleLine,
            initialSelection = TextRange.Zero,
        )
        val scroll = androidx.compose.foundation.ScrollState(0)
        val focusRequester = FocusRequester()
        compose.setContent {
            MioTheme {
                Box(Modifier.width(160.dp)) {
                    OutlinedTextField(
                        state = state,
                        lineLimits = TextFieldLineLimits.SingleLine,
                        scrollState = scroll,
                        modifier = Modifier
                            .fillMaxWidth()
                            .focusRequester(focusRequester)
                            .testTag("single_state"),
                    )
                }
            }
        }
        compose.waitForIdle()
        assertTrue("长单行应存在可横向滚动余量（max=${scroll.maxValue}）", scroll.maxValue > 500)

        compose.runOnIdle {
            runBlocking { scroll.scrollTo(400) }
        }
        compose.waitForIdle()
        assertEquals(400, scroll.value)

        // 模拟真实点击：获焦与落光标在同一帧发生，视口应停在中段而非回跳 0
        compose.runOnIdle {
            focusRequester.requestFocus()
            state.edit { selection = TextRange(440) }
        }
        compose.waitForIdle()
        assertEquals(TextRange(440), state.selection)
        assertTrue("视口应保持在中段而非回跳开头（scroll=${scroll.value}）", scroll.value >= 300)
    }

    @Test
    fun `单行EditorTextField支持输入上报与密码掩码`() {
        var latest = "abc"
        compose.setContent {
            MioTheme {
                var value by remember { mutableStateOf("abc") }
                EditorTextField(
                    label = "API Key",
                    value = value,
                    onValueChange = {
                        value = it
                        latest = it
                    },
                    visualTransformation = PasswordVisualTransformation(),
                    modifier = Modifier.testTag("pwd"),
                )
            }
        }
        compose.waitForIdle()
        compose.onNodeWithTag("pwd").performSemanticsAction(SemanticsActions.SetSelection) {
            it(3, 3, false)
        }
        compose.onNodeWithTag("pwd").performTextInput("12")
        compose.waitForIdle()
        assertEquals("abc12", latest)
    }

    @Test
    fun `多行EditorTextField列表出屏返回后保留选区不重置归零`() {
        val longMultiLine = (1..80).joinToString("\n") { "第${it.toString().padStart(2, '0')}行内容文本" }
        compose.setContent {
            MioTheme {
                var value by remember { mutableStateOf(longMultiLine) }
                LazyColumn(modifier = Modifier.fillMaxSize().testTag("lazy")) {
                    item(key = "editor_item") {
                        EditorTextField(
                            label = "内容",
                            value = value,
                            onValueChange = { value = it },
                            minLines = 3,
                            maxLines = 6,
                            modifier = Modifier.testTag("multi"),
                        )
                    }
                    items(30) { idx ->
                        Text("Item $idx", modifier = Modifier.height(60.dp))
                    }
                }
            }
        }
        compose.waitForIdle()

        // 选区移至文档中段
        val targetOffset = 300
        compose.onNodeWithTag("multi").performSemanticsAction(SemanticsActions.SetSelection) {
            it(targetOffset, targetOffset, false)
        }
        compose.waitForIdle()
        assertEquals(TextRange(targetOffset), selectionOf("multi"))

        // 列表上滑使多行输入框完全出屏回收，再滑回顶部恢复
        repeat(5) {
            compose.onNodeWithTag("lazy").performTouchInput { swipeUp() }
            compose.waitForIdle()
        }
        repeat(5) {
            compose.onNodeWithTag("lazy").performTouchInput { swipeDown() }
            compose.waitForIdle()
        }
        assertEquals(
            "多行框出屏回收后再回来应保留原选区，不应被归零重置",
            TextRange(targetOffset),
            selectionOf("multi"),
        )
    }

    @Test
    fun `多行EditorTextField外层滚动部分出屏不回拉内部滚动与选区`() {
        val longMultiLine = (1..80).joinToString("\n") { "第${it.toString().padStart(2, '0')}行内容文本" }
        compose.setContent {
            MioTheme {
                var value by remember { mutableStateOf(longMultiLine) }
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .testTag("outer")
                        .verticalScroll(rememberScrollState()),
                ) {
                    EditorTextField(
                        label = "内容",
                        value = value,
                        onValueChange = { value = it },
                        minLines = 3,
                        maxLines = 6,
                        modifier = Modifier.testTag("multi"),
                    )
                    Spacer(Modifier.height(1500.dp))
                }
            }
        }
        compose.waitForIdle()

        val targetOffset = 320
        compose.onNodeWithTag("multi").performSemanticsAction(SemanticsActions.SetSelection) {
            it(targetOffset, targetOffset, false)
        }
        compose.waitForIdle()

        // 外层页面上滑使多行框部分出屏裁剪，再滑回
        compose.onNodeWithTag("outer").performTouchInput {
            down(Offset(width * 0.5f, height * 0.7f))
            moveBy(Offset(0f, -80f), delayMillis = 200)
            up()
        }
        compose.waitForIdle()
        compose.onNodeWithTag("outer").performTouchInput {
            down(Offset(width * 0.5f, height * 0.3f))
            moveBy(Offset(0f, 120f), delayMillis = 200)
            up()
        }
        compose.waitForIdle()

        assertEquals(TextRange(targetOffset), selectionOf("multi"))
    }

    @Test
    fun `CompactTextField支持输入同步与出屏恢复选区`() {
        var latest = "hello_world_long_value"
        lateinit var listState: androidx.compose.foundation.lazy.LazyListState
        compose.setContent {
            MioTheme {
                var value by remember { mutableStateOf(latest) }
                listState = rememberLazyListState()
                LazyColumn(state = listState, modifier = Modifier.fillMaxSize().testTag("lazy")) {
                    item(key = "compact_item") {
                        CompactTextField(
                            value = value,
                            onValueChange = {
                                value = it
                                latest = it
                            },
                            placeholder = "占位",
                            modifier = Modifier.fillMaxWidth().testTag("compact"),
                        )
                    }
                    items(30) { idx ->
                        Text("Item $idx", modifier = Modifier.height(60.dp))
                    }
                }
            }
        }
        compose.waitForIdle()
        compose.onNodeWithTag("compact").performSemanticsAction(SemanticsActions.SetSelection) {
            it(10, 10, false)
        }
        compose.waitForIdle()

        compose.runOnIdle { runBlocking { listState.scrollToItem(20) } }
        compose.waitForIdle()
        compose.runOnIdle { runBlocking { listState.scrollToItem(0) } }
        compose.waitForIdle()
        assertEquals(TextRange(10), selectionOf("compact"))

        compose.onNodeWithTag("compact").performSemanticsAction(SemanticsActions.InsertTextAtCursor) {
            it(AnnotatedString("X"))
        }
        compose.waitForIdle()
        assertEquals("hello_worlXd_long_value", latest)
    }
}
