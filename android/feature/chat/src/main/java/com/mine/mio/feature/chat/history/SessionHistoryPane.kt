package com.mine.mio.feature.chat.history

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.mio.core.designsystem.component.CardGroupSkeleton
import com.mine.mio.core.designsystem.component.EmptyStateHint
import com.mine.mio.core.designsystem.component.MioDivider
import com.mine.mio.core.designsystem.component.MioTextButton
import androidx.compose.material3.MaterialTheme
import com.mine.mio.core.designsystem.theme.mioSpacing
import com.mine.mio.core.domain.session.HistoryPage
import com.mine.mio.core.domain.session.SessionHistoryQuery
import com.mine.mio.core.domain.session.TraceRecord
import com.mine.mio.feature.chat.composer.SessionView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.koin.compose.koinInject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import com.mine.mio.core.designsystem.theme.mioBaselines

private const val pageSize = 60
private const val traceTailOffset = Int.MAX_VALUE / 2

@Composable
internal fun SessionHistoryPane(
    sessionId: String?,
    view: SessionView,
    top: Dp,
    cachedPage: HistoryPage? = null,
    onPageLoaded: (String, HistoryPage) -> Unit = { _, _ -> },
    onOpenTraceDetail: (String, TraceRecord) -> Unit = { _, _ -> },
) {
    if (sessionId.isNullOrBlank()) {
        EmptyStateHint("暂无", Modifier.fillMaxSize())
        return
    }
    val query: SessionHistoryQuery = koinInject()
    val navBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    androidx.compose.runtime.key(sessionId) {
        val stream = remember(query) { query.observe(sessionId) }
        val page by stream.collectAsStateWithLifecycle(initialValue = cachedPage)
        LaunchedEffect(sessionId, page) { page?.let { onPageLoaded(sessionId, it) } }
        val data = page
        Box(Modifier.fillMaxSize()) {
            val ready = data != null && (view != SessionView.Stats || data.complete)
            com.mine.mio.core.designsystem.component.LoadableContent(
                loaded = ready,
                modifier = Modifier.fillMaxSize(),
                placeholder = {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(
                                start = MaterialTheme.mioBaselines.pageSideInset,
                                end = MaterialTheme.mioBaselines.pageSideInset,
                                top = top + MaterialTheme.mioSpacing.m,
                                bottom = navBottom + MaterialTheme.mioBaselines.pageSideInset,
                            ),
                    ) {
                        CardGroupSkeleton(groups = 2, rowsPerGroup = 4)
                    }
                },
            ) {
                val loadedPage = data ?: return@LoadableContent
                if (view == SessionView.Trace) {
                    TracePane(
                        sessionId = sessionId,
                        page = loadedPage,
                        query = query,
                        top = top,
                        bottom = navBottom,
                        onSelect = { record -> onOpenTraceDetail(sessionId, record) },
                    )
                } else {
                    StatisticsList(page = loadedPage, topInset = top, bottomInset = navBottom)
                }
            }
        }
    }
}

@Composable
private fun TracePane(
    sessionId: String,
    page: HistoryPage,
    query: SessionHistoryQuery,
    top: Dp,
    bottom: Dp,
    onSelect: (TraceRecord) -> Unit,
) {
    var extended by remember(page) { mutableStateOf(page) }
    var loading by remember(page) { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val before = extended.rows.firstOrNull()?.index
    val more = !extended.complete && before != null && before.event.seq > 0
    val loadEarlier: () -> Unit = {
        if (!loading) scope.launch {
            loading = true
            try {
                val current = extended
                val cursor = current.rows.firstOrNull()?.index ?: return@launch
                val older = query.earlier(sessionId, cursor)
                extended = if (older.isNotEmpty()) {
                    withContext(Dispatchers.Default) { current.copy(rows = older + current.rows) }
                } else {
                    current.copy(complete = true)
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (t: Throwable) {
                com.mine.mio.core.model.log.MineLog.w("SessionHistoryPane", "加载更早记录失败: ${t.message}")
            } finally {
                loading = false
            }
        }
    }
    TraceList(
        rows = extended.trace,
        more = more,
        focused = false,
        topInset = top + MaterialTheme.mioSpacing.s,
        bottomInset = bottom,
        loadEarlier = loadEarlier,
        select = onSelect,
    )
}

@Composable
internal fun TraceList(
    rows: List<TraceRecord>,
    more: Boolean,
    focused: Boolean,
    topInset: Dp,
    bottomInset: Dp,
    loadEarlier: () -> Unit,
    select: (TraceRecord) -> Unit,
) {
    if (rows.isEmpty()) {
        Box(Modifier.fillMaxSize()) {
            if (more) {
                MioTextButton(
                    onClick = loadEarlier,
                    modifier = Modifier.align(Alignment.TopCenter).padding(top = topInset),
                ) { Text("更早记录") }
            }
            EmptyStateHint("暂无", Modifier.fillMaxSize())
        }
        return
    }
    var oldest by rememberSaveable { mutableStateOf(rows[(rows.size - pageSize).coerceAtLeast(0)].key) }
    val start = remember(rows, oldest, more) {
        if (more) 0 else rows.indexOfFirst { it.key == oldest }.coerceAtLeast(0)
    }
    LaunchedEffect(more, rows.first().key) { if (more) oldest = rows.first().key }
    val visible = remember(rows, start) { rows.subList(start, rows.size) }
    val hasOlder = start > 0 || more
    val headerCount = if (hasOlder) 1 else 0
    val totalCount = visible.size + headerCount
    val date = remember { SimpleDateFormat("MM-dd HH:mm:ss", Locale.getDefault()) }
    val list = rememberLazyListState(
        initialFirstVisibleItemIndex = if (focused) 0 else (totalCount - 1).coerceAtLeast(0),
        initialFirstVisibleItemScrollOffset = if (focused) 0 else traceTailOffset,
    )
    val nearBottomToleranceDp = MaterialTheme.mioSpacing.xxl
    val tolerance = with(LocalDensity.current) { nearBottomToleranceDp.roundToPx() }
    var following by remember(list, focused) { mutableStateOf(!focused) }
    var previousFirstKey by remember(list) { mutableStateOf(visible.first().key) }
    LaunchedEffect(list, focused, tolerance) {
        snapshotFlow { list.isScrollInProgress to list.isNearBottom(tolerance) }
            .collect { (moving, nearEnd) -> if (moving) following = nearEnd }
    }
    LaunchedEffect(visible.first().key) {
        val currentFirst = visible.first().key
        if (currentFirst != previousFirstKey) {
            val anchor = visible.indexOfFirst { it.key == previousFirstKey }
            previousFirstKey = currentFirst
            if (anchor > 0) list.scrollToItem(anchor + headerCount)
        }
    }
    LaunchedEffect(following, visible.last().key) {
        if (following && !list.isScrollInProgress) {
            list.scrollToItem((totalCount - 1).coerceAtLeast(0), traceTailOffset)
            list.scrollToItem(list.firstVisibleItemIndex, list.firstVisibleItemScrollOffset)
        }
    }
    LazyColumn(
        state = list,
        contentPadding = PaddingValues(top = topInset, bottom = bottomInset + MaterialTheme.mioSpacing.s),
        modifier = Modifier.fillMaxSize(),
    ) {
        if (hasOlder) item(key = "older", contentType = "load-older") {
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                MioTextButton(onClick = {
                    if (start > 0) oldest = rows[(start - pageSize).coerceAtLeast(0)].key else loadEarlier()
                }) { Text("更早记录") }
            }
        }
        items(visible, key = { it.key }, contentType = { "trace-row" }) { row ->
            val time = remember(row.line.event.ts, date) { date.format(Date(row.line.event.ts)) }
            TraceRow(row, time) { select(row) }
            MioDivider(
                modifier = Modifier.padding(horizontal = MaterialTheme.mioBaselines.pageSideInset),
            )
        }
    }
}

private fun androidx.compose.foundation.lazy.LazyListState.isNearBottom(tolerancePx: Int): Boolean {
    val info = layoutInfo
    val last = info.visibleItemsInfo.lastOrNull() ?: return true
    return last.index == info.totalItemsCount - 1 && last.offset + last.size <= info.viewportEndOffset + tolerancePx
}
