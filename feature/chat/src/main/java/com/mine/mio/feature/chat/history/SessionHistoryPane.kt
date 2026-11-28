package com.mine.mio.feature.chat.history

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.mio.core.designsystem.component.EmptyStateHint
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.domain.session.*
import com.mine.mio.feature.chat.composer.SessionView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.koin.compose.koinInject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private const val pageSize = 60
private const val historyProgressDelayMillis = 120L
private const val traceTailOffset = Int.MAX_VALUE / 2

@Composable
internal fun SessionHistoryPane(
    sessionId: String?,
    view: SessionView,
    top: Dp,
    focus: String?,
    cachedPage: HistoryPage? = null,
    onPageLoaded: (String, HistoryPage) -> Unit = { _, _ -> },
    selectRun: (String?) -> Unit,
) {
    if (sessionId.isNullOrBlank()) { EmptyStateHint("暂无", Modifier.fillMaxSize()); return }
    val query: SessionHistoryQuery = koinInject()
    val navBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    key(sessionId) {
        val stream = remember(query) { query.observe(sessionId) }
        val page by stream.collectAsStateWithLifecycle(initialValue = cachedPage)
        LaunchedEffect(sessionId, page) { page?.let { onPageLoaded(sessionId, it) } }
        val data = page
        val waiting = data == null || (view == SessionView.Stats && !data.complete)
        var showProgress by remember(sessionId, view) { mutableStateOf(false) }
        LaunchedEffect(waiting) {
            if (waiting) {
                delay(historyProgressDelayMillis)
                showProgress = true
            } else {
                showProgress = false
            }
        }
        Box(Modifier.fillMaxSize()) {
            when {
                data == null -> Unit
                view == SessionView.Trace -> TracePane(sessionId, data, query, focus, top, navBottom) { selectRun(null) }
                data.complete -> StatisticsList(data, top, navBottom, selectRun)
            }
            AnimatedVisibility(
                visible = showProgress,
                enter = fadeIn(tween(120)),
                exit = fadeOut(tween(100)),
                modifier = Modifier.align(Alignment.TopCenter).padding(top = top),
            ) {
                LinearProgressIndicator(Modifier.fillMaxWidth())
            }
        }
    }
}

@Composable
private fun TracePane(
    sessionId: String,
    page: HistoryPage,
    query: SessionHistoryQuery,
    focus: String?,
    top: Dp,
    bottom: Dp,
    clear: () -> Unit,
) {
    var extended by remember(page) { mutableStateOf(page) }
    var loading by remember(page) { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val filtered = remember(extended, focus) {
        if (focus == null) extended.trace else extended.focusedTrace(focus.substringBefore('#'), focus.substringAfter('#', "").ifEmpty { null })
    }
    val before = extended.rows.firstOrNull()?.index
    val more = !extended.complete && before != null && before.event.seq > 0
    var selected by rememberSaveable(focus) { mutableStateOf<String?>(null) }
    val loadEarlier: () -> Unit = {
        if (!loading) scope.launch {
            loading = true
            try {
                val older = query.earlier(sessionId, before)
                val current = extended
                if (older.isNotEmpty()) extended = withContext(Dispatchers.Default) { page.copy(rows = older + current.rows) }
            } finally { loading = false }
        }
    }
    Column(Modifier.fillMaxSize()) {
        if (focus != null) {
            TextButton(onClick = clear, modifier = Modifier.padding(top = top)) { Text("全部轨迹") }
        }
        val listTop = if (focus != null) Dimens.spacingS else top + Dimens.spacingS
        key(focus) {
            TraceList(filtered, more, focus != null, listTop, bottom, loadEarlier) { selected = it.key }
        }
    }
    selected?.let { id ->
        filtered.find { it.key == id }?.let { row ->
            TraceDetail(row, { query.detail(sessionId, it) }) { selected = null }
        }
    }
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
                TextButton(
                    onClick = loadEarlier,
                    modifier = Modifier.align(Alignment.TopCenter).padding(top = topInset),
                ) { Text("更早记录") }
            }
            EmptyStateHint("暂无", Modifier.fillMaxSize())
        }
        return
    }
    var oldest by rememberSaveable { mutableStateOf(rows[(rows.size - pageSize).coerceAtLeast(0)].key) }
    val start = remember(rows, oldest, more) { if (more) 0 else rows.indexOfFirst { it.key == oldest }.coerceAtLeast(0) }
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
    val tolerance = with(LocalDensity.current) { Dimens.spacingXl.roundToPx() }
    var following by remember(list, focused) { mutableStateOf(!focused) }
    var previousFirstKey by remember(list) { mutableStateOf(visible.first().key) }
    LaunchedEffect(list, tolerance) {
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
    LaunchedEffect(visible.last().key) {
        if (following && !list.isScrollInProgress) {
            list.scrollToItem((totalCount - 1).coerceAtLeast(0), traceTailOffset)
            list.scrollToItem(list.firstVisibleItemIndex, list.firstVisibleItemScrollOffset)
        }
    }
    LazyColumn(
        state = list,
        contentPadding = PaddingValues(top = topInset, bottom = bottomInset + Dimens.spacingS),
        modifier = Modifier.fillMaxSize(),
    ) {
        if (hasOlder) item("older") {
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                TextButton(onClick = {
                    if (start > 0) oldest = rows[(start - pageSize).coerceAtLeast(0)].key else loadEarlier()
                }) { Text("更早记录") }
            }
        }
        items(visible, key = { it.key }) { row ->
            val time = remember(row.line.event.ts, date) { date.format(Date(row.line.event.ts)) }
            TraceRow(row, time) { select(row) }
        }
    }
}

private fun androidx.compose.foundation.lazy.LazyListState.isNearBottom(tolerancePx: Int): Boolean {
    val info = layoutInfo
    val last = info.visibleItemsInfo.lastOrNull() ?: return true
    return last.index == info.totalItemsCount - 1 && last.offset + last.size <= info.viewportEndOffset + tolerancePx
}
