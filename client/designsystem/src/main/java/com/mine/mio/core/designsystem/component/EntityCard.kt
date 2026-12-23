package com.mine.mio.core.designsystem.component

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.colorspace.ColorSpaces
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import com.mine.mio.core.designsystem.R
import com.mine.mio.core.designsystem.icon.AppIcons
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.LocalDarkMode
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.style.ControlSkin
import com.mine.mio.core.designsystem.theme.style.LocalMioStyleKit
import com.mine.mio.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.mio.core.designsystem.theme.style.SurfaceFill
import com.mine.mio.core.designsystem.theme.style.SurfaceSlot
import com.mine.mio.core.designsystem.theme.style.SurfaceStyle
import com.mine.mio.core.designsystem.theme.style.surface
import com.mine.mio.core.designsystem.theme.textColors

private const val SelectedEntityCardLightnessStep = 0.04f

// 选中列表卡底色：在 Oklab 亮度通道偏移 4%（深色提亮、浅色微暗），保持色相与透明度不变。
fun selectedEntityCardColor(base: Color, dark: Boolean): Color {
    val lab = base.convert(ColorSpaces.Oklab)
    val step = if (dark) SelectedEntityCardLightnessStep else -SelectedEntityCardLightnessStep
    return Color(
        red = (lab.red + step).coerceIn(0f, 1f),
        green = lab.green,
        blue = lab.blue,
        alpha = lab.alpha,
        colorSpace = ColorSpaces.Oklab,
    ).convert(base.colorSpace)
}

// 类/容器卡片（全项目列表气泡唯一标准，禁止私有变体）：行首图标 + 名称/副标题 + 可选徽标
// + 可选尾部控件 + 「更多」三点，点卡片进详情；leading 非空时覆盖默认 EntityIcon；
// selected = true 时走 selectedEntityCardColor 选中底色提亮；
// grouped = true 时按 isFirst / isLast 派发 CardGroup 同款 20dp/4dp 拼合圆角（按下浮起全圆角）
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
    selected: Boolean = false,
    grouped: Boolean = false,
    isFirst: Boolean = true,
    isLast: Boolean = true,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val kit = LocalMioStyleKit.current
    val engine = LocalSurfaceEngine.current
    val cardShape = rememberEntityCardShape(grouped, isFirst, isLast, interactionSource)
    val cardStyle = if (selected) {
        if (kit.controlTheme.skin == ControlSkin.Material) {
            val base = MaterialTheme.colorScheme.surfaceBright
            val dark = LocalDarkMode.current
            val highlight = remember(base, dark) { selectedEntityCardColor(base, dark) }
            SurfaceStyle(fill = SurfaceFill.Solid(highlight))
        } else {
            engine.surface(SurfaceSlot.CardSelected, null)
        }
    } else {
        engine.surface(SurfaceSlot.Card, null)
    }
    // 外层 Box 挂 Modifier.surface（外阴影绝不被裁切），内层 Row clip(cardShape) 仅裁切点击涟漪
    Box(
        modifier = modifier
            .fillMaxWidth()
            .surface(cardStyle, cardShape),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(cardShape)
                .clickable(
                    interactionSource = interactionSource,
                    indication = LocalIndication.current,
                    onClick = onClick,
                )
                .padding(horizontal = Dimens.entityCardPadding, vertical = Dimens.entityCardPaddingV),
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

// 成组模式圆角派发：自动消费骨相圆角曲率（含 G2 超椭圆）；flattenGroupedCards 时保持完整外圆角防相邻外阴影碰撞
@Composable
private fun rememberEntityCardShape(
    grouped: Boolean,
    isFirst: Boolean,
    isLast: Boolean,
    interactionSource: MutableInteractionSource,
): Shape {
    val kit = LocalMioStyleKit.current
    val shapes = kit.shapes
    if (!grouped || kit.controlTheme.flattenGroupedCards) {
        return shapes.shapeFor(if (grouped) shapes.groupOuterCorner else shapes.mediumCorner)
    }
    val isPressed by interactionSource.collectIsPressedAsState()
    val topCorner by animateDpAsState(
        targetValue = if (isPressed || isFirst) shapes.groupOuterCorner else shapes.groupInnerCorner,
        label = "EntityCardTopCorner",
    )
    val bottomCorner by animateDpAsState(
        targetValue = if (isPressed || isLast) shapes.groupOuterCorner else shapes.groupInnerCorner,
        label = "EntityCardBottomCorner",
    )
    return RoundedCornerShape(
        topStart = topCorner,
        topEnd = topCorner,
        bottomStart = bottomCorner,
        bottomEnd = bottomCorner,
    )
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

// 右侧「更多」三点钮：onMore 为空则不渲染；40dp 圆槽（与双行文字同高，单双行统一 64dp 且保留足够触控热区）
@Composable
private fun EntityCardMoreButton(onMore: (() -> Unit)?) {
    if (onMore == null) return
    Box(
        modifier = Modifier
            .size(Dimens.entityCardMoreSize)
            .clip(CircleShape)
            .clickable(onClick = onMore),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = AppIcons.More_Vertical,
            contentDescription = stringResource(R.string.common_more),
            modifier = Modifier.size(Dimens.iconMedium),
        )
    }
}

// 标题后的小徽标（如预设「默认」）：统一接入 SurfaceSlot.Badge 槽位
@Composable
private fun EntityCardBadge(text: String) {
    val badgeShape = LocalMioStyleKit.current.shapes.shapeFor(Dimens.entityCardBadgeCorner)
    val engine = LocalSurfaceEngine.current
    val skin = LocalMioStyleKit.current.controlTheme.skin
    val textColor = if (skin == ControlSkin.Material) {
        MaterialTheme.colorScheme.onPrimaryContainer
    } else {
        MaterialTheme.colorScheme.primary
    }
    Box(
        modifier = Modifier
            .surface(engine.surface(SurfaceSlot.Badge, null), badgeShape)
            .padding(
                horizontal = Dimens.entityCardBadgePaddingH,
                vertical = Dimens.entityCardBadgePaddingV,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            color = textColor,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Preview(showBackground = true)
@Composable
private fun EntityCardPreview() {
    MioTheme {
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
