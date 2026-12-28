package com.mine.mio.core.contentui.render

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFontFamilyResolver
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.constrainHeight
import androidx.compose.ui.unit.constrainWidth
import androidx.compose.ui.unit.dp
import com.mine.mio.core.contentui.ContentPreparationDispatcher
import com.mine.mio.core.contentui.document.DocumentBlock
import com.mine.mio.core.contentui.document.InlineNode
import com.mine.mio.core.contentui.document.TableRowModel
import com.mine.mio.core.contentui.document.TextAlignKind
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.mine.mio.core.designsystem.theme.mioBorders
import com.mine.mio.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.mio.core.designsystem.theme.style.SurfaceFill
import com.mine.mio.core.designsystem.theme.style.SurfaceSlot
import com.mine.mio.core.designsystem.theme.style.SurfaceStroke
import com.mine.mio.core.designsystem.theme.style.SurfaceStyle
import com.mine.mio.core.designsystem.theme.style.surface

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
    val contentColors = rememberMarkdownContentColors()
    val tableSurface = if (LocalMarkdownContentColors.current != null) {
        SurfaceStyle(
            fill = SurfaceFill.Solid(Color.Transparent),
            stroke = SurfaceStroke(MaterialTheme.mioBorders.hairline, contentColors.tableBorder),
        )
    } else {
        LocalSurfaceEngine.current.surface(SurfaceSlot.Details, null).respectMessageSurface()
    }
    Box(
        modifier = modifier
            .fillMaxWidth()
            .surface(tableSurface, shape, null)
            .clip(shape),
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
    val uriHandler = LocalUriHandler.current
    val cullObserver = LocalTableCullObserver.current
    val coroutineScope = rememberCoroutineScope()
    val measurer = ParagraphLayoutCache.getOrCreateMeasurer(density, direction, resolver)

    val holder = remember(blockId, model.hasInlineMath) {
        TableCanvasHolder(if (model.hasInlineMath) mutableFloatStateOf(Float.NaN) else null)
    }
    val readyRevision = remember(blockId) { mutableIntStateOf(0) }
    val mathOverlayGeometry = remember(blockId) { mutableStateOf<TableGeometry?>(null) }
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
        val viewportWidthPx = constraints.minWidth.takeIf { it > 0 } ?: 0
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
