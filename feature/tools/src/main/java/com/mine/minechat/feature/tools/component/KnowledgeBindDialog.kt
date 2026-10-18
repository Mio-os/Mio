package com.mine.minechat.feature.tools.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import com.mine.minechat.core.designsystem.component.EntityOptionRow
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.model.KnowledgeBase
import com.mine.minechat.feature.tools.R

/**
 * 助手绑定知识库弹窗（本页私有）：单选列表，首项「不绑定」= 解绑（kbId ""）。
 * 酒馆式换绑：选中即生效并关闭（ViewModel 即时 upsert）。
 * 候选行 = 公共 [EntityOptionRow]（首字头像 + 名称 + 行尾单选圆圈，统一绑定行）。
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
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(Dimens.spacingS),
            ) {
                EntityOptionRow(
                    name = stringResource(R.string.tools_assistant_knowledge_bind_none),
                    selected = currentId.isBlank(),
                    onClick = { onSelect("") },
                )
                knowledgeBases.forEach { kb ->
                    EntityOptionRow(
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
