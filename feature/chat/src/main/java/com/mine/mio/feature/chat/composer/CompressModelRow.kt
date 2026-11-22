package com.mine.mio.feature.chat.composer

import androidx.compose.runtime.Composable
import androidx.compose.ui.tooling.preview.Preview
import com.mine.mio.core.designsystem.component.CardGroup
import com.mine.mio.core.designsystem.component.ConfigurationBinding
import com.mine.mio.core.designsystem.component.rememberConfigurationModelBinding
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.model.ModelInfo

@Composable
internal fun rememberCompressModelItem(modelId: String, models: List<ModelInfo>, onSelect: (String) -> Unit) =
    rememberConfigurationModelBinding(ConfigurationBinding.CompressModel, modelId, models, onSelect)

@Preview(showBackground = true, widthDp = 400)
@Composable
private fun CompressModelRowPreview() {
    MioTheme {
        val modelItem = rememberCompressModelItem("", emptyList()) {}
        CardGroup(content = modelItem)
    }
}
