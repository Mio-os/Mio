package com.mine.mio.feature.chat.message.presentation

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.text.buildAnnotatedString
import com.mine.mio.core.model.ChatMessage
import com.mine.mio.feature.chat.message.InlineSelectionBody
import com.mine.mio.feature.chat.message.InlineSelectionLifecycle
import com.mine.mio.feature.chat.message.KeepInlineSelectionOnCurrentMessage
import com.mine.mio.feature.chat.message.LocalMessageInteraction
import com.mine.mio.feature.chat.message.MessageInteraction
import com.mine.mio.feature.chat.message.MessageInteractionState
import com.mine.mio.feature.chat.message.MessageSelectionBody
import com.mine.mio.feature.chat.message.NativeMessageSelection
import com.mine.mio.feature.chat.message.inlineSelectionText

// 身份注解用于观测实际注册/选中的行；不包含原生端点，也不补造离屏字符区间。
internal const val ChatRowSelectionId = "mio.chatRow.selectionRow"

/**
 * K2 的有限扁平行样本：消费真实 ChatRow，沿用消息级原生选择和 Lazy 虚拟化。
 * 宿主经 rowModifier 启动选择；本样本不添加离屏选区后端，也不把全选覆盖当部分选区。
 */
@Composable
internal fun ChatRowSelectionSample(
    rows: List<ChatRow>,
    messages: List<ChatMessage>,
    bodies: Map<String, MessageSelectionBody>,
    listState: LazyListState,
    interaction: MessageInteractionState,
    modifier: Modifier = Modifier,
    userScrollEnabled: Boolean = true,
    rowModifier: (ChatRow) -> Modifier = { Modifier },
    rowDecoration: @Composable (ChatRow, @Composable () -> Unit) -> Unit = { _, content -> content() },
) {
    DisposableEffect(interaction) {
        onDispose { interaction.active?.let(interaction::close) }
    }
    KeepInlineSelectionOnCurrentMessage(interaction, messages)
    CompositionLocalProvider(LocalMessageInteraction provides interaction) {
        NativeMessageSelection(interaction) {
            LazyColumn(modifier, state = listState, userScrollEnabled = userScrollEnabled) {
                items(rows, key = { it.key.toString() }, contentType = { it.contentType }) { row ->
                    val owner = (interaction.active as? MessageInteraction.Selecting)?.takeIf {
                        row.payload is RowPayload.PlainTextPayload &&
                            row.key.messageId in bodies && it.message.id == row.key.messageId
                    }
                    rowDecoration(row) {
                        SelectionSampleRow(row, owner, rowModifier(row))
                    }
                }
            }
        }
        InlineSelectionLifecycle(interaction, listState)
    }
}

@Composable
private fun SelectionSampleRow(row: ChatRow, owner: MessageInteraction.Selecting?, modifier: Modifier) {
    val rowKey = row.key.toString()
    val start = owner?.takeIf { it.menu.rowKey == rowKey }?.start
    val placement = if (start == null) Modifier else Modifier.onGloballyPositioned { start.placed = true }
    Box(modifier.then(placement)) {
        InlineSelectionBody(owner, rowKey) {
            val text = when (val payload = row.payload) {
                is RowPayload.PlainTextPayload -> payload.text
                is RowPayload.ChromePayload -> payload.tag
                else -> error("Selection sample requires PlainTextPayload or ChromePayload: ${row.key}")
            }
            val annotated = remember(row.key, text) {
                buildAnnotatedString {
                    append(text)
                    addStringAnnotation(ChatRowSelectionId, rowKey, 0, length)
                }
            }
            val selection = inlineSelectionText(annotated)
            BasicText(
                text = selection?.text ?: annotated,
                modifier = Modifier.fillMaxWidth().then(selection?.modifier ?: Modifier),
                onTextLayout = selection?.onTextLayout ?: {},
            )
        }
    }
}
