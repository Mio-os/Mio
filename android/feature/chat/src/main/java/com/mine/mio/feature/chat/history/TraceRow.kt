package com.mine.mio.feature.chat.history

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.mio.core.designsystem.theme.style.SurfaceSlot
import com.mine.mio.core.designsystem.theme.style.mioShapes
import com.mine.mio.core.designsystem.theme.style.mioCodeFontFamily
import com.mine.mio.core.designsystem.theme.style.surface
import com.mine.mio.core.designsystem.theme.styleColors
import com.mine.mio.core.designsystem.theme.textColors
import com.mine.mio.core.domain.session.HistoryLine
import com.mine.mio.core.domain.session.TraceActor
import com.mine.mio.core.domain.session.TraceRecord
import com.mine.mio.core.domain.session.field
import com.mine.mio.core.model.session.SessionEvent
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

private val rowMinHeight = 48.dp
private val actorBadgeCorner = 6.dp
private val actorBadgePaddingH = 6.dp
private val actorBadgePaddingV = 2.dp

@Composable
internal fun TraceRow(row: TraceRecord, time: String, onClick: () -> Unit) {
    val error = isErrorStatus(row.resolvedStatus())
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .heightIn(min = rowMinHeight)
            .padding(horizontal = Dimens.pageSideInset, vertical = Dimens.spacingXs),
        horizontalArrangement = Arrangement.spacedBy(Dimens.spacingS),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ActorTag(row.actor, error = error)
        Text(
            text = row.caption(),
            modifier = Modifier.weight(1f),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.textColors.primary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            text = time,
            style = MaterialTheme.typography.labelSmall,
            fontFamily = MaterialTheme.mioCodeFontFamily,
            color = MaterialTheme.textColors.tertiary,
            maxLines = 1,
            softWrap = false,
        )
    }
}

@Composable
private fun ActorTag(actor: TraceActor, error: Boolean) {
    val engine = LocalSurfaceEngine.current
    val slot = when {
        error -> SurfaceSlot.DialogInset
        actor == TraceActor.Assistant -> SurfaceSlot.Badge
        else -> SurfaceSlot.DialogInset
    }
    val content = when {
        error -> MaterialTheme.textColors.danger
        actor == TraceActor.Tool -> MaterialTheme.styleColors.colorScheme.tertiary
        actor == TraceActor.Assistant -> engine.badgeContentColor()
        else -> MaterialTheme.styleColors.colorScheme.onSurfaceVariant
    }
    Box(
        modifier = Modifier.surface(
            engine.surface(slot, null),
            MaterialTheme.mioShapes.shapeFor(actorBadgeCorner),
        ),
    ) {
        Text(
            text = actor.displayLabel(),
            style = MaterialTheme.typography.labelSmall,
            color = content,
            maxLines = 1,
            modifier = Modifier.padding(horizontal = actorBadgePaddingH, vertical = actorBadgePaddingV),
        )
    }
}

private fun TraceRecord.caption(): String {
    val event = line.event
    if (event.type == "message/stored" || event.type == "message/committed") {
        return line.message?.preview.orEmpty().ifBlank { "消息" }
    }
    if (event.type == "assistant/message") {
        return event.field("preview").orEmpty().ifBlank { "模型响应" }
    }
    if (isRequestRecord()) {
        val model = event.field("model")
        return if (model != null) "模型请求 · $model" else "模型请求"
    }
    if (isToolRecord()) {
        val name = event.field("name") ?: toolEvents.firstNotNullOfOrNull { it.event.field("name") }
        return if (name != null) "工具 · $name" else event.eventTitle()
    }
    val extra = event.field("name")
        ?: event.field("model")
        ?: event.field("reason")?.let(::stateName)
    return listOfNotNull(event.eventTitle(), extra).joinToString(" · ")
}

@Preview(showBackground = true)
@Composable
private fun TraceRowPreview() {
    val req = TraceRecord(
        line = HistoryLine(
            "e1",
            SessionEvent(1, 1_730_000_000_000L, "s", "request/start", buildJsonObject { put("model", "gemini-2.5-pro") }),
        ),
        actor = TraceActor.Assistant,
    )
    val tool = TraceRecord(
        line = HistoryLine(
            "e3",
            SessionEvent(3, 1_730_000_003_000L, "s", "tool/call", buildJsonObject { put("name", "google_search"); put("callId", "c1") }),
        ),
        actor = TraceActor.Tool,
    )
    MioTheme {
        Column {
            TraceRow(req, "11-28 14:05:08") {}
            TraceRow(tool, "11-28 14:05:10") {}
        }
    }
}
