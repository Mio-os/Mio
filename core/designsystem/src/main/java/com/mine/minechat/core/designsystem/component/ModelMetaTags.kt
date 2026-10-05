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

// 模型标签行标签间距（私有集中；对拍 MR FlowRow 横 4 / 竖 2）
private val ModelMetaTagGapH = 4.dp
private val ModelMetaTagGapV = 2.dp

/**
 * 模型标签行（放宽档 [TagSize.META]：宽自适应 × 高 18 / 胶囊；类型标与模态标均文字，能力标图标化）：
 *   - 第 1 个是「类型」文字标：Chat / Embed / Image / Rerank（INFO 蓝）；
 *   - 仅 CHAT 追加（模态组合标对拍 MR ModelModalityTag 语义，形式按用户拍板走文字）：
 *     - 模态组合标（SUCCESS 绿）：〔输入模态文字〕右箭〔输出模态文字〕——TEXT =「文」、IMAGE =「图」，
 *       定序连接（文→文 / 文图→文 / 文图→文图）；箭头仍走 [AppIcons.Model_TagArrow]，尺寸 = 标签行高
 *       [LocalTextStyle].lineHeight → META 档 16sp⇒16dp；
 *     - Tools → [AppIcons.Settings_Mcp]（WARNING 橙）；Think → [AppIcons.Model_Thinking]（INFO 蓝）；
 *   - 非 CHAT（Embed/Image/Rerank）只显示类型标一枚；上下文窗口标签不渲染。
 * 标签行恒有类型标打头 ⇒ 行卡高度恒定，无空标签行。
 * 模型行卡（[ModelCard]）与其三消费方共用（design/claude/ui-rules.md §1）。
 */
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

/**
 * 标签内图标尺寸 = 标签行高（[LocalTextStyle].lineHeight 由 [Tag] 按档提供，META 档 16sp；
 * 对拍 MR `size(lineHeight.toDp())` 撑法规则，须在 Tag 子槽内调用才读到档内行高）。
 */
@Composable
private fun tagIconSize(): Dp = with(LocalDensity.current) { LocalTextStyle.current.lineHeight.value.sp.toDp() }

/**
 * 组合标内模态文字（TEXT、IMAGE 定序连接：「文」/「文图」；text 模态恒在 ⇒ 恒非空）。
 * 方向由组合标内箭头的视觉位置承载；文字标本身即无障碍读屏内容，不再另配描述。
 */
@Composable
private fun modalityTagText(modalities: Set<Modality>): String {
    val textChar = stringResource(R.string.model_modality_text_short)
    val imageChar = stringResource(R.string.model_modality_image_short)
    return buildString {
        if (Modality.TEXT in modalities) append(textChar)
        if (Modality.IMAGE in modalities) append(imageChar)
    }
}
