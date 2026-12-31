package com.mine.mio.core.designsystem.theme.style.packs.original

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

private val PreviewHeight = 104.dp
private val PreviewPadS = 8.dp
private val PreviewPadXs = 4.dp
private val PreviewFrameCorner = 12.dp
private val PreviewCardCorner = 10.dp
private val PreviewBorderWidth = 1.dp
private val PreviewTitleWidth = 44.dp
private val PreviewTitleHeight = 8.dp
private val PreviewActionSize = 12.dp
private val PreviewCardHeight = 18.dp
private val PreviewPillWidth = 64.dp
private val PreviewPillHeight = 14.dp
private val PreviewDotSize = 5.dp
private val PreviewTinyGap = 2.dp
private const val PreviewBorderAlpha = 0.55f
private const val PreviewMutedDotAlpha = 0.45f
private const val PreviewSecondaryCardWidth = 0.76f

/** Mio 原风自持缩略骨架预览卡（纯参数驱动，零业务设置依赖）。 */
@Composable
fun OriginalPreviewCard(
    palette: ColorScheme,
    isDark: Boolean,
) {
    val frameShape = RoundedCornerShape(PreviewFrameCorner)
    val cardShape = RoundedCornerShape(PreviewCardCorner)
    val borderColor = palette.outlineVariant.copy(alpha = PreviewBorderAlpha)
    val canvasColor = if (isDark) palette.surface else palette.surfaceContainerLow
    val topCardColor = if (isDark) palette.surfaceContainer else palette.surfaceBright
    val pillColor = if (isDark) palette.surfaceContainerHigh else palette.surfaceContainer

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .height(PreviewHeight)
            .clip(frameShape)
            .background(canvasColor)
            .border(PreviewBorderWidth, borderColor, frameShape)
            .padding(PreviewPadS),
        verticalArrangement = Arrangement.SpaceBetween,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = PreviewPadXs, vertical = PreviewTinyGap),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Box(
                modifier = Modifier
                    .width(PreviewTitleWidth)
                    .height(PreviewTitleHeight)
                    .clip(CircleShape)
                    .background(palette.primary),
            )
            Box(
                modifier = Modifier
                    .size(PreviewActionSize)
                    .clip(CircleShape)
                    .background(palette.surfaceContainerHigh),
            )
        }
        Column(verticalArrangement = Arrangement.spacedBy(PreviewPadXs)) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(PreviewCardHeight)
                    .clip(cardShape)
                    .background(topCardColor),
            )
            Box(
                modifier = Modifier
                    .fillMaxWidth(PreviewSecondaryCardWidth)
                    .height(PreviewCardHeight)
                    .clip(cardShape)
                    .background(palette.surfaceContainerHigh),
            )
        }
        Box(
            modifier = Modifier.fillMaxWidth(),
            contentAlignment = Alignment.Center,
        ) {
            Row(
                modifier = Modifier
                    .width(PreviewPillWidth)
                    .height(PreviewPillHeight)
                    .clip(CircleShape)
                    .background(pillColor)
                    .border(PreviewBorderWidth, borderColor, CircleShape),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(modifier = Modifier.size(PreviewDotSize).clip(CircleShape).background(palette.primary))
                Box(
                    modifier = Modifier
                        .size(PreviewDotSize)
                        .clip(CircleShape)
                        .background(palette.onSurfaceVariant.copy(alpha = PreviewMutedDotAlpha)),
                )
                Box(
                    modifier = Modifier
                        .size(PreviewDotSize)
                        .clip(CircleShape)
                        .background(palette.onSurfaceVariant.copy(alpha = PreviewMutedDotAlpha)),
                )
            }
        }
    }
}
