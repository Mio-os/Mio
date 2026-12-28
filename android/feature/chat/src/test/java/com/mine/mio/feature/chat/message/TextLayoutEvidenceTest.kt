package com.mine.mio.feature.chat.message

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class TextLayoutEvidenceTest {
    @get:Rule val compose = createComposeRule()
    private lateinit var root: RootForTest

    @Test fun offscreenSuffixCannotPassUntilItsActualGlyphsScrollIntoView() {
        lateinit var scroll: androidx.compose.foundation.ScrollState
        compose.setContent {
            val view = LocalView.current as RootForTest
            SideEffect { root = view }
            scroll = rememberScrollState()
            Box(Modifier.width(260.dp).height(120.dp).verticalScroll(scroll)) {
                BasicText("VISIBLE_START\n" + "filler\n".repeat(60) + "ACTUAL_END",
                    style = TextStyle(fontSize = 16.sp, lineHeight = 20.sp))
            }
        }
        compose.waitForIdle()
        compose.runOnIdle {
            val before = placedSemantics(root).textEvidence("ACTUAL_END")
            assertTrue("A paragraph-level text check would falsely pass", before.present)
            assertFalse("The suffix glyphs are below the viewport", before.fullyWithinClip)
            assertTrue(placedSemantics(root).textEvidence("VISIBLE_START").fullyWithinClip)
            runBlocking { scroll.scrollTo(scroll.maxValue) }
        }
        compose.waitForIdle()
        compose.runOnIdle {
            val after = placedSemantics(root).textEvidence("ACTUAL_END")
            assertTrue("The same suffix must pass after real layout scrolling: offset=${scroll.value}/${scroll.maxValue}, $after",
                after.fullyWithinClip)
        }
    }

    // Canvas 直绘文本（StableText/MarkdownTable 快路径）只发布语义 Text、没有 GetTextLayoutResult：
    // 叶子节点改按「布局框 ⊆ 裁剪后可见框」几何判定 —— 在屏内即通过（旧契约「无布局一律不可见」随快路径作废）。
    @Test fun onScreenSemanticsTextWithoutLayoutPassesByGeometry() {
        compose.setContent {
            val view = LocalView.current as RootForTest
            SideEffect { root = view }
            Box(Modifier.width(260.dp).height(120.dp).semantics { text = AnnotatedString("NOT_DRAWN") })
        }
        compose.waitForIdle()
        compose.runOnIdle {
            val evidence = placedSemantics(root).textEvidence("NOT_DRAWN")
            assertTrue(evidence.present)
            assertTrue("On-screen childless semantics text must pass by geometry: $evidence", evidence.fullyWithinClip)
        }
    }

    // 几何判定的反向钉子：同样的无布局文本被滚出屏外时必须失败，滚回后必须通过。
    @Test fun offscreenSemanticsTextWithoutLayoutFailsByGeometryUntilScrolledBack() {
        lateinit var scroll: androidx.compose.foundation.ScrollState
        compose.setContent {
            val view = LocalView.current as RootForTest
            SideEffect { root = view }
            scroll = rememberScrollState()
            Box(Modifier.width(260.dp).height(120.dp).verticalScroll(scroll)) {
                androidx.compose.foundation.layout.Column {
                    Box(Modifier.height(500.dp))
                    Box(
                        Modifier
                            .width(200.dp)
                            .height(40.dp)
                            .semantics { text = AnnotatedString("PHANTOM_END") },
                    )
                }
            }
        }
        compose.waitForIdle()
        compose.runOnIdle {
            val before = placedSemantics(root).textEvidence("PHANTOM_END")
            assertTrue(before.present)
            assertFalse("Off-screen childless semantics text must fail by geometry: $before", before.fullyWithinClip)
            runBlocking { scroll.scrollTo(scroll.maxValue) }
        }
        compose.waitForIdle()
        compose.runOnIdle {
            val after = placedSemantics(root).textEvidence("PHANTOM_END")
            assertTrue("Scrolled back into view, geometry must pass: $after", after.fullyWithinClip)
        }
    }
}
