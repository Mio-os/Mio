package com.mine.minechat.feature.tools.component

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.model.KnowledgeBase
import com.mine.minechat.feature.tools.R

/**
 * 助手绑定知识库弹窗（本页私有）：单选列表，首项「不绑定」= 解绑（kbId ""）。
 * 酒馆式换绑：选中即生效并关闭（ViewModel 即时 upsert）。
 */
@Composable
internal fun KnowledgeBindDialog(
    knowledgeBases: List<KnowledgeBase>,
    currentId: String,
    onSelect: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.tools_assistant_knowledge_bind)) },
        text = {
            Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                BindOption(
                    name = stringResource(R.string.tools_assistant_knowledge_bind_none),
                    selected = currentId.isBlank(),
                    onClick = { onSelect("") },
                )
                knowledgeBases.forEach { kb ->
                    BindOption(
                        name = kb.name,
                        selected = kb.id == currentId,
                        onClick = { onSelect(kb.id) },
                    )
                }
            }
        },
        confirmButton = {},
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.tools_assistant_knowledge_bind_cancel))
            }
        },
    )
}

/** 单选项：单选钮 + 名称，整行可点（同模块两绑定弹窗共用 → internal）。 */
@Composable
internal fun BindOption(name: String, selected: Boolean, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(vertical = Dimens.spacingS),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = selected, onClick = null)
        Text(
            text = name,
            style = MaterialTheme.typography.bodyLarge,
            modifier = Modifier.padding(start = Dimens.spacingM),
        )
    }
}

@Preview(showBackground = true)
@Composable
private fun KnowledgeBindDialogPreview() {
    MineChatTheme {
        KnowledgeBindDialog(
            knowledgeBases = listOf(
                KnowledgeBase(id = "kb1", name = "世界观设定"),
                KnowledgeBase(id = "kb2", name = "参考资料"),
            ),
            currentId = "kb1",
            onSelect = {},
            onDismiss = {},
        )
    }
}
