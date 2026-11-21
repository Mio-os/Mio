package com.mine.minechat.feature.tools.component

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import com.mine.minechat.core.designsystem.component.OptionPickerItem
import com.mine.minechat.core.designsystem.component.SingleOptionPickerDialog
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.model.ModelInfo
import com.mine.minechat.core.model.ModelType
import com.mine.minechat.feature.tools.R

@Composable
internal fun ImageModelBindDialog(
    imageModels: List<ModelInfo>,
    currentId: String,
    onSelect: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    SingleOptionPickerDialog(
        title = stringResource(R.string.tools_assistant_image_bind),
        options = imageModels.map { OptionPickerItem(it.id, "${it.name} · ${it.providerName}") },
        selectedId = currentId,
        onSelect = onSelect,
        onDismiss = onDismiss,
        emptyMessage = stringResource(R.string.tools_assistant_image_bind_empty),
    )
}

@Preview(showBackground = true)
@Composable
private fun ImageModelBindDialogPreview() {
    MineChatTheme {
        ImageModelBindDialog(
            imageModels = listOf(
                ModelInfo(id = "img1", wireId = "Kwai-Kolors/Kolors", name = "Kolors", providerId = "p1", providerName = "SiliconFlow", type = ModelType.IMAGE),
                ModelInfo(id = "img2", wireId = "gpt-image-1", name = "GPT Image", providerId = "p2", providerName = "OpenAI", type = ModelType.IMAGE),
            ),
            currentId = "img1",
            onSelect = {},
            onDismiss = {},
        )
    }
}
