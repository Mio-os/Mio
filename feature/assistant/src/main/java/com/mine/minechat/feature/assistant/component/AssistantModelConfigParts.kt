package com.mine.minechat.feature.assistant.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.mine.minechat.core.designsystem.component.CardGroup
import com.mine.minechat.core.designsystem.component.ModelCapsule
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.textColors
import com.mine.minechat.feature.assistant.R

// 「模型设置」分区：聊天模型 + 压缩模型两行；名字由调用方解析（null → 胶囊占位）。
@Composable
internal fun ModelSettingSection(
    modelName: String?,
    compressModelName: String?,
    onModelClick: () -> Unit,
    onCompressModelClick: () -> Unit,
) {
    // 胶囊走公共件 ModelCapsule
    val noneSelected = stringResource(R.string.assistant_chat_model_none)
    CardGroup(title = { Text(stringResource(R.string.assistant_model_setting_section)) }) {
        item(
            onClick = onModelClick,
            headlineContent = { Text(stringResource(R.string.assistant_chat_model)) },
            supportingContent = {
                Column(verticalArrangement = Arrangement.spacedBy(Dimens.spacingS)) {
                    Text(
                        text = stringResource(R.string.assistant_chat_model_desc),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.textColors.secondary,
                    )
                    ModelCapsule(modelName = modelName, noneText = noneSelected)
                }
            },
        )
        item(
            onClick = onCompressModelClick,
            headlineContent = { Text(stringResource(R.string.assistant_compress_model)) },
            supportingContent = {
                Column(verticalArrangement = Arrangement.spacedBy(Dimens.spacingS)) {
                    Text(
                        text = stringResource(R.string.assistant_compress_model_desc),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.textColors.secondary,
                    )
                    ModelCapsule(modelName = compressModelName, noneText = noneSelected)
                }
            },
        )
    }
}

// 采样参数滚轮宿主与「参数设置」分区已随采样归模型级退役（#70 D11：编辑在 provider 模型页）。
