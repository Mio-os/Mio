package com.mine.minechat.core.designsystem.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import com.mine.minechat.core.designsystem.R
import com.mine.minechat.core.designsystem.icon.AppIcons
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.MineChatTheme

/**
 * 类/容器卡片（全项目列表气泡唯一标准，禁止私有变体）：行首图标 + 名称（可带副标题第二行）
 * + 可选徽标 + 可选尾部控件 + 右侧「更多」三点，点卡片进入详情。
 * 覆盖「创建一个类」的列表项：助手 / 提供商 / 预设 / 世界书 / 正则脚本 / 正则组 / 知识库等。
 * **行首图标内置**：默认渲染 [EntityIcon]（32 圆底盘 + 24 图标统一分发器，以 [title] 作名称），
 * [iconType] 传品牌类别（提供商/模型 → SVG 分发）、[iconImage] 传真实头像、[iconModifier] 挂共享转场；
 * [leading] 仍是逃生槽位：非空时整体覆盖内置图标。[trailing]/[onMore] 皆可选槽位；
 * [subtitle] 标题下小字；[badge] 标题后 primaryContainer 小徽标。
 * [titleModifier] 追加在名称 Text 上：共享元素转场槽位（页面传 sharedBoundsTransition）。
 * 2026-09-26 ④ B批拆包：主件只留 Card+Row 骨架；行首图标拆 [EntityCardLeading]、标题列拆
 * [EntityCardTitleColumn]（weight(1f) 归一 columnModifier 在 RowScope 内求值下传）、三点钮拆 [EntityCardMoreButton]。
 */
@Composable
fun EntityCard(
    title: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    titleModifier: Modifier = Modifier,
    subtitle: String? = null,
    badge: String? = null,
    iconType: BrandIconType? = null,
    iconImage: String? = null,
    iconModifier: Modifier = Modifier,
    leading: (@Composable () -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null,
    onMore: (() -> Unit)? = null,
) {
    Card(
        modifier = modifier.fillMaxWidth(),
        onClick = onClick,
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceBright,
        ),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(Dimens.entityCardPadding),
            horizontalArrangement = Arrangement.spacedBy(Dimens.entityCardContentGap),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            EntityCardLeading(
                leading = leading,
                title = title,
                iconType = iconType,
                iconImage = iconImage,
                iconModifier = iconModifier,
            )
            EntityCardTitleColumn(
                title = title,
                titleModifier = titleModifier,
                subtitle = subtitle,
                columnModifier = Modifier.weight(1f),
            )
            if (badge != null) {
                EntityCardBadge(text = badge)
            }
            trailing?.invoke()
            EntityCardMoreButton(onMore = onMore)
        }
    }
}

/** 行首图标：[leading] 逃生槽非空时整体覆盖，否则走内置 [EntityIcon] 分发（32 圆底盘 / 24 图标）。2026-09-26 ④ B批拆包自 [EntityCard]。 */
@Composable
private fun EntityCardLeading(
    leading: (@Composable () -> Unit)?,
    title: String,
    iconType: BrandIconType?,
    iconImage: String?,
    iconModifier: Modifier,
) {
    if (leading != null) {
        leading.invoke()
    } else {
        EntityIcon(
            name = title,
            type = iconType,
            image = iconImage,
            modifier = iconModifier,
        )
    }
}

/** 标题列：名称（可挂共享转场槽 [titleModifier]）+ 可选副标题小字，皆单行省略。[columnModifier] 由调用点在 RowScope 内求值 weight(1f) 下传。 */
@Composable
private fun EntityCardTitleColumn(
    title: String,
    titleModifier: Modifier,
    subtitle: String?,
    columnModifier: Modifier,
) {
    Column(modifier = columnModifier) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = titleModifier,
        )
        if (subtitle != null) {
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** 右侧「更多」三点钮：[onMore] 为空则不渲染（门卫式早 return）。 */
@Composable
private fun EntityCardMoreButton(onMore: (() -> Unit)?) {
    if (onMore == null) return
    IconButton(onClick = onMore) {
        Icon(
            imageVector = AppIcons.More_Vertical,
            contentDescription = stringResource(R.string.common_more),
        )
    }
}

/** 标题后的小徽标（如预设「默认」）：primaryContainer 底 + labelSmall。 */
@Composable
private fun EntityCardBadge(text: String) {
    Surface(
        shape = RoundedCornerShape(Dimens.entityCardBadgeCorner),
        color = MaterialTheme.colorScheme.primaryContainer,
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onPrimaryContainer,
            modifier = Modifier.padding(
                horizontal = Dimens.entityCardBadgePaddingH,
                vertical = Dimens.entityCardBadgePaddingV,
            ),
        )
    }
}

@Preview(showBackground = true)
@Composable
private fun EntityCardPreview() {
    MineChatTheme {
        Column(
            modifier = Modifier.padding(Dimens.spacingL),
            verticalArrangement = Arrangement.spacedBy(Dimens.spacingS),
        ) {
            EntityCard(
                title = "默认助手",
                onClick = {},
                onMore = {},
            )
            EntityCard(
                title = "默认预设",
                subtitle = "已启用 · AI输出/推理",
                badge = "默认",
                onClick = {},
                iconType = BrandIconType.Provider,
                onMore = {},
            )
        }
    }
}
