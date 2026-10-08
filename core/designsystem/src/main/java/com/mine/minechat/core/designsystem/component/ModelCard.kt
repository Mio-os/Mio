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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.mine.minechat.core.designsystem.R
import com.mine.minechat.core.designsystem.icon.AppIcons
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.model.ModelAbility
import com.mine.minechat.core.model.ModelInfo
import com.mine.minechat.core.model.ModelType
import com.mine.minechat.core.model.Modality

// 模型行卡专属尺寸（私有集中，见 design/claude/ui-rules.md §3.7）；
// 横内边距 / 图标→文字间距走公共 EntityCard 标准（entityCardPadding 16 / entityCardContentGap 12），
// 竖内边距 12 / 名称→标签 2 对拍 MR 行卡（Row vertical 12 / Column spacedBy 2）
private val ModelCardPaddingV = 12.dp
private val ModelCardNameToTagsGap = 2.dp
// 行尾「设置」按钮：尺寸 = 底部导航页签图标槽（24dp）；点击热区 = 按钮本身，不走 IconButton 48dp 扩张
private val ModelCardSettingsSize = 24.dp

/**
 * 模型行卡（单列通栏一行）：提供商模型列表 / 自动获取模型挑选器 / 聊天模型选择器（含助手模型配置）共用。
 * 尺寸与 EntityCard 列表标准一致：横内边距 16（竖 12 对拍 MR），行首 [EntityIcon]（32 圆底盘 / 24 品牌 logo，按 wire 名匹配），图标→文字 12；
 * 文字列 = 名称（titleMedium 单行省略，左对齐）+ [ModelMetaTags] 放宽标签行（类型标签居首位），行内间距 2；
 * 选中（[selected]=true）按 primaryContainer 高亮（已挂载 / 当前选中态；选中形态 = 高亮，不打勾）；
 * 交互：单击 → [onClick]（**抬手即回调 + 涟漪立即上屏**，走 M3 标准 `combinedClickable`）；
 * [onLongClick] 非空时启用长按（提供商模型列表「长按删除」、模型选择器当前选中行「长按取消选择」）；
 * 传 null ⇒ 长按无任何响应，且不占用长按判定；
 * [onOpenSettings] 非空时行尾渲染「设置」按钮（六角齿轮，24dp，热区 = 按钮本身），
 * 提供商模型列表接「打开该模型编辑表单」；传 null（挑选器/聊天选择器）⇒ 行尾无按钮。
 *
 * ⚠ 2026-10-08 交互整改（用户报「点一下不立即勾选/上色，像有 0.5 秒延迟」）：本卡原先包
 * [ShortDoubleTapGestureLayer] 且 `onDoubleTap = onClick`——行卡根本没有双击动作，却因此把**每一次单击**
 * 都推迟一个双击窗口（200ms）才回调，且裸 `pointerInput` 不带 indication ⇒ 全程零涟漪零按压态，
 * 延迟全额暴露（连点还会被并成一次双击）。现改回标准点击：单击在抬手帧生效、涟漪同帧反馈。
 * 连点语义的保护移到真正会翻转状态的消费方（模型挑选器 `ModelPickerSheet` 的行内连点保护）。
 */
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
        modifier = modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = if (selected) MaterialTheme.colorScheme.primaryContainer
                              else MaterialTheme.colorScheme.surfaceBright,
            contentColor = if (selected) MaterialTheme.colorScheme.onPrimaryContainer
                            else MaterialTheme.colorScheme.onSurface,
        ),
    ) {
        // 点击走 M3 标准 combinedClickable：抬手即回调 + 涟漪同帧上屏。⚠ 别改回「双击手势层」取悦连点——
        // 非空 onDoubleTap 会让 detectTapGestures 把单击压满一个双击窗口才回调（详见 ShortDoubleTapGestureLayer KDoc）。
        // 涟漪落在 Card 内部（Card 的 Surface 自带 clip(shape)）⇒ 圆角不溢出；onLongClick 传 null = 长按无响应。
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
                verticalArrangement = Arrangement.spacedBy(ModelCardNameToTagsGap),
            ) {
                Text(
                    text = model.name,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                ModelMetaTags(model = model)
            }
            // 行尾「设置」按钮：子级 clickable 先于外层 combinedClickable 消费点击，不会连带触发整卡 onClick
            if (onOpenSettings != null) {
                Icon(
                    imageVector = AppIcons.Settings_Preference,
                    contentDescription = stringResource(R.string.model_card_settings),
                    modifier = Modifier
                        .size(ModelCardSettingsSize)
                        .clickable(onClick = onOpenSettings),
                )
            }
        }
    }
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
                    abilities = setOf(ModelAbility.TOOL),
                ),
                selected = true,
                onClick = {},
            )
            ModelCard(
                model = ModelInfo(id = "m2", wireId = "o1", name = "o1", providerId = "p1", providerName = "OpenAI", abilities = setOf(ModelAbility.REASONING)),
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
