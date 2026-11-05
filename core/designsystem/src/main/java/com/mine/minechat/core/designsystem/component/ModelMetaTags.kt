package com.mine.minechat.core.designsystem.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mine.minechat.core.designsystem.R
import com.mine.minechat.core.designsystem.icon.AppIcons
import com.mine.minechat.core.model.ModelAbility
import com.mine.minechat.core.model.ModelInfo
import com.mine.minechat.core.model.ModelType
import com.mine.minechat.core.model.Modality

// 模型标签行标签间距（私有集中；FlowRow 横 4 / 竖 2）
private val ModelMetaTagGapH = 4.dp
private val ModelMetaTagGapV = 2.dp

// 模型标签行（放宽档 TagSize.META）：类型标打头（INFO 蓝）；仅 CHAT 追加模态组合标
// （输入→输出文字 + 箭头）与能力图标标（Tools 橙 / Think 蓝）；非 CHAT 只显示类型标
@Composable
fun ModelMetaTags(
    model: ModelInfo,
    modifier: Modifier = Modifier,
) {
    FlowRow(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(ModelMetaTagGapH),
        verticalArrangement = Arrangement.spacedBy(ModelMetaTagGapV),
    ) {
        Tag(type = TagType.INFO, size = TagSize.META) { Text(modelTypeTagText(model.type)) }
        if (model.type == ModelType.CHAT) {
            Tag(type = TagType.SUCCESS, size = TagSize.META) {
                Text(modalityTagText(model.inputModalities))
                Icon(
                    imageVector = AppIcons.Model_TagArrow,
                    contentDescription = null,
                    modifier = Modifier.size(tagIconSize()),
                )
                Text(modalityTagText(model.outputModalities))
            }
            if (ModelAbility.TOOL in model.abilities) {
                Tag(type = TagType.WARNING, size = TagSize.META) {
                    Icon(
                        imageVector = AppIcons.Settings_Mcp,
                        contentDescription = stringResource(R.string.model_ability_tool),
                        modifier = Modifier.size(tagIconSize()),
                    )
                }
            }
            if (ModelAbility.REASONING in model.abilities) {
                Tag(type = TagType.INFO, size = TagSize.META) {
                    Icon(
                        imageVector = AppIcons.Model_Thinking,
                        contentDescription = stringResource(R.string.model_ability_reasoning),
                        modifier = Modifier.size(tagIconSize()),
                    )
                }
            }
        }
    }
}

// 标签内图标尺寸 = 标签行高（须在 Tag 子槽内调用才读到档内行高）
@Composable
private fun tagIconSize(): Dp = with(LocalDensity.current) { LocalTextStyle.current.lineHeight.value.sp.toDp() }

// 组合标内模态文字（TEXT/IMAGE 定序连接：「文」/「文图」；恒非空）
@Composable
private fun modalityTagText(modalities: Set<Modality>): String {
    val textChar = stringResource(R.string.model_modality_text_short)
    val imageChar = stringResource(R.string.model_modality_image_short)
    return buildString {
        if (Modality.TEXT in modalities) append(textChar)
        if (Modality.IMAGE in modalities) append(imageChar)
    }
}
