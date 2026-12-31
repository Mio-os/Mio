package com.mine.mio.core.designsystem.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.colorspace.ColorSpaces
import androidx.compose.ui.tooling.preview.Preview
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.mioSpacing
import com.mine.mio.core.designsystem.theme.style.LocalMioStyleKit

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

// 类/容器卡片唯一 A 类门面（派发至 StylePack.compositeRenderer.EntityCard）：
// 行首图标 + 名称/副标题 + 可选徽标 + 可选尾部控件 + 「更多」三点；支持 onLongClick 与 scrollableTitle。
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
    onLongClick: (() -> Unit)? = null,
    scrollableTitle: Boolean = false,
    moreContentDescription: String? = null,
) {
    LocalMioStyleKit.current.compositeRenderer.EntityCard(
        title = title,
        onClick = onClick,
        modifier = modifier,
        titleModifier = titleModifier,
        subtitle = subtitle,
        badge = badge,
        iconType = iconType,
        iconImage = iconImage,
        iconModifier = iconModifier,
        leading = leading,
        trailing = trailing,
        onMore = onMore,
        moreContentDescription = moreContentDescription,
        selected = selected,
        grouped = grouped,
        isFirst = isFirst,
        isLast = isLast,
        onLongClick = onLongClick,
        scrollableTitle = scrollableTitle,
    )
}

@Preview(showBackground = true)
@Composable
private fun EntityCardPreview() {
    MioTheme {
        Column(
            modifier = Modifier.padding(MaterialTheme.mioSpacing.l),
            verticalArrangement = Arrangement.spacedBy(MaterialTheme.mioSpacing.s),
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
