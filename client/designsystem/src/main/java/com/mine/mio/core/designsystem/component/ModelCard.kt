package com.mine.mio.core.designsystem.component

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.R
import com.mine.mio.core.designsystem.icon.LocalMioIconPack
import com.mine.mio.core.designsystem.icon.MioIconKey
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.style.LocalMioStyleKit
import com.mine.mio.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.mio.core.designsystem.theme.style.SurfaceSlot
import com.mine.mio.core.designsystem.theme.style.surface
import com.mine.mio.core.designsystem.theme.textColors
import com.mine.mio.core.model.ModelInfo
import com.mine.mio.core.model.ModelType
import com.mine.mio.core.model.Modality

// 模型行卡专属尺寸（私有集中）：竖内边距 9 / 名称→副标 2；横内边距与图标→文字间距走公共 EntityCard 标准
private val ModelCardPaddingV = 9.dp
private val ModelCardNameToSubtitleGap = 2.dp
// 行尾「更多」按钮（三点，点击进设置/编辑）：尺寸 = 底部导航页签图标槽（24dp）；点击热区 = 按钮本身，不走 IconButton 48dp 扩张
private val ModelCardSettingsSize = 24.dp

// 模型行卡（单列通栏一行，对齐 CardGroup 20dp/4dp 拼合语言）：提供商模型列表 / 模型挑选器共用。
// 首/末行外圆角 20dp、中间贴合边 4dp（按下浮起全圆角）；行首 EntityIcon 无底盘纯展示；selected 按 primaryContainer 高亮
@Composable
fun ModelCard(
    model: ModelInfo,
    selected: Boolean = false,
    onClick: () -> Unit,
    onLongClick: (() -> Unit)? = null,
    onOpenSettings: (() -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null,
    isFirst: Boolean = true,
    isLast: Boolean = true,
    modifier: Modifier = Modifier,
) {
    val kit = LocalMioStyleKit.current
    val shapes = kit.shapes
    val engine = LocalSurfaceEngine.current
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()
    val shape = if (kit.controlTheme.flattenGroupedCards) {
        shapes.shapeFor(shapes.groupOuterCorner)
    } else {
        val cornerSpec = rememberCardCornerAnimationSpec()
        val topCorner by animateDpAsState(
            targetValue = if (isPressed || isFirst) shapes.groupOuterCorner else shapes.groupInnerCorner,
            animationSpec = cornerSpec,
            label = "ModelCardTopCorner",
        )
        val bottomCorner by animateDpAsState(
            targetValue = if (isPressed || isLast) shapes.groupOuterCorner else shapes.groupInnerCorner,
            animationSpec = cornerSpec,
            label = "ModelCardBottomCorner",
        )
        shapes.shapeFor(
            topStart = topCorner,
            topEnd = topCorner,
            bottomEnd = bottomCorner,
            bottomStart = bottomCorner,
        )
    }
    val cardSlot = if (selected) SurfaceSlot.CardSelected else SurfaceSlot.Card
    val contentColor = if (selected) {
        kit.controlRenderer.selectedCardContentColor()
    } else {
        MaterialTheme.colorScheme.onSurface
    }
    // 外层 Box 挂 Modifier.surface（外阴影零裁切），内层 Row clip(shape) 承载点击与涟漪
    Box(
        modifier = modifier
            .fillMaxWidth()
            .surface(engine.surface(cardSlot, null), shape),
    ) {
        CompositionLocalProvider(LocalContentColor provides contentColor) {
            // 点击走 M3 标准 combinedClickable：抬手即回调 + 涟漪同帧上屏；
            // 别改回「双击手势层」——非空 onDoubleTap 会把单击压满一个双击窗口才回调
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(shape)
                    .combinedClickable(
                        interactionSource = interactionSource,
                        indication = LocalIndication.current,
                        onClick = onClick,
                        onLongClick = onLongClick,
                    )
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
                    ScrollableSingleLineText(
                        text = model.name,
                        style = MaterialTheme.typography.titleMedium,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    ModelSubtitleText(model = model)
                }
                // 行尾插槽优先（如可用模型挑选器的 +/✓ 图标）；未提供时回落到三点设置钮
                if (trailing != null) {
                    trailing()
                } else if (onOpenSettings != null) {
                    Icon(
                        imageVector = LocalMioIconPack.current.resolve(MioIconKey.MoreVertical),
                        contentDescription = stringResource(R.string.model_card_settings),
                        modifier = Modifier
                            .size(ModelCardSettingsSize)
                            .clickable(onClick = onOpenSettings),
                    )
                }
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
    MioTheme {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(Dimens.cardGroupItemSpacing),
        ) {
            ModelCard(
                model = ModelInfo(
                    id = "m1", wireId = "gpt-4o", name = "GPT-4o", providerId = "p1", providerName = "OpenAI",
                    inputModalities = setOf(Modality.TEXT, Modality.IMAGE),
                ),
                selected = true,
                onClick = {},
                isFirst = true,
                isLast = false,
            )
            ModelCard(
                model = ModelInfo(id = "m2", wireId = "o1", name = "o1", providerId = "p1", providerName = "OpenAI"),
                onClick = {},
                onLongClick = {},
                onOpenSettings = {},
                isFirst = false,
                isLast = false,
            )
            ModelCard(
                model = ModelInfo(id = "m3", wireId = "text-embedding-3", name = "text-embedding-3-large", providerId = "p1", providerName = "OpenAI", type = ModelType.EMBEDDING),
                onClick = {},
                isFirst = false,
                isLast = true,
            )
        }
    }
}
