package com.mine.mio.feature.settings.component

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.icon.AppIcons
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.style.LocalMioStyleKit
import com.mine.mio.core.designsystem.theme.style.MioPageChrome
import com.mine.mio.core.designsystem.theme.style.MioStyleKit
import com.mine.mio.core.designsystem.theme.style.MioStyleKits
import com.mine.mio.core.designsystem.theme.style.SchemeColorSlot
import com.mine.mio.core.designsystem.theme.style.solidColor
import com.mine.mio.core.designsystem.theme.textColors
import com.mine.mio.feature.settings.R

private val StyleCardPadding = 12.dp
private val StyleCardSelectedBorder = 2.dp
private val StyleCardIdleBorder = 1.dp
private const val StyleCardIdleBorderAlpha = 0.55f
private val StyleCardCheckBadgeSize = 20.dp
private val StyleCardCheckIconSize = 13.dp
private val WireframeHeight = 104.dp
private val WireframeCorner = 12.dp
private val WireframeTopBarHeight = 20.dp
private val WireframeCardHeight = 18.dp
private val WireframeBottomBarHeight = 16.dp
private val WireframePillWidth = 64.dp
private val WireframePillHeight = 14.dp
private val WireframeLineSmall = 5.dp
private val WireframeTitleWidth = 36.dp
private val WireframeLargeTitleWidth = 44.dp
private val WireframeLargeTitleHeight = 8.dp
private val WireframeActionDotSize = 12.dp
private val WireframeDotSize = 5.dp
private val WireframeTinyGap = 2.dp

// 单个 UI 风格骨架预览卡：底色与圆角严格对齐下方 CardGroup（统一 SurfaceBright，绝不用 primaryContainer 糊成黑块），
// 选中态通过清晰 primary 描边与「当前启用」徽章区分。
@Composable
internal fun StyleKitWireframeCard(
    kit: MioStyleKit,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val scheme = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(LocalMioStyleKit.current.shapes.groupOuterCorner)
    val border = BorderStroke(
        width = if (selected) StyleCardSelectedBorder else StyleCardIdleBorder,
        color = if (selected) scheme.primary else scheme.outlineVariant.copy(alpha = StyleCardIdleBorderAlpha),
    )

    Surface(
        modifier = modifier.clip(shape).clickable(onClick = onClick),
        shape = shape,
        color = solidColor(SchemeColorSlot.SurfaceBright),
        border = border,
    ) {
        Column(
            modifier = Modifier.padding(StyleCardPadding),
            verticalArrangement = Arrangement.spacedBy(Dimens.spacingS),
        ) {
            PhoneChromeWireframe(pageChrome = kit.pageChrome)
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Dimens.spacingXs),
            ) {
                Text(
                    text = kit.label,
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.textColors.primary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                if (selected) {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .size(StyleCardCheckBadgeSize)
                            .clip(CircleShape)
                            .background(scheme.primary.copy(alpha = 0.14f)),
                    ) {
                        Icon(
                            imageVector = AppIcons.Settings_Check,
                            contentDescription = stringResource(R.string.settings_style_active_badge),
                            tint = scheme.primary,
                            modifier = Modifier.size(StyleCardCheckIconSize),
                        )
                    }
                }
            }
            Text(
                text = kit.description,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.textColors.secondary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

// 迷你手机界面骨架示意：直观区分「经典折叠顶栏 + 贴底栏」与「悬浮大标题 + 胶囊底栏」
@Composable
private fun PhoneChromeWireframe(pageChrome: MioPageChrome) {
    val scheme = MaterialTheme.colorScheme
    val frameShape = RoundedCornerShape(WireframeCorner)
    val cardShape = RoundedCornerShape(Dimens.spacingS)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .height(WireframeHeight)
            .clip(frameShape)
            .background(scheme.surfaceContainerLow)
            .border(StyleCardIdleBorder, scheme.outlineVariant.copy(alpha = StyleCardIdleBorderAlpha), frameShape)
            .padding(Dimens.spacingS),
        verticalArrangement = Arrangement.SpaceBetween,
    ) {
        if (pageChrome == MioPageChrome.Classic) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(WireframeTopBarHeight)
                    .clip(cardShape)
                    .background(scheme.surfaceContainerHighest)
                    .padding(horizontal = Dimens.spacingS),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Dimens.spacingXs),
            ) {
                Box(
                    modifier = Modifier
                        .size(WireframeDotSize)
                        .clip(CircleShape)
                        .background(scheme.primary),
                )
                Box(
                    modifier = Modifier
                        .width(WireframeTitleWidth)
                        .height(WireframeLineSmall)
                        .clip(CircleShape)
                        .background(scheme.onSurfaceVariant.copy(alpha = 0.55f)),
                )
            }
        } else {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = Dimens.spacingXs, vertical = WireframeTinyGap),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Box(
                    modifier = Modifier
                        .width(WireframeLargeTitleWidth)
                        .height(WireframeLargeTitleHeight)
                        .clip(CircleShape)
                        .background(scheme.primary),
                )
                Box(
                    modifier = Modifier
                        .size(WireframeActionDotSize)
                        .clip(CircleShape)
                        .background(scheme.surfaceContainerHighest),
                )
            }
        }

        Column(verticalArrangement = Arrangement.spacedBy(Dimens.spacingXs)) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(WireframeCardHeight)
                    .clip(cardShape)
                    .background(solidColor(SchemeColorSlot.SurfaceBright)),
            )
            Box(
                modifier = Modifier
                    .fillMaxWidth(0.76f)
                    .height(WireframeCardHeight)
                    .clip(cardShape)
                    .background(scheme.surfaceContainerHigh),
            )
        }

        if (pageChrome == MioPageChrome.Classic) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(WireframeBottomBarHeight)
                    .clip(cardShape)
                    .background(scheme.surfaceContainerHighest),
            )
        } else {
            Box(
                modifier = Modifier.fillMaxWidth(),
                contentAlignment = Alignment.Center,
            ) {
                Row(
                    modifier = Modifier
                        .width(WireframePillWidth)
                        .height(WireframePillHeight)
                        .clip(CircleShape)
                        .background(solidColor(SchemeColorSlot.SurfaceBright))
                        .border(StyleCardIdleBorder, scheme.outlineVariant, CircleShape),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        modifier = Modifier
                            .size(WireframeDotSize)
                            .clip(CircleShape)
                            .background(scheme.primary),
                    )
                    Box(
                        modifier = Modifier
                            .size(WireframeDotSize)
                            .clip(CircleShape)
                            .background(scheme.outline),
                    )
                    Box(
                        modifier = Modifier
                            .size(WireframeDotSize)
                            .clip(CircleShape)
                            .background(scheme.outline),
                    )
                }
            }
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun StyleKitWireframeCardPreview() {
    MioTheme {
        Row(
            modifier = Modifier.padding(Dimens.spacingL),
            horizontalArrangement = Arrangement.spacedBy(Dimens.spacingS),
        ) {
            StyleKitWireframeCard(
                kit = MioStyleKits.Classic,
                selected = true,
                onClick = {},
                modifier = Modifier.weight(1f),
            )
            StyleKitWireframeCard(
                kit = MioStyleKits.Floating,
                selected = false,
                onClick = {},
                modifier = Modifier.weight(1f),
            )
        }
    }
}
