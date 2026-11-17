package com.mine.minechat.feature.chat.composer

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.mine.minechat.core.agent.PendingInput
import com.mine.minechat.core.agent.PendingKind
import com.mine.minechat.core.designsystem.icon.AppIcons
import com.mine.minechat.core.model.ChatMessagePart
import com.mine.minechat.core.model.RunSource
import com.mine.minechat.feature.chat.R

private val rowPadding = 4.dp
private val actionSize = 36.dp
private val actionIconSize = 16.dp

@Composable
internal fun QueueDetails(
    pending: List<PendingInput>,
    canPromote: Boolean,
    onPromote: (String) -> Unit,
    onEdit: (String) -> Unit,
    onRemove: (String) -> Unit,
) {
    pending.forEachIndexed { index, item ->
        if (index != 0) HorizontalDivider()
        QueueDetailRow(
            item = item,
            onPromote = if (canPromote && item.kind == PendingKind.TURN && item.source == RunSource.USER) ({ onPromote(item.id) }) else null,
            onEdit = if (item.source == RunSource.USER) ({ onEdit(item.id) }) else null,
            onRemove = { onRemove(item.id) },
        )
    }
}

@Composable
private fun QueueDetailRow(item: PendingInput, onPromote: (() -> Unit)?, onEdit: (() -> Unit)?, onRemove: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = rowPadding), verticalAlignment = Alignment.Top) {
        QueueMessage(item, Modifier.weight(1f))
        if (onPromote != null) QueueAction(AppIcons.Chat_Send, R.string.chat_queue_promote, onPromote)
        if (onEdit != null) QueueAction(AppIcons.Chat_Edit, R.string.chat_queue_edit, onEdit)
        QueueAction(AppIcons.Close, R.string.chat_queue_remove, onRemove)
    }
}

@Composable
private fun QueueMessage(item: PendingInput, modifier: Modifier) {
    val parts = item.parts
    val text = parts?.filterIsInstance<ChatMessagePart.Text>()?.joinToString("\n") { it.content }
        ?: item.message.texts.joinToString("\n")
    val files = parts.orEmpty().filterIsInstance<ChatMessagePart.Document>()
    val images = parts?.count { it is ChatMessagePart.Image } ?: item.message.images.size
    Column(modifier) {
        if (item.kind == PendingKind.RECEIPT) QueueNote(stringResource(R.string.event_trigger_subagent))
        if (item.kind == PendingKind.STEER) QueueNote(stringResource(R.string.chat_queue_ready))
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
    Text(text, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun QueueAction(icon: ImageVector, description: Int, onClick: () -> Unit) {
    IconButton(onClick, Modifier.size(actionSize)) {
        Icon(icon, stringResource(description), Modifier.size(actionIconSize))
    }
}
