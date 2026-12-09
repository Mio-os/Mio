package com.mine.mio.feature.automation

import com.mine.mio.core.model.ChatSession
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

internal data class AutomationScopeFeedback(val saving: Boolean = false, val error: Int? = null)

internal data class AutomationScopeSessionRow(
    val id: String,
    val title: String,
    val activityTime: String,
    val assistantId: String = "",
    val creationTime: String? = null,
)

private val ActivityTimeFormat = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")
private val CreationTimeFormat = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")

internal fun scopeSessionRows(
    sessions: List<ChatSession>,
    untitled: String,
    zone: ZoneId = ZoneId.systemDefault(),
): List<AutomationScopeSessionRow> {
    val rows = sessions.map { session ->
        val updatedAt = session.updatedAt.takeIf { it > 0 } ?: session.createdAt
        AutomationScopeSessionRow(
            id = session.id,
            title = session.title.ifBlank { untitled },
            activityTime = Instant.ofEpochMilli(updatedAt).atZone(zone).format(ActivityTimeFormat),
            assistantId = session.assistantId,
        )
    }
    val counts = rows.groupingBy { it.title to it.activityTime }.eachCount()
    return rows.mapIndexed { index, row ->
        if (counts.getValue(row.title to row.activityTime) > 1) {
            val createdAt = Instant.ofEpochMilli(sessions[index].createdAt).atZone(zone)
            row.copy(creationTime = createdAt.format(CreationTimeFormat))
        } else row
    }
}
