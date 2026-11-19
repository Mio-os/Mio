package com.mine.minechat.feature.creation.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.style.SchemeColorSlot
import com.mine.minechat.core.designsystem.theme.style.solidStyle
import com.mine.minechat.core.designsystem.theme.style.surface
import com.mine.minechat.core.designsystem.theme.textColors
import com.mine.minechat.feature.creation.R

private val modeTrackPadding = 3.dp
private val modeChipPadH = 16.dp
private val modeChipPadV = 6.dp

@Composable
internal fun CreationHeaderRow(video: Boolean, onVideoChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = stringResource(if (video) R.string.creation_question_video else R.string.creation_question),
            style = MaterialTheme.typography.headlineMedium,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.textColors.primary,
            modifier = Modifier.weight(1f),
        )
        CreationModeSwitch(video = video, onVideoChange = onVideoChange)
    }
}

@Composable
private fun CreationModeSwitch(video: Boolean, onVideoChange: (Boolean) -> Unit) {
    Surface(
        modifier = Modifier.surface(solidStyle(SchemeColorSlot.SurfaceBright), CircleShape),
        shape = CircleShape,
        color = Color.Transparent,
    ) {
        Row(modifier = Modifier.padding(modeTrackPadding)) {
            ModeChip(label = stringResource(R.string.creation_tab_image), selected = !video, onClick = { onVideoChange(false) })
            ModeChip(label = stringResource(R.string.creation_tab_video), selected = video, onClick = { onVideoChange(true) })
        }
    }
}

@Composable
private fun ModeChip(label: String, selected: Boolean, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        shape = CircleShape,
        color = if (selected) MaterialTheme.colorScheme.primary else Color.Transparent,
        contentColor = if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.textColors.secondary,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            modifier = Modifier.padding(horizontal = modeChipPadH, vertical = modeChipPadV),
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
