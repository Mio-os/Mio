package com.mine.mio.core.contentui.render

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.MutableFloatState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.layoutId
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFontFamilyResolver
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.constrainHeight
import androidx.compose.ui.unit.constrainWidth
import androidx.compose.ui.unit.dp
import com.mine.mio.core.contentui.ContentPreparationDispatcher
import com.mine.mio.core.contentui.document.DocumentBlock
import com.mine.mio.core.contentui.document.InlineNode
import com.mine.mio.core.contentui.document.TableCellModel
import com.mine.mio.core.contentui.document.TableRowModel
import com.mine.mio.core.contentui.document.TextAlignKind
import com.mine.mio.core.contentui.rememberStablePrepared
import com.mine.mio.core.contentui.selection.inlineSelectionText
import com.mine.mio.core.designsystem.theme.MioTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// 表格单元格私有尺寸（集中声明，见 design/claude/ui-rules.md §3.7）
internal val CellPaddingHorizontal = 8.dp
internal val CellPaddingVertical = 6.dp
internal val MinCellWidth = 56.dp
// 仅小表（≤24 格、无行内公式、且非 Fling 态）在主线程同步构建（Cortex-A53 ≤3-4ms）；
// 更大表格通过前瞻预热 + ContentPreparationDispatcher 异步构建 + 内容感知折行占位，杜绝冷滑卡顿与 56dp 塌缩。
internal const val SyncTableMaxCells = 24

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
    internal val hasLinks = cells.any { hasInlineLink(it.inlines) }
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

private class TableAsyncPrepController {
    private val lock = Any()
    private var inFlightKey: Pair<TableModel, TableEnvironment>? = null
    private var inFlightJob: Job? = null
    @Volatile
    private var lastCompleted: Pair<Pair<TableModel, TableEnvironment>, TableGeometry>? = null

    fun completedFor(model: TableModel, environment: TableEnvironment): TableGeometry? =
        lastCompleted?.takeIf { it.first.first == model && it.first.second == environment }?.second

    fun ensurePreparing(
        scope: CoroutineScope,
        model: TableModel,
        environment: TableEnvironment,
        measurer: TextMeasurer,
        cacheable: Boolean,
        previous: TableGeometry?,
        onReadySignal: (TableGeometry) -> Unit,
    ) {
        val reqKey = model to environment
        val jobToCancel: Job?
        synchronized(lock) {
            if (inFlightKey == reqKey && inFlightJob?.isActive == true) return
            jobToCancel = inFlightJob
            inFlightKey = reqKey
            inFlightJob = scope.launch {
                val ready = withContext(ContentPreparationDispatcher) {
                    TablePreparation.prepare(model, environment, measurer, cacheable, previous)
                }
                val stillCurrent = synchronized(lock) {
                    if (inFlightKey == reqKey) {
                        inFlightKey = null
                        inFlightJob = null
                        lastCompleted = reqKey to ready
                        true
                    } else {
                        false
                    }
                }
                if (stillCurrent) {
                    // Only write Compose Snapshot state here; LayoutNode draw/semantics invalidation
                    // always executes strictly on the UI thread inside Layout MeasurePolicy.
                    onReadySignal(ready)
                }
            }
        }
        jobToCancel?.cancel()
    }

    fun cancel() {
        val job: Job?
        synchronized(lock) {
            job = inFlightJob
            inFlightJob = null
            inFlightKey = null
        }
        job?.cancel()
    }
}

private data class PreparedSelectableTable(
    val model: TableModel,
    val cells: List<PreparedTableCell>,
)

// Markdown 表格（GFM pipe table / HTML table）：shapes.small 圆角 + outlineVariant 边框、无内部网格线。
// 零 BoxWithConstraints 嵌套子组合：通过叶节点 Layout MeasurePolicy 直接读取 horizontalScroll 传入的
// constraints.minWidth；共享线程安全 cacheSize=0 TextMeasurer；阅读态走 TableViewportCullNode 范围门控直绘，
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
    val viewport = LocalContentViewport.current
    Box(
        modifier = modifier
            .fillMaxWidth()
            .clip(shape)
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, shape),
    ) {
        val scrollModifier = Modifier.fillMaxWidth().horizontalScroll(scrollState)
        if (viewport != null) {
            CanvasTableLayout(
                blockId = table.blockId,
                model = model,
                htmlEnabled = htmlEnabled,
                viewport = viewport,
                scrollState = scrollState,
                modifier = scrollModifier,
            )
        } else {
            SelectableTableLayout(
                model = model,
                htmlEnabled = htmlEnabled,
                modifier = scrollModifier,
            )
        }
    }
}

@Composable
private fun CanvasTableLayout(
    blockId: String,
    model: TableModel,
    htmlEnabled: Boolean,
    viewport: ContentViewport,
    scrollState: ScrollState,
    modifier: Modifier,
) {
    val paragraph = paragraphEnvironment(htmlEnabled)
    val density = LocalDensity.current
    val resolver = LocalFontFamilyResolver.current
    val direction = LocalLayoutDirection.current
    val cacheable = LocalCacheableContent.current
    val availableWidthHintPx = LocalAvailableContentWidthPx.current
    val uriHandler = LocalUriHandler.current
    val cullObserver = LocalTableCullObserver.current
    val coroutineScope = rememberCoroutineScope()
    val measurer = ParagraphLayoutCache.getOrCreateMeasurer(density, direction, resolver)

    val holder = remember(blockId, model.hasInlineMath) {
        TableCanvasHolder(if (model.hasInlineMath) mutableFloatStateOf(Float.NaN) else null)
    }
    val readyRevision = remember(blockId) { mutableIntStateOf(0) }
    val initialOverlay = if (model.hasInlineMath && availableWidthHintPx > 0) {
        remember(blockId, model, paragraph, availableWidthHintPx, density, resolver, direction, cacheable) {
            val env = buildTableEnvironment(paragraph, availableWidthHintPx, density, resolver, direction)
            TablePreparation.get(model, env, promoteToMain = cacheable)
        }
    } else {
        null
    }
    val mathOverlayGeometry = remember(blockId) { mutableStateOf(initialOverlay) }
    val prepController = remember(blockId) { TableAsyncPrepController() }
    DisposableEffect(prepController) { onDispose { prepController.cancel() } }

    val tapModifier = if (model.hasLinks) {
        Modifier.pointerInput(holder, uriHandler) {
            val touchSlop = viewConfiguration.touchSlop
            val longPressTimeoutMs = viewConfiguration.longPressTimeoutMillis
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = true)
                val g = holder.geometry ?: return@awaitEachGesture
                val padH = g.layoutKey.horizontal.toFloat()
                val padV = g.layoutKey.vertical.toFloat()
                if (hitTestTableLink(g, down.position, padH, padV) == null) return@awaitEachGesture
                val downTime = down.uptimeMillis
                var movedPastSlop = false
                while (true) {
                    val event = awaitPointerEvent()
                    val change = event.changes.firstOrNull { it.id == down.id } ?: break
                    if (change.isConsumed) break
                    if (!change.pressed) {
                        if (!movedPastSlop && change.uptimeMillis - downTime < longPressTimeoutMs) {
                            val currentGeo = holder.geometry ?: break
                            if (handleTableLinkTap(
                                    currentGeo,
                                    change.position,
                                    currentGeo.layoutKey.horizontal.toFloat(),
                                    currentGeo.layoutKey.vertical.toFloat(),
                                    uriHandler::openUri,
                                )
                            ) {
                                change.consume()
                            }
                        }
                        break
                    }
                    if ((change.position - down.position).getDistance() > touchSlop) {
                        movedPastSlop = true
                        break
                    }
                }
            }
        }
    } else {
        Modifier
    }

    Layout(
        modifier = modifier
            .then(tapModifier)
            .then(TableViewportCullElement(holder, viewport, scrollState, cullObserver)),
        content = {
            if (model.hasInlineMath) {
                val overlayGeo = mathOverlayGeometry.value
                val mathOrigin = holder.mathOriginY
                if (overlayGeo != null && mathOrigin != null) {
                    InlineMathTableOverlay(
                        geometry = overlayGeo,
                        viewport = viewport,
                        originY = mathOrigin,
                        scrollState = scrollState,
                        viewportWidthPx = holder.viewportWidthPx,
                    )
                }
            }
        },
    ) { measurables, constraints ->
        // 仅订阅异步准备完成版本号（组合体不读，零滚动/完成期多余重组）。
        readyRevision.intValue
        val viewportWidthPx = constraints.minWidth.takeIf { it > 0 } ?: availableWidthHintPx
        if (viewportWidthPx <= 0) {
            val estHeight = constraints.constrainHeight(estimateTableModelHeightPx(model, 0, this))
            val estWidth = constraints.constrainWidth(0)
            return@Layout layout(estWidth, estHeight) {}
        }
        val environment = buildTableEnvironment(paragraph, viewportWidthPx, density, resolver, direction)
        val cached = TablePreparation.get(model, environment, promoteToMain = cacheable)
            ?: prepController.completedFor(model, environment)
        val resolved = cached ?: if (
            !model.hasInlineMath &&
            model.cells.size <= SyncTableMaxCells &&
            !viewport.isScrolling
        ) {
            TablePreparation.prepareSync(
                model = model,
                environment = environment,
                measurer = measurer,
                cacheable = cacheable,
                previous = holder.geometry,
            )
        } else {
            null
        }
        if (!isLookingAhead) {
            if (resolved != null) {
                // Immediately cancel any stale async job (e.g. pre-rotation width) so it cannot overwrite holder later.
                prepController.cancel()
            } else {
                prepController.ensurePreparing(
                    scope = coroutineScope,
                    model = model,
                    environment = environment,
                    measurer = measurer,
                    cacheable = cacheable,
                    previous = holder.geometry,
                ) { ready ->
                    if (model.hasInlineMath) {
                        holder.pendingOverlayGeometry = ready
                        mathOverlayGeometry.value = ready
                    }
                    readyRevision.intValue++
                }
            }
        }
        val activeGeometry = resolved ?: holder.geometry
        if (activeGeometry == null) {
            if (!isLookingAhead) holder.updateGeometry(null, viewportWidthPx)
            val estHeight = constraints.constrainHeight(estimateTableModelHeightPx(model, viewportWidthPx, this))
            val estWidth = constraints.constrainWidth(viewportWidthPx.coerceAtLeast(1))
            layout(estWidth, estHeight) {}
        } else {
            if (!isLookingAhead) {
                holder.updateGeometry(activeGeometry, viewportWidthPx)
                if (model.hasInlineMath &&
                    mathOverlayGeometry.value !== activeGeometry &&
                    holder.pendingOverlayGeometry !== activeGeometry
                ) {
                    holder.pendingOverlayGeometry = activeGeometry
                    coroutineScope.launch { mathOverlayGeometry.value = activeGeometry }
                }
            }
            val resolvedW = constraints.constrainWidth(activeGeometry.width)
            val resolvedH = constraints.constrainHeight(activeGeometry.height)
            val overlayPlaceables = if (measurables.isNotEmpty()) {
                val fixed = Constraints.fixed(resolvedW, resolvedH)
                measurables.map { it.measure(fixed) }
            } else {
                emptyList()
            }
            layout(resolvedW, resolvedH) {
                overlayPlaceables.forEach { it.placeRelative(0, 0) }
            }
        }
    }
}

@Composable
private fun InlineMathTableOverlay(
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
private fun SelectableTableLayout(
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
