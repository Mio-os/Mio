package com.mine.minechat.core.designsystem.component

import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.mine.minechat.core.designsystem.R
import com.mine.minechat.core.designsystem.icon.AppIcons
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.designsystem.theme.style.SchemeColorSlot
import com.mine.minechat.core.designsystem.theme.style.solidStyle
import com.mine.minechat.core.designsystem.theme.style.surface
import com.mine.minechat.core.designsystem.theme.textColors
import com.mine.minechat.core.model.ModelInfo
import com.mine.minechat.core.model.ModelType
import com.mine.minechat.core.model.Modality

// 模型行卡专属尺寸（私有集中）：竖内边距 12 / 名称→副标 2；横内边距与图标→文字间距走公共 EntityCard 标准
private val ModelCardPaddingV = 12.dp
private val ModelCardNameToSubtitleGap = 2.dp
// 行尾「更多」按钮（三点，点击进设置/编辑）：尺寸 = 底部导航页签图标槽（24dp）；点击热区 = 按钮本身，不走 IconButton 48dp 扩张
private val ModelCardSettingsSize = 24.dp

// 模型行卡（单列通栏一行）：提供商模型列表 / 模型挑选器 / 聊天模型选择器共用。
// 行首 EntityIcon 按 wire 名匹配品牌；selected 按 primaryContainer 高亮；单击抬手即回调
@Composable
fun ModelCard(
    model: ModelInfo,
    selected: Boolean = false,
    onClick: () -> Unit,
    onLongClick: (() -> Unit)? = null,
    onOpenSettings: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    Card(
        // 填充归 surface 收口：选中态 = primaryContainer、常态 = surfaceBright（状态派发，D18）
        modifier = modifier
            .fillMaxWidth()
            .surface(
                solidStyle(if (selected) SchemeColorSlot.PrimaryContainer else SchemeColorSlot.SurfaceBright),
                MaterialTheme.shapes.medium,
            ),
        colors = CardDefaults.cardColors(
            containerColor = Color.Transparent,
            contentColor = if (selected) MaterialTheme.colorScheme.onPrimaryContainer
                            else MaterialTheme.colorScheme.onSurface,
        ),
    ) {
        // 点击走 M3 标准 combinedClickable：抬手即回调 + 涟漪同帧上屏；
        // 别改回「双击手势层」——非空 onDoubleTap 会把单击压满一个双击窗口才回调
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .combinedClickable(onClick = onClick, onLongClick = onLongClick)
                .padding(horizontal = Dimens.entityCardPadding, vertical = ModelCardPaddingV),
            horizontalArrangement = Arrangement.spacedBy(Dimens.entityCardContentGap),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // 品牌 logo 匹配用 wire 名（"gpt-4o"），id 已是 UUID 无品牌信息
            EntityIcon(name = model.wireId, type = BrandIconType.Model)
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(ModelCardNameToSubtitleGap),
            ) {
                Text(
                    text = model.name,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                ModelSubtitleText(model = model)
            }
            // 行尾「更多」三点按钮（EntityCard 行尾同款 More_Vertical）：子级 clickable 先于外层 combinedClickable 消费点击，不会连带触发整卡 onClick
            if (onOpenSettings != null) {
                Icon(
                    imageVector = AppIcons.More_Vertical,
                    contentDescription = stringResource(R.string.model_card_settings),
                    modifier = Modifier
                        .size(ModelCardSettingsSize)
                        .clickable(onClick = onOpenSettings),
                )
            }
        }
    }
}

// 副标文字：类型中文名（聊天/嵌入/图像/重排/语音合成/语音识别）；仅 CHAT 追加输入模态
//（「聊天 · 文本、图像」，TEXT/IMAGE 定序、「、」连接）；非 CHAT 只显示类型名
@Composable
private fun ModelSubtitleText(model: ModelInfo) {
    Text(
        text = modelSubtitleText(model),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.textColors.secondary,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
}

@Composable
private fun modelSubtitleText(model: ModelInfo): String {
    val type = modelTypeLabel(model.type)
    if (model.type != ModelType.CHAT) return type
    val text = stringResource(R.string.model_modality_text)
    val image = stringResource(R.string.model_modality_image)
    val modalities = buildString {
        if (Modality.TEXT in model.inputModalities) append(text)
        if (Modality.IMAGE in model.inputModalities) {
            if (isNotEmpty()) append("、")
            append(image)
        }
    }
    return if (modalities.isEmpty()) type else "$type · $modalities"
}

@Preview(showBackground = true)
@Composable
private fun ModelCardPreview() {
    MineChatTheme {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            ModelCard(
                model = ModelInfo(
                    id = "m1", wireId = "gpt-4o", name = "GPT-4o", providerId = "p1", providerName = "OpenAI",
                    inputModalities = setOf(Modality.TEXT, Modality.IMAGE),
                ),
                selected = true,
                onClick = {},
            )
            ModelCard(
                model = ModelInfo(id = "m2", wireId = "o1", name = "o1", providerId = "p1", providerName = "OpenAI"),
                onClick = {},
                onLongClick = {},
                onOpenSettings = {},
            )
            ModelCard(
                model = ModelInfo(id = "m3", wireId = "text-embedding-3", name = "text-embedding-3-large", providerId = "p1", providerName = "OpenAI", type = ModelType.EMBEDDING),
                onClick = {},
            )
        }
    }
}
