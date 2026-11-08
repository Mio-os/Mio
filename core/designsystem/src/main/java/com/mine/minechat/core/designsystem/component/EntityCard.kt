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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import com.mine.minechat.core.designsystem.R
import com.mine.minechat.core.designsystem.icon.AppIcons
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.designsystem.theme.style.SchemeColorSlot
import com.mine.minechat.core.designsystem.theme.style.solidStyle
import com.mine.minechat.core.designsystem.theme.style.surface
import com.mine.minechat.core.designsystem.theme.textColors

// 类/容器卡片（全项目列表气泡唯一标准，禁止私有变体）：行首图标 + 名称/副标题 + 可选徽标
// + 可选尾部控件 + 「更多」三点，点卡片进详情；leading 非空时覆盖默认 EntityIcon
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
        // 填充归 surface 收口（surfaceBright 纯色槽），Card 只做壳与涟漪
        modifier = modifier
            .fillMaxWidth()
            .surface(solidStyle(SchemeColorSlot.SurfaceBright), MaterialTheme.shapes.medium),
        onClick = onClick,
        colors = CardDefaults.cardColors(containerColor = Color.Transparent),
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

// 行首图标：leading 逃生槽非空时整体覆盖，否则走内置 EntityIcon 分发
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

// 标题列：名称（可挂共享转场槽）+ 可选副标题小字，皆单行省略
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
                color = MaterialTheme.textColors.secondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

// 右侧「更多」三点钮：onMore 为空则不渲染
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

// 标题后的小徽标（如预设「默认」）：primaryContainer 底 + labelSmall
@Composable
private fun EntityCardBadge(text: String) {
    val badgeShape = RoundedCornerShape(Dimens.entityCardBadgeCorner)
    Surface(
        shape = badgeShape,
        color = Color.Transparent,
        modifier = Modifier.surface(solidStyle(SchemeColorSlot.PrimaryContainer), badgeShape),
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
