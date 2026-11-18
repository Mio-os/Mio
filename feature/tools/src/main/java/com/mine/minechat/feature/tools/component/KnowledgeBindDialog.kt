package com.mine.minechat.feature.tools.component

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import com.mine.minechat.core.designsystem.component.OptionPickerItem
import com.mine.minechat.core.designsystem.component.SingleOptionPickerDialog
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.model.KnowledgeBase
import com.mine.minechat.feature.tools.R

@Composable
internal fun KnowledgeBindDialog(
    knowledgeBases: List<KnowledgeBase>,
    currentId: String,
    onSelect: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    SingleOptionPickerDialog(
        title = stringResource(R.string.tools_assistant_knowledge_bind),
        options = knowledgeBases.map { OptionPickerItem(it.id, it.name) },
        selectedId = currentId,
        onSelect = onSelect,
        onDismiss = onDismiss,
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
