package com.mine.minechat.feature.pets.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.mine.minechat.core.audio.TtsPlaybackPhase
import com.mine.minechat.core.audio.VoiceInputPhase
import com.mine.minechat.core.designsystem.component.EditorTextField
import com.mine.minechat.core.designsystem.component.EmptyStateHint
import com.mine.minechat.core.designsystem.component.EntityCard
import com.mine.minechat.core.designsystem.icon.AppIcons
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.domain.session.AgentLiveView
import com.mine.minechat.feature.pets.PetTasksSnapshot
import com.mine.minechat.feature.pets.PetsUiState
import com.mine.minechat.feature.pets.PetReply

internal data class PetPanelActions(
    val close: () -> Unit = {},
    val onDraft: (String) -> Unit = {},
    val send: () -> Unit = {},
    val microphone: () -> Unit = {},
    val listen: (PetReply) -> Unit = {},
    val autoSpeak: (Boolean) -> Unit = {},
    val openSession: () -> Unit = {},
)

private val TaskListHeight = 152.dp
private val CloseIconSize = 20.dp
private const val ReplyPreviewCharacters = 140

@Composable
internal fun PetPanel(state: PetsUiState, actions: PetPanelActions) {
    Surface(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surface) {
        Column(
            modifier = Modifier.padding(Dimens.spacingM),
            verticalArrangement = Arrangement.spacedBy(Dimens.spacingXs),
        ) {
            PetPanelHeader(state, actions)
            PetConversation(state)
            PetComposer(state, actions)
            PetTaskList(state, actions)
            state.error?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
        }
    }
}

@Composable
private fun PetConversation(state: PetsUiState) {
    val catalog = state.catalog
    if (!catalog.loaded) return
    if (catalog.binding == null) {
        Text("请在桌宠设置中绑定助手", style = MaterialTheme.typography.bodySmall)
        return
    }
    val assistant = catalog.assistant?.name?.ifBlank { "未命名助手" }
    val session = catalog.session?.title?.ifBlank { "未命名会话" } ?: "新建桌宠会话"
    Text(
        text = listOfNotNull(assistant, session).joinToString(" · "),
        style = MaterialTheme.typography.bodySmall,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
}

@Composable
private fun PetPanelHeader(state: PetsUiState, actions: PetPanelActions) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        val playing = when (state.playback.phase) {
            TtsPlaybackPhase.Idle -> "自动播报"
            TtsPlaybackPhase.Loading -> "合成中"
            TtsPlaybackPhase.Playing -> "播报中"
        }
        Text(playing, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        Switch(
            checked = state.catalog.settings.autoSpeak,
            onCheckedChange = actions.autoSpeak,
            modifier = Modifier.semantics { contentDescription = "自动播报" },
        )
        IconButton(onClick = actions.close) { Icon(AppIcons.Close, "关闭小窗", Modifier.size(CloseIconSize)) }
    }
}

@Composable
private fun PetComposer(state: PetsUiState, actions: PetPanelActions) {
    val ready = state.catalog.binding != null
    EditorTextField(
        label = null, value = state.draft, onValueChange = actions.onDraft,
        modifier = Modifier.fillMaxWidth(), minLines = 2, maxLines = 4,
        placeholder = "输入任务", enabled = ready,
    )
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
        val microphone = when (state.voice.phase) {
            VoiceInputPhase.Idle -> "录音"
            VoiceInputPhase.Recording -> "结束录音"
            VoiceInputPhase.Transcribing -> "转写中"
        }
        TextButton(
            onClick = actions.microphone,
            enabled = ready && !state.controls.sending && state.voice.phase != VoiceInputPhase.Transcribing,
        ) {
            Text(microphone)
        }
        Button(onClick = actions.send, enabled = ready && !state.busy && !state.voice.isBusy && state.draft.isNotBlank()) {
            Text(if (state.controls.sending) "发送中" else "发送")
        }
    }
}

@Composable
private fun PetTaskList(state: PetsUiState, actions: PetPanelActions) {
    petRunStatus(state.tasks)?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
    if (state.catalog.session == null) return
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text("最近任务", Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
        TextButton(onClick = actions.openSession) { Text("查看会话") }
    }
    if (state.tasks.recent.isEmpty()) {
        EmptyStateHint("暂无")
        return
    }
    LazyColumn(
        Modifier.fillMaxWidth().heightIn(max = TaskListHeight),
        verticalArrangement = Arrangement.spacedBy(Dimens.spacingXs),
    ) {
        items(state.tasks.recent, key = { it.id }) { run ->
            EntityCard(
                title = petStateLabel(run.state),
                subtitle = run.reply?.text?.take(ReplyPreviewCharacters),
                onClick = actions.openSession,
                trailing = run.reply?.let { reply ->
                    {
                        TextButton(onClick = { actions.listen(reply) }, enabled = !state.voice.isBusy) {
                            Text(if (state.playback.activeMessageId == reply.id) "停止" else "朗读")
                        }
                    }
                },
            )
        }
    }
}

internal fun petRunStatus(snapshot: PetTasksSnapshot): String? {
    val stage = when (snapshot.live) {
        AgentLiveView.Phase.ASSEMBLING, AgentLiveView.Phase.AWAITING_FIRST -> "正在准备"
        AgentLiveView.Phase.STREAMING -> "正在回复"
        AgentLiveView.Phase.TOOL_EXECUTING, AgentLiveView.Phase.AWAITING_ROUND -> "正在执行"
        else -> "执行中".takeIf { snapshot.recent.any { task -> task.state == "running" } }
    }
    val queued = snapshot.queued.takeIf { it > 0 }?.let { "$it 项排队" }
    return listOfNotNull(stage, queued).joinToString(" · ").ifEmpty { null }
}

private fun petStateLabel(state: String): String = when (state) {
    "queued" -> "排队中"
    "running" -> "执行中"
    "completed" -> "已完成"
    "failed" -> "失败"
    "cancelled" -> "已取消"
    "interrupted" -> "已中断"
    "skipped" -> "已跳过"
    else -> state
}

@Preview
@Composable
private fun PetPanelPreview() {
    MineChatTheme { PetPanel(PetsUiState(), PetPanelActions()) }
}
