package com.mine.mio.feature.settings.component

import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.style.MioStyleKit
import com.mine.mio.core.designsystem.theme.style.SurfaceEngine
import com.mine.mio.core.designsystem.theme.style.SurfaceSlot
import com.mine.mio.core.designsystem.theme.style.surface

private val ExpressiveMinOuter = 8.dp
private val ExpressiveMaxOuter = 12.dp
private val ExpressiveMinInner = 2.dp
private val ExpressiveMaxInner = 4.dp
private val ExpressiveBackSize = 6.dp
private val ExpressiveTitleWidth = 40.dp
private val ExpressiveTitleHeight = 7.dp
private val ExpressiveCardTopHeight = 17.dp
private val ExpressiveCardBottomHeight = 13.dp
private val ExpressiveBarHeight = 15.dp
private val ExpressiveIndicatorWidth = 14.dp
private val ExpressiveIndicatorHeight = 8.dp
private val ExpressiveOrbSize = 11.dp
private val ExpressiveOrbCorner = 3.dp
private val ExpressiveBarPadH = 6.dp
private val ExpressiveTinyGap = 2.dp
private val ExpressiveDotSize = 5.dp

// Material 3 Expressive 骨相骨架预览：展开式 LargeFlexibleTopAppBar 标题区、24dp/4dp 拼合色调卡与浮动胶囊底栏 + 圆角方 Orb。
@Composable
internal fun ExpressivePhoneWireframe(
    kit: MioStyleKit,
    previewEngine: SurfaceEngine,
    frameShape: Shape,
    frameHeight: Dp,
    pillWidth: Dp,
    borderWidth: Dp,
    canvasColor: Color,
    frameBorderColor: Color,
) {
    val scheme = MaterialTheme.colorScheme
    val outer = (kit.shapes.groupOuterCorner * 0.5f).coerceIn(ExpressiveMinOuter, ExpressiveMaxOuter)
    val inner = (kit.shapes.groupInnerCorner * 0.5f).coerceIn(ExpressiveMinInner, ExpressiveMaxInner)
    val topCardShape = kit.shapes.shapeFor(outer, outer, inner, inner)
    val bottomCardShape = kit.shapes.shapeFor(inner, inner, outer, outer)
    val orbShape = kit.shapes.shapeFor(ExpressiveOrbCorner)
    val cardStyle = previewEngine.surface(SurfaceSlot.Card, null)
    val highlightStyle = previewEngine.surface(SurfaceSlot.CardSelected, null)
    val barStyle = previewEngine.surface(SurfaceSlot.BottomBar, null)

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .height(frameHeight)
            .clip(frameShape)
            .background(canvasColor)
            .border(borderWidth, frameBorderColor, frameShape)
            .padding(Dimens.spacingS),
        verticalArrangement = Arrangement.SpaceBetween,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(ExpressiveTinyGap)) {
            Box(Modifier.size(ExpressiveBackSize).surface(barStyle, CircleShape))
            Box(
                Modifier
                    .width(ExpressiveTitleWidth)
                    .height(ExpressiveTitleHeight)
                    .clip(CircleShape)
                    .background(scheme.onSurface.copy(alpha = 0.68f)),
            )
        }
        Column(verticalArrangement = Arrangement.spacedBy(ExpressiveTinyGap)) {
            Box(Modifier.fillMaxWidth().height(ExpressiveCardTopHeight).surface(cardStyle, topCardShape))
            Box(Modifier.fillMaxWidth().height(ExpressiveCardBottomHeight).surface(highlightStyle, bottomCardShape))
        }
        Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            Row(
                modifier = Modifier
                    .width(pillWidth)
                    .height(ExpressiveBarHeight)
                    .surface(barStyle, CircleShape)
                    .padding(horizontal = ExpressiveBarPadH),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    Modifier
                        .width(ExpressiveIndicatorWidth)
                        .height(ExpressiveIndicatorHeight)
                        .surface(highlightStyle, CircleShape),
                )
                Box(Modifier.size(ExpressiveOrbSize).clip(orbShape).background(scheme.primary))
                Box(
                    Modifier
                        .size(ExpressiveDotSize)
                        .clip(CircleShape)
                        .background(scheme.onSurfaceVariant.copy(alpha = 0.45f)),
                )
            }
        }
    }
}
