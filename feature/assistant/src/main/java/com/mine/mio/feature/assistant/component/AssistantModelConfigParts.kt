package com.mine.mio.feature.assistant.component

import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.mine.mio.core.designsystem.component.CardGroup
import com.mine.mio.core.designsystem.component.rememberModelBinding
import com.mine.mio.core.model.ModelInfo
import com.mine.mio.feature.assistant.R

// 默认聊天模型设置：点击整行选择/更换，长按整行或菜单内当前项直接清除。
@Composable
internal fun ModelSettingSection(
    models: List<ModelInfo>,
    selectedModel: ModelInfo?,
    currentModelId: String,
    onModelSelect: (String) -> Unit,
) {
    val chatModel = rememberModelBinding(
        title = stringResource(R.string.assistant_chat_model),
        selectedId = currentModelId,
        models = models,
        onSelect = onModelSelect,
        description = stringResource(R.string.assistant_chat_model_desc),
        noneText = stringResource(R.string.assistant_chat_model_none),
        selectedModel = selectedModel,
    )
    CardGroup(title = { Text(stringResource(R.string.assistant_model_setting_section)) }) {
        chatModel()
    }
}

// 采样参数滚轮宿主与「参数设置」分区已随采样归模型级退役（#70 D11：编辑在 provider 模型页）。
