package com.mine.minechat.feature.chat.history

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
import com.mine.minechat.core.designsystem.component.EmptyStateHint
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.domain.session.*
import com.mine.minechat.feature.chat.composer.SessionView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.koin.compose.koinInject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private const val pageSize = 60

@Composable
internal fun SessionHistoryPane(sessionId: String?, view: SessionView, top: Dp, focus: String?, selectRun: (String?) -> Unit) {
    if (sessionId.isNullOrBlank()) { EmptyStateHint("暂无", Modifier.fillMaxSize()); return }
    val query: SessionHistoryQuery = koinInject()
    key(sessionId) {
        val stream = remember(query) { query.observe(sessionId) }
        val page by stream.collectAsStateWithLifecycle(null)
        Column(Modifier.fillMaxSize().navigationBarsPadding().padding(top = top)) {
            val data = page
            when {
                data == null -> LinearProgressIndicator(Modifier.fillMaxWidth())
                view == SessionView.Trace -> TracePane(sessionId, data, query, focus) { selectRun(null) }
                data.complete -> StatisticsList(data, selectRun)
                else -> LinearProgressIndicator(Modifier.fillMaxWidth())
            }
        }
    }
}

@Composable
private fun TracePane(sessionId: String, page: HistoryPage, query: SessionHistoryQuery, focus: String?, clear: () -> Unit) {
    var extended by remember(page) { mutableStateOf(page) }
    var loading by remember(page) { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val filtered = remember(extended, focus) {
        if (focus == null) extended.trace else traceRecords(extended.rows.filter {
            val event = it.event
            event.field("runId") == focus.substringBefore('#') && ('#' !in focus || event.stepKey() == focus.substringAfter('#'))
        }, includeRuntime = true)
    }
    if (focus != null) TextButton(onClick = clear) { Text("全部轨迹") }
    val before = extended.rows.firstOrNull()?.index
    val more = !extended.complete && before != null && before.event.seq > 0
    var selected by rememberSaveable(focus) { mutableStateOf<String?>(null) }
    key(focus) {
        TraceList(filtered, more, {
            if (!loading) scope.launch {
                loading = true
                try {
                    val older = query.earlier(sessionId, before)
                    val current = extended
                    if (older.isNotEmpty()) extended = withContext(Dispatchers.Default) { page.copy(rows = older + current.rows) }
                } finally { loading = false }
            }
        }) { selected = it.key }
    }
    selected?.let { id ->
        filtered.find { it.key == id }?.let { row ->
            TraceDetail(row, { query.detail(sessionId, it) }) { selected = null }
        }
    }
}

@Composable
private fun TraceList(rows: List<TraceRecord>, more: Boolean, loadEarlier: () -> Unit, select: (TraceRecord) -> Unit) {
    if (rows.isEmpty()) {
        if (more) TextButton(onClick = loadEarlier) { Text("更早记录") }
        EmptyStateHint("暂无", Modifier.fillMaxSize())
        return
    }
    var oldest by rememberSaveable { mutableStateOf(rows[(rows.size - pageSize).coerceAtLeast(0)].key) }
    val start = remember(rows, oldest, more) { if (more) 0 else rows.indexOfFirst { it.key == oldest }.coerceAtLeast(0) }
    LaunchedEffect(more, rows.first().key) { if (more) oldest = rows.first().key }
    val visible = remember(rows, start) { rows.subList(start, rows.size).asReversed() }
    val date = remember { SimpleDateFormat("MM-dd HH:mm:ss", Locale.getDefault()) }
    val list = rememberLazyListState()
    val tolerance = with(LocalDensity.current) { Dimens.spacingXl.roundToPx() }
    var following by remember(list) { mutableStateOf(list.firstVisibleItemIndex == 0 && list.firstVisibleItemScrollOffset <= tolerance) }
    LaunchedEffect(list, tolerance) {
        snapshotFlow { list.isScrollInProgress to (list.firstVisibleItemIndex == 0 && list.firstVisibleItemScrollOffset <= tolerance) }
            .collect { (moving, nearEnd) -> if (moving) following = nearEnd }
    }
    LaunchedEffect(visible.first().key) {
        if (following && !list.isScrollInProgress) list.scrollToItem(0)
    }
    LazyColumn(state = list, reverseLayout = true, contentPadding = PaddingValues(vertical = Dimens.spacingS),
        verticalArrangement = Arrangement.Bottom) {
        items(visible, key = { it.key }) { row ->
            val time = remember(row.line.event.ts, date) { date.format(Date(row.line.event.ts)) }
            TraceRow(row, time) { select(row) }
        }
        if (start > 0 || more) item("older") {
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                TextButton(onClick = {
                    if (start > 0) oldest = rows[(start - pageSize).coerceAtLeast(0)].key else loadEarlier()
                }) { Text("更早记录") }
            }
        }
    }
}
