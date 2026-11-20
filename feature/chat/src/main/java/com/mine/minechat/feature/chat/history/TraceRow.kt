package com.mine.minechat.feature.chat.history

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.mine.minechat.core.designsystem.component.SegmentTabRow
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.domain.session.*
import com.mine.minechat.core.model.session.SessionEvent
import com.mine.minechat.feature.chat.background.BackgroundDialogScaffold
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val rowMinHeight = 48.dp

@Composable
internal fun TraceRow(row: TraceRecord, time: String, onClick: () -> Unit) {
    val secondary = MaterialTheme.colorScheme.onSurfaceVariant
    Row(
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick).heightIn(min = rowMinHeight)
            .padding(horizontal = Dimens.pageSideInset, vertical = Dimens.spacingXs),
        horizontalArrangement = Arrangement.spacedBy(Dimens.spacingM),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(row.actor.label, style = MaterialTheme.typography.bodyLarge, maxLines = 1)
        Text(row.caption(), Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium,
            color = secondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(time, style = MaterialTheme.typography.labelSmall, color = secondary, maxLines = 1, softWrap = false)
    }
}

private val TraceActor.label get() = when (this) {
    TraceActor.User -> "用户"
    TraceActor.Assistant -> "助手"
    TraceActor.Tool -> "工具"
    TraceActor.Compression -> "压缩"
    TraceActor.Runtime -> "事件"
}

private fun TraceRecord.caption(): String {
    val event = line.event
    if (event.type == "message/stored" || event.type == "message/committed") return line.message?.preview.orEmpty().ifBlank { "消息" }
    if (event.type == "assistant/message") return event.field("preview").orEmpty().ifBlank { "模型响应" }
    val title = if (event.type.startsWith("request/")) "模型请求" else event.title()
    val status = (requestEvents.lastOrNull()?.event ?: event).field("status")
    return listOfNotNull(title, event.field("name") ?: event.field("model"), status?.let(::stateName)).joinToString(" · ")
}

private fun SessionEvent.title(): String = when (type) {
    "message/stored", "message/committed" -> "消息"
    "assistant/message" -> "模型响应"
    "request/start" -> "模型请求"
    "request/first" -> "首个输出"
    "request/end" -> "请求结束"
    "prompt/assembled" -> "提示词组装"
    "tool/call" -> "工具调用"
    "tool/result" -> if (field("isError") == "true") "工具报错" else "工具结果"
    "tool/dispatch/start" -> "执行开始"
    "tool/dispatch/end" -> "执行结束"
    "tool/image-result" -> "图片结果"
    "approval/start" -> "等待审批"
    "approval/end" -> "审批结束"
    "retry/start" -> "等待重试"
    "retry/end" -> "重试等待结束"
    "compression/start" -> "开始压缩"
    "compression/end" -> "压缩结束"
    "run/end" -> "运行结束"
    "run/start" -> "运行开始"
    "run/queued" -> "运行排队"
    "run/recovered" -> "运行恢复"
    "run/record" -> "历史运行"
    "turn/start" -> "回合开始"
    "turn/end" -> "回合结束"
    "step/start" -> "步骤开始"
    "step/end" -> "步骤结束"
    "node/start" -> "流程节点开始"
    "node/end" -> "流程节点结束"
    else -> type
}

@Composable
internal fun TraceDetail(record: TraceRecord, read: suspend (HistoryLine) -> String, dismiss: () -> Unit) {
    val sections = remember(record) { listOfNotNull(record.line, record.prompt) + record.requestEvents }
    var sectionKey by rememberSaveable(record.key) { mutableStateOf(record.line.key) }
    val index = sections.indexOfFirst { it.key == sectionKey }.coerceAtLeast(0)
    val section = sections[index]
    BackHandler(onBack = dismiss)
    BackgroundDialogScaffold(record.actor.label + " · " + record.line.event.title(), dismiss, contentScrollsItself = true) {
        if (sections.size > 1) {
            SegmentTabRow(tabs = sections.map { it.event.title() }, selected = index,
                onSelect = { sectionKey = sections[it].key }, maxVisible = 3)
        }
        key(section.key) {
            val time = remember(section.event.ts) {
                SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.getDefault()).format(Date(section.event.ts))
            }
            Text(time, Modifier.padding(vertical = Dimens.spacingS), style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            val detail by produceState<String?>(null, section) { value = read(section) }
            val chunks = remember(detail) { detail?.chunked(2000) }
            if (chunks == null) LinearProgressIndicator(Modifier.fillMaxWidth())
            else SelectionContainer {
                LazyColumn { items(chunks) { Text(it, style = MaterialTheme.typography.bodySmall) } }
            }
        }
    }
}

@Preview @Composable
private fun TraceRowPreview() {
    MineChatTheme {
        TraceRow(TraceRecord(HistoryLine("e", SessionEvent(1, 0, "s", "tool/result")), TraceActor.Tool), "11-21 14:05:08") {}
    }
}
