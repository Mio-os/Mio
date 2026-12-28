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
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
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
import com.mine.mio.core.designsystem.theme.style.ControlSkin
import com.mine.mio.core.designsystem.theme.style.GroupCardVariant
import com.mine.mio.core.designsystem.theme.style.LocalMioStyleKit
import com.mine.mio.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.mio.core.designsystem.theme.style.MioPageChrome
import com.mine.mio.core.designsystem.theme.style.MioStyleKit
import com.mine.mio.core.designsystem.theme.style.MioStyleKits
import com.mine.mio.core.designsystem.theme.style.SurfaceSlot
import com.mine.mio.core.designsystem.theme.style.rememberSurfaceEngine
import com.mine.mio.core.designsystem.theme.style.surface
import com.mine.mio.core.designsystem.theme.textColors
import com.mine.mio.core.model.SurfacePackRecipes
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
    val containerColor = engine.cardContainerColor(scheme.surfaceBright)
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

// 迷你手机界面骨架示意：纯声明式读取 kit 的默认材质包、圆角曲率（Circular / Squircle）、
// 页面顶底栏壳体（Classic / Floating）与分组卡片拓扑（Split / SingleEtched / SingleHairlineInset），
// 任意内置或用户动态导入的自定义 MioStyleKit 零代码补丁自动生成匹配缩略骨架。
@Composable
private fun PhoneChromeWireframe(kit: MioStyleKit) {
    val scheme = MaterialTheme.colorScheme
    val previewPack = remember(kit.id, kit.surfaceCapabilities.defaultPresetId) {
        SurfacePackRecipes.defaultForStyleKit(kit.id, kit.surfaceCapabilities.defaultPresetId)
    }
    val previewEngine = rememberSurfaceEngine(activePack = previewPack, styleKit = kit)
    val frameShape = kit.shapes.shapeFor(WireframeCorner)
    val scaledCardRadius = (kit.shapes.groupOuterCorner * 0.45f).coerceIn(Dimens.spacingXs, WireframeCorner)
    val cardShape = kit.shapes.shapeFor(scaledCardRadius)
    val canvasColor = previewEngine.pageCanvasColor(scheme.surfaceContainerLow)
    val frameBorderColor = previewEngine.dividerColor(
        scheme.outlineVariant.copy(alpha = StyleCardIdleBorderAlpha),
    )
    val useTactileInset = kit.controlTheme.skin == ControlSkin.TactileMonolith
    val navSlot = if (useTactileInset) SurfaceSlot.ControlInset else SurfaceSlot.Pill
    val cardStyle = previewEngine.surface(SurfaceSlot.Card, null)
    val secondaryCardStyle = previewEngine.surface(SurfaceSlot.ControlInset, null)

    if (kit.pageChrome == MioPageChrome.Expressive) {
        ExpressivePhoneWireframe(
            kit = kit,
            previewEngine = previewEngine,
            frameShape = frameShape,
            frameHeight = WireframeHeight,
            pillWidth = WireframePillWidth,
            borderWidth = StyleCardIdleBorder,
            canvasColor = canvasColor,
            frameBorderColor = frameBorderColor,
        )
        return
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .height(WireframeHeight)
            .clip(frameShape)
            .background(canvasColor)
            .border(StyleCardIdleBorder, frameBorderColor, frameShape)
            .padding(Dimens.spacingS),
        verticalArrangement = Arrangement.SpaceBetween,
    ) {
        if (kit.pageChrome == MioPageChrome.Classic) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(WireframeTopBarHeight)
                    .surface(previewEngine.surface(navSlot, null), cardShape)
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
                        .background(scheme.onSurface.copy(alpha = 0.48f)),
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
                        .height(if (kit.shapes.groupCardVariant == GroupCardVariant.Split) WireframeLargeTitleHeight else WireframeIslandHeight)
                        .then(
                            if (kit.shapes.groupCardVariant == GroupCardVariant.Split) {
                                Modifier.clip(CircleShape).background(scheme.primary)
                            } else {
                                Modifier.surface(previewEngine.surface(SurfaceSlot.Pill, null), CircleShape)
                            },
                        ),
                )
                Box(
                    modifier = Modifier
                        .size(if (useTactileInset) WireframeIslandHeight else WireframeActionDotSize)
                        .surface(previewEngine.surface(navSlot, null), CircleShape),
                )
            }
        }

        when (kit.shapes.groupCardVariant) {
            GroupCardVariant.Split -> {
                Column(verticalArrangement = Arrangement.spacedBy(Dimens.spacingXs)) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(WireframeCardHeight)
                            .surface(cardStyle, cardShape),
                    )
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(0.76f)
                            .height(WireframeCardHeight)
                            .surface(secondaryCardStyle, cardShape),
                    )
                }
            }
            GroupCardVariant.SingleEtched -> {
                val (etchDark, etchLight) = previewEngine.etchedDividerColors()
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(WireframeSheetHeight)
                        .surface(cardStyle, cardShape)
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
                        Box(modifier = Modifier.fillMaxWidth().height(WireframeEtchHalf).background(etchDark))
                        Box(modifier = Modifier.fillMaxWidth().height(WireframeEtchHalf).background(etchLight))
                    }
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(0.55f)
                            .height(WireframeLineSmall)
                            .clip(CircleShape)
                            .background(scheme.onSurfaceVariant.copy(alpha = 0.4f)),
                    )
                }
            }
            GroupCardVariant.SingleHairlineInset -> {
                val sepColor = previewEngine.dividerColor(
                    scheme.outlineVariant.copy(alpha = StyleCardIdleBorderAlpha),
                )
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(WireframeSheetHeight)
                        .surface(cardStyle, cardShape)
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
                            .background(sepColor),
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
            }
        }

        if (kit.pageChrome == MioPageChrome.Classic) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(WireframeBottomBarHeight)
                    .surface(
                        previewEngine.surface(
                            if (useTactileInset) SurfaceSlot.ControlInset else SurfaceSlot.BottomBar,
                            null,
                        ),
                        if (useTactileInset) CircleShape else cardShape,
                    ),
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
                        .surface(previewEngine.surface(SurfaceSlot.BottomBar, null), CircleShape),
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
                            .background(scheme.onSurfaceVariant.copy(alpha = 0.45f)),
                    )
                    Box(
                        modifier = Modifier
                            .size(WireframeDotSize)
                            .clip(CircleShape)
                            .background(scheme.onSurfaceVariant.copy(alpha = 0.45f)),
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
        Column(
            modifier = Modifier.padding(Dimens.spacingL),
            verticalArrangement = Arrangement.spacedBy(Dimens.spacingS),
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(Dimens.spacingS)) {
                StyleKitWireframeCard(MioStyleKits.Original, selected = true, onClick = {}, modifier = Modifier.weight(1f))
                StyleKitWireframeCard(MioStyleKits.Neumorphism, selected = false, onClick = {}, modifier = Modifier.weight(1f))
            }
            Row(horizontalArrangement = Arrangement.spacedBy(Dimens.spacingS)) {
                StyleKitWireframeCard(MioStyleKits.LiquidGlass, selected = false, onClick = {}, modifier = Modifier.weight(1f))
                StyleKitWireframeCard(MioStyleKits.M3e, selected = false, onClick = {}, modifier = Modifier.weight(1f))
            }
        }
    }
}
