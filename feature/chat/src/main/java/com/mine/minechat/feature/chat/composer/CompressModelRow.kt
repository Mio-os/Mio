package com.mine.minechat.feature.chat.composer

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import com.mine.minechat.core.designsystem.component.AppPopover
import com.mine.minechat.core.designsystem.component.CardGroup
import com.mine.minechat.core.designsystem.component.CardGroupScope
import com.mine.minechat.core.designsystem.component.ModelCapsule
import com.mine.minechat.core.designsystem.component.ModelSelectMenu
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.designsystem.theme.textColors
import com.mine.minechat.core.model.ModelInfo
import com.mine.minechat.feature.chat.R

// 与全局配置模型行同构：公共设置卡 + 主副标题 + 模型宽胶囊；整行打开模型菜单。
@Composable
internal fun rememberCompressModelItem(modelId: String, models: List<ModelInfo>, onSelect: (String) -> Unit): CardGroupScope.() -> Unit {
    var expanded by remember { mutableStateOf(false) }
    val modelName = models.firstOrNull { it.id == modelId }?.displayName
    return {
        item(
            onClick = { expanded = !expanded },
            headlineContent = {
                AppPopover(expanded = expanded, onDismiss = { expanded = false }) {
                    Text(stringResource(R.string.chat_config_compress_model))
                    ModelSelectMenu(
                        models = models,
                        currentModelId = modelId,
                        expanded = expanded,
                        onSelect = { onSelect(it); expanded = false },
                        onDismissRequest = { expanded = false },
                        onDeselect = { onSelect(""); expanded = false },
                    )
                }
            },
            supportingContent = {
                Column(verticalArrangement = Arrangement.spacedBy(Dimens.spacingS)) {
                    Text(
                        stringResource(R.string.chat_config_compress_model_desc),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.textColors.secondary,
                    )
                    ModelCapsule(modelName, stringResource(R.string.chat_config_compress_model_unset))
                }
            },
        )
    }
}

@Preview(showBackground = true, widthDp = 400)
@Composable
private fun CompressModelRowPreview() {
    MineChatTheme {
        val modelItem = rememberCompressModelItem("", emptyList()) {}
        CardGroup(content = modelItem)
    }
}
