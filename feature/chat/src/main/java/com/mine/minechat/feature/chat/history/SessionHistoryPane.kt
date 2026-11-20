package com.mine.minechat.feature.chat.history

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.minechat.core.designsystem.component.EmptyStateHint
import com.mine.minechat.core.designsystem.component.EntityCard
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.domain.session.*
import com.mine.minechat.feature.chat.composer.SessionView
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import org.koin.compose.koinInject

private const val pageSize = 60

@Composable
internal fun SessionHistoryPane(sessionId: String?, view: SessionView, top: Dp, focus: String?, selectRun: (String?) -> Unit) {
    if (sessionId.isNullOrBlank()) { EmptyStateHint("暂无", Modifier.fillMaxSize()); return }
    val query: SessionHistoryQuery = koinInject()
    val stream = remember(sessionId, query) { query.observe(sessionId) }
    val page by stream.collectAsStateWithLifecycle(null)
    var selected by remember { mutableStateOf<HistoryLine?>(null) }
    var earlier by remember { mutableStateOf(emptyList<HistoryLine>()) }
    val scope = rememberCoroutineScope()
    val data = page
    Column(Modifier.fillMaxSize().navigationBarsPadding().padding(top = top)) {
        if (data == null) LinearProgressIndicator(Modifier.fillMaxWidth())
        else if (view == SessionView.Trace) key(focus) {
            val rows = if (data.complete) data.rows else earlier + data.rows
            TraceList(rows, focus, { selectRun(null) }, if (data.complete) null else { {
                scope.launch {
                    val before = rows.firstOrNull()?.index
                    val extra = query.earlier(sessionId, before)
                    earlier = (extra + earlier).distinctBy { it.key }
                }; Unit
            } }) { selected = it }
        } else if (data.complete) StatisticsList(data, selectRun) else LinearProgressIndicator(Modifier.fillMaxWidth())
    }
    selected?.let { row ->
        val detail by produceState<String?>(null, query, row.key) { value = query.detail(sessionId, row) }
        EventDetail(row, detail) { selected = null }
    }
}

@Composable
private fun TraceList(rows: List<HistoryLine>, focus: String?, clear: () -> Unit, loadEarlier: (() -> Unit)?, select: (HistoryLine) -> Unit) {
    val filtered = remember(rows, focus) { if (focus == null) rows else rows.filter {
        val event = it.event
        event.field("runId") == focus.substringBefore('#') && ('#' !in focus || event.stepKey() == focus.substringAfter('#'))
    } }
    if (focus != null) TextButton(onClick = clear) { Text("全部轨迹") }
    if (filtered.isEmpty()) { EmptyStateHint("暂无", Modifier.fillMaxSize()); return }
    var oldest by rememberSaveable { mutableStateOf(filtered[(filtered.size - pageSize).coerceAtLeast(0)].key) }
    val start = remember(filtered, oldest, loadEarlier) {
        if (loadEarlier != null) 0 else filtered.indexOfFirst { it.key == oldest }.coerceAtLeast(0)
    }
    LaunchedEffect(loadEarlier != null, filtered.first().key) { if (loadEarlier != null) oldest = filtered.first().key }
    val visible = remember(filtered, start) { filtered.subList(start, filtered.size).asReversed() }
    val date = remember { SimpleDateFormat("MM-dd HH:mm:ss.SSS", Locale.getDefault()) }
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
    LazyColumn(state = list, reverseLayout = true, contentPadding = PaddingValues(Dimens.pageSideInset),
        verticalArrangement = Arrangement.spacedBy(Dimens.spacingS, androidx.compose.ui.Alignment.Bottom)) {
        items(visible, key = { it.key }) { row ->
            val event = row.event
            val caption = listOfNotNull(date.format(Date(event.ts)), event.stepKey()?.let { "步骤 $it" },
                event.field("attempt")?.let { "尝试 $it" }, event.field("status")?.let(::stateName),
                event.field("name") ?: event.field("model") ?: row.message?.preview).joinToString(" · ")
            EntityCard(title = eventTitle(row), subtitle = caption,
                badge = event.number("durationMs")?.let { "${it} ms" }, onClick = { select(row) })
        }
        if (start > 0 || (loadEarlier != null && filtered.first().event.seq > 0)) item("older") {
            TextButton(onClick = { if (start > 0) oldest = filtered[(start - pageSize).coerceAtLeast(0)].key else loadEarlier?.invoke() }) { Text("更早记录") }
        }
    }
}

internal fun eventTitle(row: HistoryLine): String {
    val event = row.event
    return when (event.type) {
        "session/created" -> "会话创建"
        "message/committed", "message/stored" -> when (event.field("role")) { "User" -> "用户消息"; "Assistant" -> "助手消息"; else -> "消息" }
        "run/queued" -> "运行排队"
        "run/start", "turn/start" -> if (event.type == "run/start") "运行开始" else "回合开始"
        "run/end", "turn/end" -> if (event.type == "run/end") "运行结束" else "回合结束"
        "run/recovered" -> "运行恢复记录"
        "run/record" -> "历史运行"
        "step/start" -> "步骤开始"
        "step/end" -> "步骤结束"
        "request/start" -> "模型请求"
        "request/first" -> "首个输出分片"
        "request/end" -> "模型请求结束"
        "assistant/message" -> "模型响应"
        "prompt/assembled" -> "提示词组装"
        "tool/call" -> "工具调用"
        "tool/result" -> "工具结果"
        "tool/dispatch/start" -> "工具开始执行"
        "tool/dispatch/end" -> "工具执行结束"
        "approval/start" -> "等待审批"
        "approval/end" -> "审批结束"
        "retry/start" -> "重试退避"
        "retry/end" -> "退避结束"
        "compression/start" -> "上下文压缩"
        "compression/end" -> "压缩结束"
        "node/start" -> "流程节点开始"
        "node/end" -> "流程节点结束"
        else -> event.type
    }
}

@Composable
private fun EventDetail(row: HistoryLine, detail: String?, dismiss: () -> Unit) {
    androidx.activity.compose.BackHandler(onBack = dismiss)
    com.mine.minechat.feature.chat.background.BackgroundDialogScaffold(eventTitle(row), dismiss, contentScrollsItself = true) {
        if (detail == null) LinearProgressIndicator(Modifier.fillMaxWidth())
        else {
            val chunks = remember(detail) { detail.chunked(2000) }
            SelectionContainer { LazyColumn { items(chunks) { Text(it, style = MaterialTheme.typography.bodySmall) } } }
        }
    }
}
