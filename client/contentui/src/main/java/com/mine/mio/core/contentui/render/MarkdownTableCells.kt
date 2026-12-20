package com.mine.mio.core.contentui.render

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableFloatState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.layoutId
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFontFamilyResolver
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.constrainHeight
import androidx.compose.ui.unit.constrainWidth
import com.mine.mio.core.contentui.ContentPreparationDispatcher
import com.mine.mio.core.contentui.document.DocumentBlock
import com.mine.mio.core.contentui.document.InlineNode
import com.mine.mio.core.contentui.document.TableCellModel
import com.mine.mio.core.contentui.document.TableRowModel
import com.mine.mio.core.contentui.document.TextAlignKind
import com.mine.mio.core.contentui.rememberStablePrepared
import com.mine.mio.core.contentui.selection.inlineSelectionText
import com.mine.mio.core.designsystem.theme.MioTheme

internal data class PreparedSelectableTable(
    val model: TableModel,
    val cells: List<PreparedTableCell>,
)

@Composable
internal fun InlineMathTableOverlay(
    geometry: TableGeometry,
    viewport: ContentViewport,
    originY: MutableFloatState,
    scrollState: ScrollState,
    viewportWidthPx: Int,
) {
    val columns = geometry.widths.size
    val visibleMathIndicesState = remember(geometry, viewport, originY, scrollState, viewportWidthPx) {
        derivedStateOf {
            val visRows = computeTableVisibleRows(geometry, viewport.bounds.value, originY.floatValue)
            val visCols = computeTableVisibleColumns(geometry, scrollState.value.toFloat(), viewportWidthPx)
            buildList {
                for (r in visRows) {
                    val base = r * columns
                    for (c in visCols) {
                        val idx = base + c
                        if (geometry.cells[idx].paragraph.hasInlineMath) add(idx)
                    }
                }
            }
        }
    }
    val visibleMathIndices = visibleMathIndicesState.value
    if (visibleMathIndices.isEmpty()) return
    // 每个子项通过 layoutId 携带自身 cell 索引，测量与摆放期绝不再读 derivedStateOf，
    // 彻底消除 Lookahead / 滚动途中 visibleMathIndices 已清空而旧 measurables 仍在场导致的越界崩溃。
    Layout(content = {
        visibleMathIndices.forEach { idx ->
            val row = idx / columns
            val col = idx % columns
            androidx.compose.runtime.key(row, col) {
                TableCellText(geometry.cells[idx], Modifier.layoutId(idx))
            }
        }
    }) { measurables, _ ->
        val measured = ArrayList<Pair<Int, androidx.compose.ui.layout.Placeable>>(measurables.size)
        measurables.forEach { measurable ->
            val idx = measurable.layoutId as Int
            val col = idx % columns
            measured += idx to measurable.measure(Constraints.fixedWidth(geometry.widths[col]))
        }
        layout(geometry.width, geometry.height) {
            measured.forEach { (idx, placeable) ->
                val row = idx / columns
                val col = idx % columns
                placeable.placeRelative(geometry.columnLefts[col], geometry.tops[row])
            }
        }
    }
}

@Composable
internal fun SelectableTableLayout(
    model: TableModel,
    htmlEnabled: Boolean,
    modifier: Modifier,
) {
    val paragraph = paragraphEnvironment(htmlEnabled)
    val density = LocalDensity.current
    val resolver = LocalFontFamilyResolver.current
    val direction = LocalLayoutDirection.current
    val cacheable = LocalCacheableContent.current
    val availableWidthHintPx = LocalAvailableContentWidthPx.current
    val measurer = ParagraphLayoutCache.getOrCreateMeasurer(density, direction, resolver)
    val lastGeometry = remember { arrayOfNulls<TableGeometry>(1) }

    val syncReady = if (!model.hasInlineMath && model.cells.size <= SyncTableMaxCells) {
        remember(model, paragraph, cacheable) {
            PreparedSelectableTable(model, TablePreparation.prepareCells(model, paragraph, cacheable))
        }
    } else {
        null
    }
    val prepared = rememberStablePrepared(
        ownerKey = Unit,
        model, paragraph, cacheable,
        dispatcher = ContentPreparationDispatcher,
        syncGet = { syncReady },
        prepare = { previous ->
            val prevCells = previous?.takeIf { it.model.columnCount == model.columnCount }?.cells
            PreparedSelectableTable(model, TablePreparation.prepareCells(model, paragraph, cacheable, prevCells))
        },
    )
    if (prepared == null) {
        val estHeightDp = with(density) { estimateTableModelHeightPx(model, availableWidthHintPx, density).toDp() }
        Spacer(modifier.height(estHeightDp))
        return
    }
    val activeModel = prepared.model
    val columns = activeModel.columnCount
    val rowCount = activeModel.cells.size / columns
    Layout(
        modifier = modifier,
        content = {
            for (row in 0 until rowCount) {
                androidx.compose.runtime.key(row) {
                    val base = row * columns
                    for (column in 0 until columns) {
                        androidx.compose.runtime.key(column) {
                            TableCellText(prepared.cells[base + column])
                        }
                    }
                }
            }
        },
    ) { measurables, constraints ->
        val viewportWidthPx = constraints.minWidth.takeIf { it > 0 } ?: availableWidthHintPx
        if (viewportWidthPx <= 0) {
            val estHeight = constraints.constrainHeight(estimateTableModelHeightPx(activeModel, 0, this))
            val estWidth = constraints.constrainWidth(0)
            return@Layout layout(estWidth, estHeight) {}
        }
        val environment = buildTableEnvironment(paragraph, viewportWidthPx, density, resolver, direction)
        val geometry = TablePreparation.prepareSync(
            model = activeModel,
            environment = environment,
            measurer = measurer,
            cacheable = cacheable,
            previous = lastGeometry[0],
        )
        lastGeometry[0] = geometry
        val measured = measurables.mapIndexed { index, cell ->
            val column = index % columns
            cell.measure(Constraints.fixedWidth(geometry.widths[column]))
        }
        val resolvedW = constraints.constrainWidth(geometry.width)
        val resolvedH = constraints.constrainHeight(geometry.height)
        layout(resolvedW, resolvedH) {
            measured.forEachIndexed { index, cell ->
                val row = index / columns
                val column = index % columns
                cell.placeRelative(geometry.columnLefts[column], geometry.tops[row])
            }
        }
    }
}

@Composable
internal fun TableCellText(cell: PreparedTableCell, modifier: Modifier = Modifier) {
    val paragraph = cell.paragraph
    val style = if (paragraph.hasInlineMath) {
        cell.key.textStyle.copy(lineHeight = TextUnit.Unspecified)
    } else {
        cell.key.textStyle
    }
    val selection = inlineSelectionText(cell.styled)
    Box(modifier.fillMaxWidth().padding(horizontal = CellPaddingHorizontal, vertical = CellPaddingVertical)) {
        Text(
            text = selection?.text ?: cell.styled,
            style = style,
            textAlign = cell.source.align,
            inlineContent = paragraph.inlineContents,
            modifier = Modifier.fillMaxWidth().then(selection?.modifier ?: Modifier),
            onTextLayout = selection?.onTextLayout ?: {},
        )
    }
}

@Preview(showBackground = true, widthDp = 360)
@Composable
private fun MarkdownTablePreview() {
    MioTheme {
        val table = DocumentBlock.Table(
            blockId = "preview-t",
            alignments = listOf(TextAlignKind.START, TextAlignKind.START),
            rows = listOf(
                TableRowModel(listOf(TableCellModel(listOf(InlineNode.Text("工具")), isHeader = true), TableCellModel(listOf(InlineNode.Text("用途")), isHeader = true)), isHeader = true),
                TableRowModel(listOf(TableCellModel(listOf(InlineNode.Text("moegirl_search"))), TableCellModel(listOf(InlineNode.CodeSpan("搜索"), InlineNode.Text("条目"))))),
                TableRowModel(listOf(TableCellModel(listOf(InlineNode.Text("moegirl_page"))), TableCellModel(listOf(InlineNode.Text("读页面正文"))))),
            ),
        )
        MarkdownTable(table = table)
    }
}
