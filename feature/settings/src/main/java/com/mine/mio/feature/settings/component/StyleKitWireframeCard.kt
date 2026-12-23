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
import com.mine.mio.core.designsystem.theme.style.GroupCardVariant
import com.mine.mio.core.designsystem.theme.style.LocalMioStyleKit
import com.mine.mio.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.mio.core.designsystem.theme.style.MioPageChrome
import com.mine.mio.core.designsystem.theme.style.MioStyleKit
import com.mine.mio.core.designsystem.theme.style.MioStyleKits
import com.mine.mio.core.designsystem.theme.style.SchemeColorSlot
import com.mine.mio.core.designsystem.theme.style.rememberLiquidGlassColors
import com.mine.mio.core.designsystem.theme.style.rememberMonolithColors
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
private val WireframeEtchHalf = 1.dp
private val WireframeHairline = 0.5.dp
private val WireframeSheetHeight = 38.dp
private val WireframeInsetStart = 8.dp
private val WireframeIslandWidth = 34.dp
private val WireframeIslandHeight = 14.dp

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
    val shapes = LocalMioStyleKit.current.shapes
    val shape = shapes.shapeFor(shapes.groupOuterCorner)
    val engine = LocalSurfaceEngine.current
    val containerColor = when {
        engine.isMonolith -> rememberMonolithColors().base
        engine.isLiquidGlass -> rememberLiquidGlassColors().sheet
        else -> solidColor(SchemeColorSlot.SurfaceBright)
    }
    val border = BorderStroke(
        width = if (selected) StyleCardSelectedBorder else StyleCardIdleBorder,
        color = if (selected) scheme.primary else scheme.outlineVariant.copy(alpha = StyleCardIdleBorderAlpha),
    )

    Surface(
        modifier = modifier.clip(shape).clickable(onClick = onClick),
        shape = shape,
        color = containerColor,
        border = border,
    ) {
        Column(
            modifier = Modifier.padding(StyleCardPadding),
            verticalArrangement = Arrangement.spacedBy(Dimens.spacingS),
        ) {
            PhoneChromeWireframe(kit = kit)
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

// 迷你手机界面骨架示意：直观区分 4 套骨相（经典拼缝 / 沉浸悬浮 / 纯新拟态蚀刻整壳 / iOS 液态玻璃水晶岛）
@Composable
private fun PhoneChromeWireframe(kit: MioStyleKit) {
    val scheme = MaterialTheme.colorScheme
    val frameShape = RoundedCornerShape(WireframeCorner)
    val cardShape = RoundedCornerShape(Dimens.spacingS)

    if (kit.shapes.groupCardVariant == GroupCardVariant.SingleEtched) {
        val mono = rememberMonolithColors()
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .height(WireframeHeight)
                .clip(frameShape)
                .background(mono.base)
                .border(StyleCardIdleBorder, mono.rimDark, frameShape)
                .padding(Dimens.spacingS),
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(Dimens.spacingXs),
                ) {
                    Box(modifier = Modifier.size(WireframeDotSize).clip(CircleShape).background(scheme.primary))
                    Box(
                        modifier = Modifier
                            .width(WireframeTitleWidth)
                            .height(WireframeLineSmall)
                            .clip(CircleShape)
                            .background(scheme.onSurface.copy(alpha = 0.45f)),
                    )
                }
                Box(
                    modifier = Modifier
                        .width(WireframeIslandWidth)
                        .height(WireframeIslandHeight)
                        .clip(CircleShape)
                        .background(mono.base)
                        .border(StyleCardIdleBorder, mono.etchDark, CircleShape),
                )
            }
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(WireframeSheetHeight)
                    .clip(cardShape)
                    .background(mono.base)
                    .border(StyleCardIdleBorder, mono.rimLight, cardShape)
                    .padding(horizontal = Dimens.spacingS),
                verticalArrangement = Arrangement.SpaceEvenly,
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth(0.72f)
                        .height(WireframeLineSmall)
                        .clip(CircleShape)
                        .background(scheme.onSurface.copy(alpha = 0.42f)),
                )
                Column(modifier = Modifier.fillMaxWidth()) {
                    Box(modifier = Modifier.fillMaxWidth().height(WireframeEtchHalf).background(mono.etchDark))
                    Box(modifier = Modifier.fillMaxWidth().height(WireframeEtchHalf).background(mono.etchLight))
                }
                Box(
                    modifier = Modifier
                        .fillMaxWidth(0.55f)
                        .height(WireframeLineSmall)
                        .clip(CircleShape)
                        .background(scheme.onSurfaceVariant.copy(alpha = 0.4f)),
                )
            }
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(WireframeBottomBarHeight)
                    .clip(CircleShape)
                    .background(mono.base)
                    .border(StyleCardIdleBorder, mono.etchDark, CircleShape),
            )
        }
        return
    }

    if (kit.shapes.groupCardVariant == GroupCardVariant.SingleHairlineInset) {
        val lg = rememberLiquidGlassColors()
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .height(WireframeHeight)
                .clip(frameShape)
                .background(lg.canvas)
                .border(StyleCardIdleBorder, lg.separator, frameShape)
                .padding(Dimens.spacingS),
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Box(
                    modifier = Modifier
                        .width(WireframeLargeTitleWidth)
                        .height(WireframeIslandHeight)
                        .clip(CircleShape)
                        .background(lg.glassBg)
                        .border(WireframeHairline, lg.glassBorder, CircleShape),
                )
                Box(
                    modifier = Modifier
                        .size(WireframeActionDotSize)
                        .clip(CircleShape)
                        .background(lg.glassBg)
                        .border(WireframeHairline, lg.glassBorder, CircleShape),
                )
            }
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(WireframeSheetHeight)
                    .clip(cardShape)
                    .background(lg.sheet)
                    .padding(vertical = Dimens.spacingXs),
                verticalArrangement = Arrangement.SpaceEvenly,
            ) {
                Box(
                    modifier = Modifier
                        .padding(horizontal = Dimens.spacingS)
                        .fillMaxWidth(0.7f)
                        .height(WireframeLineSmall)
                        .clip(CircleShape)
                        .background(scheme.onSurface.copy(alpha = 0.42f)),
                )
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = WireframeInsetStart)
                        .height(WireframeHairline)
                        .background(lg.separator),
                )
                Box(
                    modifier = Modifier
                        .padding(horizontal = Dimens.spacingS)
                        .fillMaxWidth(0.5f)
                        .height(WireframeLineSmall)
                        .clip(CircleShape)
                        .background(scheme.primary.copy(alpha = 0.72f)),
                )
            }
            Box(
                modifier = Modifier.fillMaxWidth(),
                contentAlignment = Alignment.Center,
            ) {
                Row(
                    modifier = Modifier
                        .width(WireframePillWidth)
                        .height(WireframePillHeight)
                        .clip(CircleShape)
                        .background(lg.glassBg)
                        .border(WireframeHairline, lg.glassBorder, CircleShape),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(modifier = Modifier.size(WireframeDotSize).clip(CircleShape).background(scheme.primary))
                    Box(modifier = Modifier.size(WireframeDotSize).clip(CircleShape).background(scheme.onSurfaceVariant.copy(alpha = 0.45f)))
                    Box(modifier = Modifier.size(WireframeDotSize).clip(CircleShape).background(scheme.onSurfaceVariant.copy(alpha = 0.45f)))
                }
            }
        }
        return
    }

    val pageChrome = kit.pageChrome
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
