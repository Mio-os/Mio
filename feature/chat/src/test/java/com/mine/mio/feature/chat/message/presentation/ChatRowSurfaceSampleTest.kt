package com.mine.mio.feature.chat.message.presentation

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toSize
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.style.ColorSpec
import com.mine.mio.core.designsystem.theme.style.EffectSpec
import com.mine.mio.core.designsystem.theme.style.FillSpec
import com.mine.mio.core.designsystem.theme.style.GrainTextures
import com.mine.mio.core.designsystem.theme.style.SurfaceFill
import com.mine.mio.core.designsystem.theme.style.SurfaceStyle
import com.mine.mio.core.designsystem.theme.style.SurfaceSpec
import com.mine.mio.core.designsystem.theme.style.resolveSurfaceStyle
import com.mine.mio.feature.chat.message.document.PartKey
import com.mine.mio.feature.chat.message.document.SourceSpan
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.hazeSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

// 真实 Compose 布局与 Modifier.surface/Haze 挂载测试；不测像素、纹理相位或 GPU 成本。
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ChatRowSurfaceSampleTest {
    @get:Rule val compose = createComposeRule()
    private enum class Fill { SOLID, GRAIN, GLASS }

    @Test
    fun `D2_D3真实挂载同一source_透明行隔断_三材质保持实际宿主计数`() {
        val rows = (0..4).map { index ->
            row(index, if (index < 4) "m1" else "m2", if (index == 3) SurfaceRole.NONE else SurfaceRole.ASSISTANT_BODY,
                first = index == 0 || index == 4, last = index == 2 || index == 4)
        }
        val listState = LazyListState()
        var mode by mutableStateOf(SurfaceSampleMode.SHARED)
        var fill by mutableStateOf(Fill.SOLID)
        var facts: SurfaceSampleFacts? = null
        compose.setContent { Fixture(rows, listState, mode, fill, onFacts = { facts = it }) }
        for (material in Fill.entries) {
            for (candidate in SurfaceSampleMode.entries) {
                compose.runOnIdle { mode = candidate; fill = material }
                compose.runOnIdle {
                    val actual = requireNotNull(facts)
                    val hosts = if (candidate == SurfaceSampleMode.SHARED) 2 else 4
                    assertEquals(candidate, actual.mode)
                    assertEquals(1, actual.observedSourceHosts)
                    assertEquals(hosts, actual.surfaceHosts)
                    assertEquals(hosts, actual.attachedSurfaceHosts)
                    val effects = if (material == Fill.GLASS) hosts else 0
                    assertEquals(effects, actual.effectHosts)
                    assertEquals(effects, actual.attachedEffectHosts)
                    assertEquals(5, actual.attachedRowHosts)
                    assertEquals(2, actual.segments.size)
                    assertTrue(actual.paintedAreaPx2 > 0)
                    if (candidate == SurfaceSampleMode.SHARED) {
                        assertEquals(actual.segments.map { it.rect() }, actual.surfaceBounds)
                    }
                }
            }
        }
    }

    @Test
    fun `D3按物理位置对齐非零padding和RTL_间隙与异宽必须断开合框`() {
        val rows = (0..3).map { row(it, "m1", first = it == 0, last = it == 3) }
        val listState = LazyListState()
        var gap by mutableStateOf(6)
        var facts: SurfaceSampleFacts? = null
        var density = 1f
        compose.setContent {
            density = LocalDensity.current.density
            Fixture(rows, listState, SurfaceSampleMode.SHARED, Fill.SOLID, rtl = true, gapDp = gap,
                widths = listOf(120, 120, 80, 80), padded = true, onFacts = { facts = it })
        }
        compose.runOnIdle {
            val actual = requireNotNull(facts)
            assertEquals(4, actual.surfaceHosts)
            val first = actual.visibleRows.getValue(rows.first().key)
            assertEquals(18f * density, first.top, 1f)
            assertEquals(actual.viewport.right - 30f * density, first.right, 1f)
            assertEquals(actual.visibleRows.values.toList(), actual.surfaceBounds)
        }
        compose.runOnIdle { gap = 0 }
        compose.runOnIdle {
            val actual = requireNotNull(facts)
            assertEquals("gap=$gap rows=${actual.visibleRows} segments=${actual.segments} actual=${actual.surfaceBounds}", 2, actual.surfaceHosts)
            assertEquals(actual.segments.map { it.rect() }, actual.surfaceBounds)
            assertTrue(actual.segments[0].widthPx > actual.segments[1].widthPx)
        }
    }

    @Test
    fun `D3真实Lazy虚拟化不挂全部30行_截口不补假圆角且底面限在视口`() {
        val rows = (0..29).map { row(it, "long", first = it == 0, last = it == 29) }
        val listState = LazyListState(firstVisibleItemIndex = 9, firstVisibleItemScrollOffset = 32)
        var facts: SurfaceSampleFacts? = null
        compose.setContent {
            Fixture(rows, listState, SurfaceSampleMode.SHARED, Fill.GLASS, padded = true, onFacts = { facts = it })
        }
        compose.runOnIdle {
            val actual = requireNotNull(facts)
            assertTrue(actual.visibleRows.size in 2..15)
            assertTrue(actual.attachedRowHosts >= actual.visibleRows.size)
            assertTrue("应观察实际挂载行，而不是仅裁掉已挂载的离屏行", actual.attachedRowHosts < rows.size)
            assertEquals(1, actual.observedSourceHosts)
            assertEquals(1, actual.surfaceHosts)
            assertEquals(1, actual.attachedEffectHosts)
            assertTrue("样本必须实际越过上边界", actual.visibleRows.values.any { it.top < 0 })
            assertTrue("样本必须实际越过下边界", actual.visibleRows.values.any { it.bottom > actual.viewport.bottom })
            val segment = actual.segments.single()
            assertEquals(0, segment.topPx)
            assertTrue(segment.openTop)
            assertTrue(segment.openBottom)
            assertEquals(segment.rect(), actual.surfaceBounds.single())
            assertTrue(actual.surfaceBounds.all { it.top >= 0 && it.bottom <= actual.viewport.bottom })
            assertTrue(actual.paintedAreaPx2 <= (actual.viewport.width * actual.viewport.height).toLong())
        }
    }

    @Test fun `SharedSurfaceBackdrop preserves wide actual segment origin after viewport becomes narrower`() {
        val seg = VisibleSurfaceSegment(SurfaceGroupKey("m", SurfaceRole.ASSISTANT_BODY, 0), 20, 10, 300, 40, false, false)
        var root: LayoutCoordinates? = null
        var bounds: Rect? = null
        var viewportWidth by mutableStateOf(360)
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(1f)) {
                Box(Modifier.size(viewportWidth.dp, 100.dp).onPlaced { root = it }) {
                    SharedSurfaceBackdrop(listOf(seg), SurfaceStyle(SurfaceFill.Solid(Color.Red)), remember { HazeState() },
                        observeHost = { _, _ -> Modifier.onGloballyPositioned { child ->
                            root?.let { bounds = it.localBoundingBoxOf(child, clipBounds = false) }
                        } })
                }
            }
        }
        compose.runOnIdle {
            assertTrue("Initial real viewport fits the surface", checkNotNull(root).size.width >= 300)
            assertEquals(Rect(20f, 10f, 320f, 50f), bounds)
        }
        compose.runOnIdle { viewportWidth = 240 }
        compose.runOnIdle { assertEquals(Rect(20f, 10f, 320f, 50f), bounds) }
    }

    @Composable
    private fun Fixture(
        rows: List<ChatRow>, listState: LazyListState, mode: SurfaceSampleMode, fill: Fill,
        rtl: Boolean = false, gapDp: Int = 0, widths: List<Int> = emptyList(), padded: Boolean = false,
        onFacts: (SurfaceSampleFacts) -> Unit,
    ) {
        MioTheme {
            CompositionLocalProvider(LocalLayoutDirection provides if (rtl) LayoutDirection.Rtl else LayoutDirection.Ltr) {
                val hazeState = remember { HazeState() }
                var sourceBounds by remember { mutableStateOf<List<Rect>>(emptyList()) }
                val tint = ColorSpec.Absolute(0xffeeeeee)
                val spec = SurfaceSpec(FillSpec.Solid(tint), when (fill) {
                    Fill.SOLID -> emptyList()
                    Fill.GRAIN -> listOf(EffectSpec.Grain(0.2f, GrainTextures.softNoise))
                    Fill.GLASS -> listOf(EffectSpec.Glass(12f, tint))
                })
                val style = resolveSurfaceStyle(spec)
                Box(Modifier.size(240.dp, 230.dp)) {
                    Box(Modifier.fillMaxSize().hazeSource(hazeState).background(Color.Blue).onPlaced {
                        sourceBounds = listOf(Rect(it.positionInParent(), it.size.toSize()))
                    })
                    ChatRowSurfaceSample(rows, listState, mode, style, hazeState, Modifier.fillMaxSize(),
                        onFacts = onFacts, observedSourceBounds = sourceBounds) {
                        LazyColumn(Modifier.fillMaxSize(), state = listState,
                            contentPadding = if (padded) PaddingValues(start = 30.dp, end = 12.dp, top = 18.dp, bottom = 10.dp) else PaddingValues(),
                            verticalArrangement = Arrangement.spacedBy(gapDp.dp), horizontalAlignment = Alignment.Start,
                        ) {
                            items(rows, key = { it.key.toString() }) { row ->
                                val index = rows.indexOf(row)
                                SurfaceSampleRow(row, mode, style, hazeState,
                                    Modifier.width(widths.getOrElse(index) { 180 }.dp).height(if (row.decoration.surfaceRole == SurfaceRole.NONE) 12.dp else 40.dp)) {
                                    BasicText((row.payload as RowPayload.PlainTextPayload).text)
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    private fun row(index: Int, owner: String, role: SurfaceRole = SurfaceRole.ASSISTANT_BODY, first: Boolean, last: Boolean) = ChatRow(
        RowKey(owner, PartKey.Body(0), "r$index"), RowContentType.PARAGRAPH, 1L, SourceSpan(0, 1),
        GroupDecoration(owner, role, 0, first, last), RowPayload.PlainTextPayload("Row $index"),
    )

    private fun VisibleSurfaceSegment.rect() = Rect(leftPx.toFloat(), topPx.toFloat(), (leftPx + widthPx).toFloat(), (topPx + heightPx).toFloat())
}
