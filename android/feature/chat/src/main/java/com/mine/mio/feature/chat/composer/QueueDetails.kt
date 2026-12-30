package com.mine.mio.feature.chat.composer

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.component.MioDivider
import com.mine.mio.core.designsystem.component.MioIconButton
import com.mine.mio.core.designsystem.component.MioTextButton
import com.mine.mio.core.designsystem.icon.LocalMioIconPack
import com.mine.mio.core.designsystem.icon.MioIconKey
import com.mine.mio.core.designsystem.theme.styleColors
import com.mine.mio.core.domain.session.PendingMessage
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.RunSource
import com.mine.mio.feature.chat.R

private val rowPadding = 4.dp
private val actionSize = 36.dp
private val actionIconSize = 16.dp

internal enum class PendingTaskSection(val titleRes: Int) {
    User(R.string.chat_task_queue),
    Receipt(R.string.chat_task_receipts),
    Other(R.string.chat_task_other_queue);

    // 已展开的用户队列只对打开它时的 run 有效，换轮后需重新展开。
    fun panelKey(runId: String?): String = if (this == User && runId != null) "$name/$runId" else name
}

@Composable
internal fun pendingTaskItems(
    pending: List<PendingMessage>,
    activeRunId: String?,
    onPromote: ((String) -> Unit)?,
    onStopAndSend: (runId: String, pendingId: String) -> Unit,
    onEdit: (String) -> Unit,
    onRemove: (String) -> Unit,
): List<TaskItem> {
    val sections = remember(pending) {
        pending.groupBy { item ->
            when {
                item.kind == PendingMessage.Kind.RECEIPT || item.source == RunSource.SUBAGENT -> PendingTaskSection.Receipt
                item.source == RunSource.USER -> PendingTaskSection.User
                else -> PendingTaskSection.Other
            }
        }
    }
    return PendingTaskSection.entries.mapNotNull { section ->
        val items = sections[section] ?: return@mapNotNull null
        val title = stringResource(section.titleRes, items.size)
        val editable = section == PendingTaskSection.User
        val stopAndSend: ((String) -> Unit)? = if (editable && activeRunId != null) {
            { pendingId -> onStopAndSend(activeRunId, pendingId) }
        } else null
        TaskItem(section.panelKey(activeRunId), title) {
            QueueDetails(items, onPromote.takeIf { editable }, stopAndSend, onEdit.takeIf { editable }, onRemove)
        }
    }
}

@Composable
private fun QueueDetails(
    pending: List<PendingMessage>,
    onPromote: ((String) -> Unit)?,
    onStopAndSend: ((String) -> Unit)?,
    onEdit: ((String) -> Unit)?,
    onRemove: (String) -> Unit,
) {
    pending.forEachIndexed { index, item ->
        key(item.id) {
            if (index != 0) MioDivider()
            val turn = item.kind == PendingMessage.Kind.TURN
            QueueDetailRow(
                item = item,
                onPromote = if (turn && onPromote != null) ({ onPromote(item.id) }) else null,
                onStopAndSend = if (turn && onStopAndSend != null) ({ onStopAndSend(item.id) }) else null,
                onEdit = onEdit?.let { edit -> { edit(item.id) } },
                onRemove = { onRemove(item.id) },
            )
        }
    }
}

@Composable
@OptIn(ExperimentalLayoutApi::class)
private fun QueueDetailRow(
    item: PendingMessage, onPromote: (() -> Unit)?, onStopAndSend: (() -> Unit)?,
    onEdit: (() -> Unit)?, onRemove: () -> Unit,
) {
    val iconPack = LocalMioIconPack.current
    Column(Modifier.fillMaxWidth().padding(vertical = rowPadding)) {
        Row(verticalAlignment = Alignment.Top) {
            QueueMessage(item, Modifier.weight(1f))
            if (onEdit != null) QueueAction(iconPack.resolve(MioIconKey.Edit), R.string.chat_queue_edit, onEdit)
            QueueAction(iconPack.resolve(MioIconKey.Close), R.string.chat_queue_remove, onRemove)
        }
        if (onPromote != null || onStopAndSend != null) FlowRow {
            if (onPromote != null) MioTextButton(onClick = onPromote) {
                Icon(iconPack.resolve(MioIconKey.Send), null, Modifier.size(actionIconSize))
                Text(stringResource(R.string.chat_queue_promote))
            }
            if (onStopAndSend != null) MioTextButton(onClick = onStopAndSend) {
                Text(stringResource(R.string.chat_queue_stop_and_send))
            }
        }
    }
}

@Composable
private fun QueueMessage(item: PendingMessage, modifier: Modifier) {
    val parts = item.parts
    val text = parts?.filterIsInstance<ChatMessagePart.Text>()?.joinToString("\n") { it.content }
        ?: item.message.texts.joinToString("\n")
    val files = parts.orEmpty().filterIsInstance<ChatMessagePart.Document>()
    val images = parts?.count { it is ChatMessagePart.Image } ?: item.message.images.size
    Column(modifier) {
        if (item.kind == PendingMessage.Kind.STEER) QueueNote(stringResource(R.string.chat_queue_ready))
        if (text.isNotBlank()) Text(text, style = MaterialTheme.typography.bodyMedium)
        files.forEach { QueueNote(it.fileName) }
        if (images > 0) QueueNote(stringResource(R.string.chat_queue_images, images))
        if (files.isEmpty() && item.message.videos.isNotEmpty()) {
            QueueNote(stringResource(R.string.chat_queue_videos, item.message.videos.size))
        }
        if (text.isBlank() && files.isEmpty() && images == 0 && item.message.videos.isEmpty()) QueueNote(item.preview)
    }
}

@Composable
private fun QueueNote(text: String) {
    Text(text, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.styleColors.colorScheme.onSurfaceVariant)
}

@Composable
private fun QueueAction(icon: ImageVector, description: Int, onClick: () -> Unit) {
    MioIconButton(onClick, Modifier.size(actionSize)) {
        Icon(icon, stringResource(description), Modifier.size(actionIconSize))
    }
}
