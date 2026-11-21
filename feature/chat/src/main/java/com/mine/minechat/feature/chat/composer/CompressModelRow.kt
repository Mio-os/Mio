package com.mine.minechat.feature.chat.composer

import androidx.compose.runtime.Composable
import androidx.compose.ui.tooling.preview.Preview
import com.mine.minechat.core.designsystem.component.CardGroup
import com.mine.minechat.core.designsystem.component.ConfigurationBinding
import com.mine.minechat.core.designsystem.component.rememberConfigurationModelBinding
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.model.ModelInfo

@Composable
internal fun rememberCompressModelItem(modelId: String, models: List<ModelInfo>, onSelect: (String) -> Unit) =
    rememberConfigurationModelBinding(ConfigurationBinding.CompressModel, modelId, models, onSelect)

@Preview(showBackground = true, widthDp = 400)
@Composable
private fun CompressModelRowPreview() {
    MineChatTheme {
        val modelItem = rememberCompressModelItem("", emptyList()) {}
        CardGroup(content = modelItem)
    }
}
