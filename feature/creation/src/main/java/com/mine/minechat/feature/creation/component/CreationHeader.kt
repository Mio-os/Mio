package com.mine.minechat.feature.creation.component

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.mine.minechat.core.designsystem.component.LocalNavBarMode
import com.mine.minechat.core.designsystem.component.liquidGlassLensPill
import com.mine.minechat.core.designsystem.component.liquidGlassNavBar
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.textColors
import com.mine.minechat.core.model.NavBarMode
import com.mine.minechat.feature.creation.R
import kotlin.math.roundToInt

private val sliderHeight = 44.dp
private val sliderTrackPadding = 4.dp
private val sliderPillElevation = 2.dp

// 严格遵循 Google M3 官方表面层级：浅色 surfaceBright(#FFFFFF) / 暗色 surfaceContainer(#1D2026)
@Composable
internal fun creationCardColor(): Color =
    if (MaterialTheme.colorScheme.background.luminance() > 0.5f) {
        MaterialTheme.colorScheme.surfaceBright
    } else {
        MaterialTheme.colorScheme.surfaceContainer
    }

@Composable
internal fun CreationHeaderRow(video: Boolean, onVideoChange: (Boolean) -> Unit) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(Dimens.spacingM),
    ) {
        Text(
            text = stringResource(R.string.creation_library),
            style = MaterialTheme.typography.headlineMedium,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.textColors.primary,
        )
        CreationModeSlider(video = video, onVideoChange = onVideoChange)
    }
}

// 全宽中性分段滑块：普通模式对齐设置页 SegmentTabRow；玻璃模式开启液态玻璃高光轨道与折射透镜滑块
@Composable
private fun CreationModeSlider(video: Boolean, onVideoChange: (Boolean) -> Unit) {
    val glassNav = LocalNavBarMode.current == NavBarMode.Glass
    val fraction by animateFloatAsState(
        targetValue = if (video) 1f else 0f,
        animationSpec = spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = Spring.StiffnessMediumLow),
        label = "creationModeSlide",
    )
    val trackMod = if (glassNav) {
        Modifier.liquidGlassNavBar()
    } else {
        Modifier.clip(CircleShape).background(MaterialTheme.colorScheme.surfaceContainerHigh)
    }
    BoxWithConstraints(
        modifier = Modifier
            .fillMaxWidth()
            .height(sliderHeight)
            .then(trackMod)
            .padding(sliderTrackPadding),
    ) {
        val halfWidth = maxWidth / 2
        if (glassNav) {
            Box(
                modifier = Modifier
                    .width(halfWidth)
                    .fillMaxHeight()
                    .offset { IntOffset((halfWidth.toPx() * fraction).roundToInt(), 0) }
                    .liquidGlassLensPill(),
            )
        } else {
            Surface(
                modifier = Modifier
                    .width(halfWidth)
                    .fillMaxHeight()
                    .offset { IntOffset((halfWidth.toPx() * fraction).roundToInt(), 0) },
                shape = CircleShape,
                color = MaterialTheme.colorScheme.surfaceBright,
                shadowElevation = sliderPillElevation,
            ) {}
        }
        Row(modifier = Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
            SliderTab(
                label = stringResource(R.string.creation_tab_image),
                selected = !video,
                onClick = { onVideoChange(false) },
                modifier = Modifier.weight(1f),
            )
            SliderTab(
                label = stringResource(R.string.creation_tab_video),
                selected = video,
                onClick = { onVideoChange(true) },
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun SliderTab(label: String, selected: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .fillMaxHeight()
            .clip(CircleShape)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelLarge,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            color = if (selected) MaterialTheme.textColors.primary else MaterialTheme.textColors.secondary,
        )
    }
}

@Composable
internal fun RecentWorksHeader(count: Int) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(top = Dimens.spacingXs),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = stringResource(R.string.creation_recent),
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.textColors.primary,
        )
        if (count > 0) {
            Text(
                text = stringResource(R.string.creation_count, count),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.textColors.secondary,
            )
        }
    }
}
