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
import com.mine.minechat.core.model.ModelInfo
import com.mine.minechat.core.model.ModelType
import com.mine.minechat.feature.tools.R

/**
 * 助手绑定生图模型弹窗（本页私有，照 [WorkEnvBindDialog] 逐形复刻）：
 * 单选列表，首项「不绑定」= 解绑（modelId ""）；条目 = 模型名 · 服务商名（providerName 由仓库 join 填充）。
 * 选中即生效并关闭（ViewModel 即时 upsert）。空列表提示先去模型页添加 IMAGE 类型（远端目录含 image 的自动分类）。
 * 候选行 = 公共 [EntityOptionRow]（首字头像 + 名称 + 行尾单选圆圈，统一绑定行）。
 */
@Composable
internal fun ImageModelBindDialog(
    imageModels: List<ModelInfo>,
    currentId: String,
    onSelect: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.tools_assistant_image_bind)) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(Dimens.spacingS),
            ) {
                if (imageModels.isEmpty()) {
                    Text(stringResource(R.string.tools_assistant_image_bind_empty))
                } else {
                    EntityOptionRow(
                        name = stringResource(R.string.tools_assistant_image_bind_none),
                        selected = currentId.isBlank(),
                        onClick = { onSelect("") },
                    )
                    imageModels.forEach { model ->
                        EntityOptionRow(
                            name = "${model.name} · ${model.providerName}",
                            selected = model.id == currentId,
                            onClick = { onSelect(model.id) },
                        )
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.tools_assistant_image_bind_cancel))
            }
        },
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
