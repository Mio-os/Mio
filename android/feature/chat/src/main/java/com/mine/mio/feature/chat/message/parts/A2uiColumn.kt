package com.mine.mio.feature.chat.message.parts

import androidx.a2ui.compose.runtime.A2uiComponentReference
import androidx.a2ui.compose.runtime.A2uiComponentScope
import androidx.a2ui.compose.runtime.A2uiComponentState
import androidx.a2ui.compose.runtime.observeA2uiComponentState
import androidx.a2ui.compose.ui.A2uiComponent
import androidx.a2ui.compose.ui.catalog.A2uiBasicCatalogV1
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.material3.a2ui.catalog.MaterialA2uiBasicCatalogV1Defaults
import com.mine.mio.core.designsystem.component.MioCircularProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.unit.dp
import com.mine.mio.core.contentui.render.LocalContentViewport
import kotlin.math.abs

private const val WindowedColumnMinimum = 32
private const val OriginQuantizeStepPx = 96f
private val ChildLoadingSize = 24.dp

private class WindowedColumnOriginState {
    var rawOriginY: Float = 0f
}

/** Keep actual full height and child state; record/place only rows intersecting the reading surface. */
internal object MioA2uiColumn : A2uiBasicCatalogV1.Column {
    @Composable
    override fun A2uiComponentScope.TypedContent(
        children: List<A2uiComponentReference>,
        justify: A2uiBasicCatalogV1.Column.Justify,
        align: A2uiBasicCatalogV1.Column.Align,
        accessibility: A2uiBasicCatalogV1.AccessibilityAttributes?,
        modifier: Modifier,
    ) {
        val viewport = LocalContentViewport.current
        if (children.size < WindowedColumnMinimum || viewport == null || justify != A2uiBasicCatalogV1.Column.Justify.Start) {
            val scope = this
            with(MaterialA2uiBasicCatalogV1Defaults.column) { scope.TypedContent(children, justify, align, accessibility, modifier) }
            return
        }
        val originHolder = remember { WindowedColumnOriginState() }
        var windowBucket by remember { mutableIntStateOf(0) }
        Layout(
            modifier = modifier
                .accessibilityModifier(accessibility)
                .onGloballyPositioned {
                    val nextY = it.positionInWindow().y
                    if (abs(nextY - originHolder.rawOriginY) >= OriginQuantizeStepPx) {
                        originHolder.rawOriginY = nextY
                        windowBucket = (nextY / OriginQuantizeStepPx).toInt()
                    }
                },
            content = {
            children.forEach { reference -> key(reference.id, reference.baseDataPath) {
                val state = observeA2uiComponentState(reference)
                Box(if (align == A2uiBasicCatalogV1.Column.Align.Stretch) Modifier.fillMaxWidth() else Modifier) {
                    when (state) {
                        is A2uiComponentState.Success -> A2uiComponent(state.component)
                        is A2uiComponentState.Error -> Text(state.exception.message.orEmpty())
                        else -> MioCircularProgressIndicator(modifier = Modifier.size(ChildLoadingSize))
                    }
                }
            } }
        }) { measurables, constraints ->
            val items = measurables.map { it.measure(constraints.copy(minHeight = 0)) }
            val width = (items.maxOfOrNull { it.width } ?: 0).coerceIn(constraints.minWidth, constraints.maxWidth)
            val height = items.sumOf { it.height }.coerceIn(constraints.minHeight, constraints.maxHeight)
            layout(width, height) {
                // 仅在 96px 分桶越界时触发重摆放，消除逐像素滑动期间同帧二次 measureAndLayout。
                @Suppress("UNUSED_EXPRESSION")
                windowBucket
                val origin = originHolder.rawOriginY
                val window = viewport.boundsInWindow()
                val overscan = OriginQuantizeStepPx * 2f
                var y = 0
                items.forEach { item ->
                    if (window == null || (origin + y + item.height + overscan >= window.top && origin + y - overscan <= window.bottom)) {
                        val x = when (align) {
                            A2uiBasicCatalogV1.Column.Align.Center -> (width - item.width) / 2
                            A2uiBasicCatalogV1.Column.Align.End -> width - item.width
                            else -> 0
                        }
                        item.placeRelativeWithLayer(x, y)
                    }
                    y += item.height
                }
            }
        }
    }
}
