package com.mine.mio.core.designsystem.theme.style.packs.neumorphism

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
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.theme.Dimens

private val PreviewHeight = 104.dp
private val PreviewFrameCorner = 12.dp
private val PreviewCardCorner = 8.dp
private val PreviewBorderWidth = 1.dp
private val PreviewTopBarHeight = 20.dp
private val PreviewSheetHeight = 38.dp
private val PreviewBottomBarHeight = 16.dp
private val PreviewLineHeight = 5.dp
private val PreviewTitleWidth = 36.dp
private val PreviewDotSize = 5.dp
private val PreviewEtchHalf = 1.dp
private const val PreviewTitleAlpha = 0.48f
private const val PreviewPrimaryLineAlpha = 0.42f
private const val PreviewSecondaryLineAlpha = 0.40f

/** 纯新拟态自持缩略骨架预览卡（同色哑光母板、LED 指示点与 2dp 双线蚀刻槽）。 */
@Composable
fun NeumorphismPreviewCard(
    palette: ColorScheme,
    isDark: Boolean,
) {
    val mono = remember(palette.surfaceContainerHigh, palette.surfaceContainer, isDark) {
        deriveMonolithColors(palette.surfaceContainerHigh, palette.surfaceContainer, isDark)
    }
    val frameShape = RoundedCornerShape(PreviewFrameCorner)
    val cardShape = RoundedCornerShape(PreviewCardCorner)

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .height(PreviewHeight)
            .clip(frameShape)
            .background(mono.base)
            .border(PreviewBorderWidth, mono.etchDark, frameShape)
            .padding(Dimens.spacingS),
        verticalArrangement = Arrangement.SpaceBetween,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(PreviewTopBarHeight)
                .clip(cardShape)
                .background(mono.base)
                .border(PreviewBorderWidth, mono.rimDark, cardShape)
                .padding(horizontal = Dimens.spacingS),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Dimens.spacingXs),
        ) {
            Box(
                modifier = Modifier
                    .size(PreviewDotSize)
                    .clip(CircleShape)
                    .background(palette.primary),
            )
            Box(
                modifier = Modifier
                    .width(PreviewTitleWidth)
                    .height(PreviewLineHeight)
                    .clip(CircleShape)
                    .background(palette.onSurface.copy(alpha = PreviewTitleAlpha)),
            )
        }
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .height(PreviewSheetHeight)
                .clip(cardShape)
                .background(mono.base)
                .border(PreviewBorderWidth, mono.rimLight, cardShape)
                .padding(horizontal = Dimens.spacingS),
            verticalArrangement = Arrangement.SpaceEvenly,
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth(0.72f)
                    .height(PreviewLineHeight)
                    .clip(CircleShape)
                    .background(palette.onSurface.copy(alpha = PreviewPrimaryLineAlpha)),
            )
            Column(modifier = Modifier.fillMaxWidth()) {
                Box(modifier = Modifier.fillMaxWidth().height(PreviewEtchHalf).background(mono.etchDark))
                Box(modifier = Modifier.fillMaxWidth().height(PreviewEtchHalf).background(mono.etchLight))
            }
            Box(
                modifier = Modifier
                    .fillMaxWidth(0.55f)
                    .height(PreviewLineHeight)
                    .clip(CircleShape)
                    .background(palette.onSurfaceVariant.copy(alpha = PreviewSecondaryLineAlpha)),
            )
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(PreviewBottomBarHeight)
                .clip(CircleShape)
                .background(mono.base)
                .border(PreviewBorderWidth, mono.rimDark, CircleShape),
        )
    }
}
