package com.mine.minechat.feature.creation.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import com.mine.minechat.core.designsystem.component.SegmentTabRow
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.textColors
import com.mine.minechat.feature.creation.R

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
        // 统一派发公共 SegmentTabRow：自动获得横拖切换、elastic 拉伸与全局玻璃态三层透镜
        SegmentTabRow(
            tabs = listOf(
                stringResource(R.string.creation_tab_image),
                stringResource(R.string.creation_tab_video),
            ),
            selected = if (video) 1 else 0,
            onSelect = { onVideoChange(it == 1) },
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
