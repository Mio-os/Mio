package com.mine.mio.core.designsystem.theme.style.packs.m3e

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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.theme.Dimens

private val PreviewHeight = 104.dp
private val PreviewFrameCorner = 12.dp
private val PreviewOuterCorner = 12.dp
private val PreviewInnerCorner = 2.dp
private val PreviewBorderWidth = 1.dp
private val PreviewBackSize = 6.dp
private val PreviewTitleWidth = 40.dp
private val PreviewTitleHeight = 7.dp
private val PreviewCardTopHeight = 17.dp
private val PreviewCardBottomHeight = 13.dp
private val PreviewBarWidth = 64.dp
private val PreviewBarHeight = 15.dp
private val PreviewIndicatorWidth = 14.dp
private val PreviewIndicatorHeight = 8.dp
private val PreviewOrbSize = 11.dp
private val PreviewOrbCorner = 3.dp
private val PreviewBarPadH = 6.dp
private val PreviewTinyGap = 2.dp
private val PreviewDotSize = 5.dp
private const val PreviewTitleAlpha = 0.68f
private const val PreviewDotAlpha = 0.45f

/** Material 3 Expressive 自持缩略骨架预览卡（展开式大标题、24dp/4dp 拼合色调卡与浮动胶囊底栏 + 圆角方 Orb）。 */
@Composable
fun M3ePreviewCard(
    palette: ColorScheme,
    isDark: Boolean,
) {
    val frameShape = RoundedCornerShape(PreviewFrameCorner)
    val topCardShape = RoundedCornerShape(PreviewOuterCorner, PreviewOuterCorner, PreviewInnerCorner, PreviewInnerCorner)
    val bottomCardShape = RoundedCornerShape(PreviewInnerCorner, PreviewInnerCorner, PreviewOuterCorner, PreviewOuterCorner)
    val orbShape = RoundedCornerShape(PreviewOrbCorner)
    val canvasColor = if (isDark) palette.surface else palette.surfaceContainerLow
    val topCardColor = if (isDark) palette.surfaceContainer else palette.surfaceContainerLowest
    val barColor = if (isDark) palette.surfaceContainerHighest else palette.surfaceContainerHigh

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .height(PreviewHeight)
            .clip(frameShape)
            .background(canvasColor)
            .border(PreviewBorderWidth, palette.outlineVariant, frameShape)
            .padding(Dimens.spacingS),
        verticalArrangement = Arrangement.SpaceBetween,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(PreviewTinyGap)) {
            Box(
                modifier = Modifier
                    .size(PreviewBackSize)
                    .clip(CircleShape)
                    .background(palette.surfaceContainerHigh),
            )
            Box(
                modifier = Modifier
                    .width(PreviewTitleWidth)
                    .height(PreviewTitleHeight)
                    .clip(CircleShape)
                    .background(palette.onSurface.copy(alpha = PreviewTitleAlpha)),
            )
        }
        Column(verticalArrangement = Arrangement.spacedBy(PreviewTinyGap)) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(PreviewCardTopHeight)
                    .clip(topCardShape)
                    .background(topCardColor),
            )
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(PreviewCardBottomHeight)
                    .clip(bottomCardShape)
                    .background(palette.secondaryContainer),
            )
        }
        Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            Row(
                modifier = Modifier
                    .width(PreviewBarWidth)
                    .height(PreviewBarHeight)
                    .clip(CircleShape)
                    .background(barColor)
                    .padding(horizontal = PreviewBarPadH),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier
                        .width(PreviewIndicatorWidth)
                        .height(PreviewIndicatorHeight)
                        .clip(CircleShape)
                        .background(palette.secondaryContainer),
                )
                Box(
                    modifier = Modifier
                        .size(PreviewOrbSize)
                        .clip(orbShape)
                        .background(palette.primary),
                )
                Box(
                    modifier = Modifier
                        .size(PreviewDotSize)
                        .clip(CircleShape)
                        .background(palette.onSurfaceVariant.copy(alpha = PreviewDotAlpha)),
                )
            }
        }
    }
}
