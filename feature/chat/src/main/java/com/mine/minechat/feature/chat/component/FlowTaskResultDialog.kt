package com.mine.minechat.feature.chat.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.model.FlowTaskExecution
import com.mine.minechat.feature.chat.R

@Composable
internal fun FlowTaskResultDialog(task: FlowTaskExecution, onDismiss: () -> Unit) {
    // 分段虚拟化：长工具输出不作为一个 Text 一次性排版。
    val chunks = remember(task) {
        (task.input + "\n\n" + (task.error ?: "") + "\n\n" + task.details.ifBlank { task.output }).chunked(3000)
    }
    AlertDialog(onDismissRequest = onDismiss, title = { Text("${task.name} · ${flowStatus(task.status)}") }, text = {
        LazyColumn(verticalArrangement = Arrangement.spacedBy(Dimens.spacingS)) {
            item { Text(stringResource(R.string.chat_flow_usage, task.inputTokens, task.outputTokens)) }
            items(chunks) { SelectionContainer { Text(it) } }
        }
    }, confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.chat_flow_close)) } })
}

@Preview
@Composable
private fun FlowTaskResultDialogPreview() {
    MineChatTheme { FlowTaskResultDialog(FlowTaskExecution("t", "n", "资料", "查找资料"), {}) }
}
