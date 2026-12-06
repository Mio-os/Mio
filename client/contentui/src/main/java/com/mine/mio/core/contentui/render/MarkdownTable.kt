package com.mine.mio.core.contentui.render

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.layoutId
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFontFamilyResolver
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import com.mine.mio.core.contentui.document.DocumentBlock
import com.mine.mio.core.contentui.document.InlineNode
import com.mine.mio.core.contentui.document.TableCellModel
import com.mine.mio.core.contentui.document.TableRowModel
import com.mine.mio.core.contentui.document.TextAlignKind
import com.mine.mio.core.contentui.rememberStablePrepared
import com.mine.mio.core.contentui.selection.inlineSelectionText
import com.mine.mio.core.designsystem.theme.MioTheme

// 表格单元格私有尺寸（集中声明，见 design/claude/ui-rules.md §3.7）
private val CellPaddingHorizontal = 8.dp
private val CellPaddingVertical = 6.dp
private val MinCellWidth = 56.dp
private val EstimatedColdRowHeight = 36.dp
private val MaxColdPlaceholderHeight = 420.dp
// 无行内公式且单元格数 ≤240 的常规表格（覆盖 99% 聊天表格）首帧同步完成测量与缓存，
// 彻底消除冷启动时文字已出而表格塌成 56dp 空框、数帧后爆开顶飞底部元素的闪烁。
private const val SyncTableMaxCells = 240

// 表格单元格：是否表头 + AST 行内节点 + 对齐。
data class Cell(val isHeader: Boolean, val inlines: List<InlineNode>, val align: TextAlign)

// 表格模型：按「每行固定 columnCount 格」展平。
// 语义签名等价（忽略 s2Span 源码偏移与派生公式序号），保证流式增量、冷编译与磁盘解码终态表格 100% 命中同一几何缓存。
class TableModel(
    val cells: List<Cell>,
    val columnCount: Int,
    internal val sourceRows: List<TableRowModel> = emptyList(),
    internal val sourceAlignments: List<TextAlignKind?> = emptyList(),
) {
    internal val hasInlineMath = cells.any { hasInlineMath(it.inlines) }
    internal val semanticSignature: String by lazy(LazyThreadSafetyMode.PUBLICATION) {
        buildString(cells.size * 16) {
            append(columnCount).append(':')
            for (cell in cells) {
                append(if (cell.isHeader) 'H' else 'D')
                append(cell.align.toString()).append(':')
                append(inlineContentSignature(cell.inlines))
                append('|')
            }
        }
    }
    @Volatile
    private var cachedHash: Int = 0

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is TableModel) return false
        return columnCount == other.columnCount && semanticSignature == other.semanticSignature
    }

    override fun hashCode(): Int {
        val h = cachedHash
        if (h != 0) return h
        val computed = (31 * columnCount + semanticSignature.hashCode()).let { if (it == 0) 1 else it }
        cachedHash = computed
        return computed
    }
}

private fun alignOf(kind: TextAlignKind?): TextAlign = when (kind) {
    TextAlignKind.CENTER -> TextAlign.Center
    TextAlignKind.END -> TextAlign.Right
    else -> TextAlign.Left
}

internal fun buildTableModel(table: DocumentBlock.Table, previous: TableModel? = null): TableModel? {
    val rows = table.rows
    if (rows.isEmpty()) return null
    val columnCount = rows.maxOfOrNull { it.cells.size } ?: 0
    if (columnCount == 0) return null

    val cells = ArrayList<Cell>(rows.size * columnCount)
    for ((rowIndex, row) in rows.withIndex()) {
        if (previous?.columnCount == columnCount && previous.sourceAlignments == table.alignments &&
            previous.sourceRows.getOrNull(rowIndex)?.let { it === row || it == row } == true
        ) {
            cells.addAll(previous.cells.subList(rowIndex * columnCount, (rowIndex + 1) * columnCount))
            continue
        }
        repeat(columnCount) { c ->
            val cell = row.cells.getOrNull(c)
            val align = alignOf(cell?.align ?: table.alignments.getOrNull(c))
            cells += Cell(
                isHeader = cell?.isHeader ?: row.isHeader,
                inlines = cell?.inlines.orEmpty(),
                align = align,
            )
        }
    }
    return TableModel(cells, columnCount, rows, table.alignments)
}

// Markdown 表格（GFM pipe table / HTML table）：shapes.small 圆角 + outlineVariant 边框、无内部网格线。
// 后台按单元格缓存 TextLayoutResult 与行列几何；阅读态走单节点 Canvas 2D 裁剪直绘（0 滚动重组 / 0 子组合），
// 选字态（LocalContentViewport == null）切换为轻量原生 Text 参与选区登记。
@Composable
fun MarkdownTable(
    table: DocumentBlock.Table,
    modifier: Modifier = Modifier,
    precomputedModel: TableModel? = null,
    htmlEnabled: Boolean = false,
) {
    val model = precomputedModel ?: remember(table) { TablePreparation.modelFor(table) } ?: return
    val shape = MaterialTheme.shapes.small
    val scrollState = rememberScrollState()
    Box(
        modifier = modifier
            .fillMaxWidth()
            .clip(shape)
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, shape),
    ) {
        TableLayout(
            model = model,
            htmlEnabled = htmlEnabled,
            scrollState = scrollState,
            modifier = Modifier.fillMaxWidth().horizontalScroll(scrollState),
        )
    }
}

@Composable
private fun TableLayout(
    model: TableModel,
    htmlEnabled: Boolean,
    scrollState: ScrollState,
    modifier: Modifier,
) {
    val paragraph = paragraphEnvironment(htmlEnabled)
    val measurer = rememberTextMeasurer(cacheSize = 128)
    val density = LocalDensity.current
    val resolver = LocalFontFamilyResolver.current
    val direction = LocalLayoutDirection.current
    val viewport = LocalContentViewport.current
    // originY 仅在绘制期与无障碍语义查询期读取，绝不在组合体内读取，保证纵向滚动 0 重组。
    val originY = remember { mutableFloatStateOf(Float.NaN) }
    BoxWithConstraints(modifier.onGloballyPositioned { originY.floatValue = it.positionInWindow().y }) {
        val viewportWidthPx = constraints.minWidth
        val environment = with(density) {
            TableEnvironment(
                paragraph = paragraph,
                viewportWidth = viewportWidthPx,
                horizontalPadding = CellPaddingHorizontal.roundToPx(),
                verticalPadding = CellPaddingVertical.roundToPx(),
                minCellWidth = MinCellWidth.roundToPx(),
                density = density.density,
                fontScale = fontScale,
                fontResolver = resolver,
                direction = direction,
            )
        }
        val cacheable = LocalCacheableContent.current
        val cached = TablePreparation.get(model, environment, promoteToMain = cacheable)
        val lastGeometry = remember { arrayOfNulls<TableGeometry>(1) }
        val syncBuilt = if (cached == null && !model.hasInlineMath && model.cells.size <= SyncTableMaxCells) {
            remember(model, environment, cacheable) {
                TablePreparation.prepareSync(
                    model = model,
                    environment = environment,
                    measurer = measurer,
                    cacheable = cacheable,
                    previous = lastGeometry[0],
                )
            }
        } else null
        // 常规表格首帧同步直出；超大/含公式表格经统一 SWR 原语异步准备，未命中保住上一帧几何绝不塌回 56dp 占位。
        val geometry = rememberStablePrepared(
            ownerKey = Unit,
            model, environment, cacheable,
            dispatcher = MarkdownDispatcher,
            syncGet = { cached ?: syncBuilt },
            prepare = { previous -> TablePreparation.prepare(model, environment, measurer, cacheable, previous) },
        )
        if (geometry != null) lastGeometry[0] = geometry
        if (geometry == null) {
            val rowCount = (model.cells.size / model.columnCount.coerceAtLeast(1)).coerceAtLeast(1)
            val estimatedHeight = (EstimatedColdRowHeight * rowCount).coerceIn(MinCellWidth, MaxColdPlaceholderHeight)
            Spacer(Modifier.fillMaxWidth().height(estimatedHeight))
            return@BoxWithConstraints
        }
        if (viewport != null) {
            CanvasTableContent(
                geometry = geometry,
                viewport = viewport,
                originY = originY,
                scrollState = scrollState,
                viewportWidthPx = viewportWidthPx,
            )
        } else {
            SelectableTableContent(geometry)
        }
    }
}

@Composable
private fun CanvasTableContent(
    geometry: TableGeometry,
    viewport: ContentViewport,
    originY: androidx.compose.runtime.MutableFloatState,
    scrollState: ScrollState,
    viewportWidthPx: Int,
) {
    val density = LocalDensity.current
    val uriHandler = LocalUriHandler.current
    val padH = geometry.layoutKey.horizontal.toFloat()
    val padV = geometry.layoutKey.vertical.toFloat()
    val columns = geometry.widths.size
    val widthDp = with(density) { geometry.width.toDp() }
    val heightDp = with(density) { geometry.height.toDp() }

    val tapModifier = if (geometry.hasLinks) {
        Modifier.pointerInput(geometry, uriHandler) {
            detectTapGestures { offset ->
                handleTableLinkTap(geometry, offset, padH, padV, uriHandler::openUri)
            }
        }
    } else {
        Modifier
    }

    Box(
        modifier = Modifier
            .size(widthDp, heightDp)
            .then(tapModifier)
            .semantics {
                val window = viewport.bounds.value
                val oy = originY.floatValue
                val rows = when {
                    window == null -> 0 until geometry.tops.lastIndex
                    oy.isNaN() -> visibleTableRows(geometry.tops, 0f, window.height)
                    else -> visibleTableRows(geometry.tops, window.top - oy, window.bottom - oy)
                }
                if (!rows.isEmpty()) {
                    val texts = ArrayList<androidx.compose.ui.text.AnnotatedString>(rows.count() * columns)
                    for (r in rows) {
                        val base = r * columns
                        for (c in 0 until columns) texts.add(geometry.cells[base + c].styled)
                    }
                    this[SemanticsProperties.Text] = texts
                }
            }
            .drawBehind {
                val window = viewport.bounds.value
                val oy = originY.floatValue
                val visRows = when {
                    window == null -> 0 until geometry.tops.lastIndex
                    oy.isNaN() -> visibleTableRows(geometry.tops, 0f, window.height)
                    else -> visibleTableRows(geometry.tops, window.top - oy, window.bottom - oy)
                }
                if (visRows.isEmpty()) return@drawBehind
                val scrollX = scrollState.value.toFloat()
                val visCols = if (viewportWidthPx > 0) {
                    visibleTableColumns(geometry.columnLefts, scrollX, scrollX + viewportWidthPx)
                } else {
                    0 until columns
                }
                for (r in visRows) {
                    val y = geometry.tops[r].toFloat() + padV
                    val base = r * columns
                    for (c in visCols) {
                        val idx = base + c
                        val cell = geometry.cells[idx]
                        if (cell.paragraph.hasInlineMath) continue
                        val layout = geometry.layouts[idx]
                        val contentW = (geometry.widths[c] - geometry.layoutKey.horizontal * 2).coerceAtLeast(1)
                        val dx = alignedOffsetX(cell.source.align, contentW, layout.size.width)
                        drawText(
                            textLayoutResult = layout,
                            color = cell.key.contentColor,
                            topLeft = Offset(geometry.columnLefts[c].toFloat() + padH + dx, y),
                        )
                    }
                }
            },
    ) {
        if (geometry.hasInlineMath) {
            InlineMathTableOverlay(geometry, viewport, originY, scrollState, viewportWidthPx)
        }
    }
}

@Composable
private fun InlineMathTableOverlay(
    geometry: TableGeometry,
    viewport: ContentViewport,
    originY: androidx.compose.runtime.MutableFloatState,
    scrollState: ScrollState,
    viewportWidthPx: Int,
) {
    val columns = geometry.widths.size
    val visibleMathIndicesState = remember(geometry, viewport, viewportWidthPx) {
        derivedStateOf {
            val window = viewport.bounds.value
            val oy = originY.floatValue
            val visRows = when {
                window == null -> 0 until geometry.tops.lastIndex
                oy.isNaN() -> visibleTableRows(geometry.tops, 0f, window.height)
                else -> visibleTableRows(geometry.tops, window.top - oy, window.bottom - oy)
            }
            val scrollX = scrollState.value.toFloat()
            val visCols = if (viewportWidthPx > 0) {
                visibleTableColumns(geometry.columnLefts, scrollX, scrollX + viewportWidthPx)
            } else {
                0 until columns
            }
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
private fun SelectableTableContent(geometry: TableGeometry) {
    val columns = geometry.widths.size
    val rowCount = geometry.tops.lastIndex
    Layout(content = {
        for (row in 0 until rowCount) {
            androidx.compose.runtime.key(row) {
                val base = row * columns
                for (column in 0 until columns) {
                    androidx.compose.runtime.key(column) {
                        TableCellText(geometry.cells[base + column])
                    }
                }
            }
        }
    }) { measurables, _ ->
        val measured = measurables.mapIndexed { index, cell ->
            val column = index % columns
            cell.measure(Constraints.fixedWidth(geometry.widths[column]))
        }
        layout(geometry.width, geometry.height) {
            measured.forEachIndexed { index, cell ->
                val row = index / columns
                val column = index % columns
                cell.placeRelative(geometry.columnLefts[column], geometry.tops[row])
            }
        }
    }
}

@Composable
private fun TableCellText(cell: PreparedTableCell, modifier: Modifier = Modifier) {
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
