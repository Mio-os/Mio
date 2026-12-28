package com.mine.mio.core.designsystem.theme.style.packs.liquidglass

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
import androidx.compose.material3.ColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.style.ContinuousRoundedCornerShape

private val PreviewHeight = 104.dp
private val PreviewFrameCorner = 12.dp
private val PreviewSheetCorner = 8.dp
private val PreviewBorderWidth = 1.dp
private val PreviewHairline = 0.5.dp
private val PreviewIslandWidth = 44.dp
private val PreviewIslandHeight = 14.dp
private val PreviewActionSize = 12.dp
private val PreviewSheetHeight = 38.dp
private val PreviewLineHeight = 5.dp
private val PreviewInsetStart = 8.dp
private val PreviewPillWidth = 64.dp
private val PreviewPillHeight = 14.dp
private val PreviewDotSize = 5.dp
private val PreviewTinyGap = 2.dp
private const val PreviewLineAlpha = 0.42f
private const val PreviewPrimaryLineAlpha = 0.72f
private const val PreviewMutedDotAlpha = 0.45f

/** 液态玻璃自持缩略骨架预览卡（OLED 暗底 / 纯白卡片 / 超椭圆 / 0.5dp 发丝分割线与水晶悬浮岛）。 */
@Composable
fun LiquidGlassPreviewCard(
    palette: ColorScheme,
    isDark: Boolean,
) {
    val lg = remember(palette.surfaceContainer, isDark) {
        deriveLiquidGlassColors(palette.surfaceContainer, isDark)
    }
    val frameShape = ContinuousRoundedCornerShape(PreviewFrameCorner)
    val sheetShape = ContinuousRoundedCornerShape(PreviewSheetCorner)

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .height(PreviewHeight)
            .clip(frameShape)
            .background(lg.canvas)
            .border(PreviewBorderWidth, lg.separator, frameShape)
            .padding(Dimens.spacingS),
        verticalArrangement = Arrangement.SpaceBetween,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = Dimens.spacingXs, vertical = PreviewTinyGap),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Box(
                modifier = Modifier
                    .width(PreviewIslandWidth)
                    .height(PreviewIslandHeight)
                    .clip(CircleShape)
                    .background(lg.glassBg)
                    .border(PreviewHairline, lg.glassBorder, CircleShape),
            )
            Box(
                modifier = Modifier
                    .size(PreviewActionSize)
                    .clip(CircleShape)
                    .background(lg.glassBg)
                    .border(PreviewHairline, lg.glassBorder, CircleShape),
            )
        }
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .height(PreviewSheetHeight)
                .clip(sheetShape)
                .background(lg.sheet)
                .padding(vertical = Dimens.spacingXs),
            verticalArrangement = Arrangement.SpaceEvenly,
        ) {
            Box(
                modifier = Modifier
                    .padding(horizontal = Dimens.spacingS)
                    .fillMaxWidth(0.7f)
                    .height(PreviewLineHeight)
                    .clip(CircleShape)
                    .background(palette.onSurface.copy(alpha = PreviewLineAlpha)),
            )
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = PreviewInsetStart)
                    .height(PreviewHairline)
                    .background(lg.separator),
            )
            Box(
                modifier = Modifier
                    .padding(horizontal = Dimens.spacingS)
                    .fillMaxWidth(0.5f)
                    .height(PreviewLineHeight)
                    .clip(CircleShape)
                    .background(palette.primary.copy(alpha = PreviewPrimaryLineAlpha)),
            )
        }
        Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            Row(
                modifier = Modifier
                    .width(PreviewPillWidth)
                    .height(PreviewPillHeight)
                    .clip(CircleShape)
                    .background(lg.glassBg)
                    .border(PreviewHairline, lg.glassBorder, CircleShape),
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
