package com.mine.mio.feature.knowledge.component

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import com.mine.mio.core.designsystem.component.TextInputDialog
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.feature.knowledge.R

// 新建知识库弹窗：仅名称输入，配置留到详情页再改，统一复用公共 TextInputDialog
@Composable
internal fun KnowledgeCreateDialog(
    name: String,
    canSubmit: Boolean,
    onNameChange: (String) -> Unit,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    TextInputDialog(
        title = stringResource(R.string.knowledge_create_title),
        label = stringResource(R.string.knowledge_name_label),
        value = name,
        onValueChange = onNameChange,
        confirmLabel = stringResource(R.string.knowledge_create_submit),
        confirmEnabled = canSubmit,
        onConfirm = onConfirm,
        onDismiss = onDismiss,
    )
}

@Preview(showBackground = true)
@Composable
private fun KnowledgeCreateDialogPreview() {
    MioTheme {
        KnowledgeCreateDialog(
            name = "",
            canSubmit = false,
            onNameChange = {},
            onDismiss = {},
            onConfirm = {},
        )
    }
}
