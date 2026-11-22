package com.mine.mio.feature.tools.component

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import com.mine.mio.core.designsystem.component.OptionPickerItem
import com.mine.mio.core.designsystem.component.SingleOptionPickerDialog
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.model.KnowledgeBase
import com.mine.mio.feature.tools.R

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
    MioTheme {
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
