package com.mine.mio.feature.creation.component

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.icon.LocalMioIconPack
import com.mine.mio.core.designsystem.icon.MioIconKey
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.mio.core.designsystem.theme.style.SurfaceSlot
import com.mine.mio.core.designsystem.theme.style.mioShapes
import com.mine.mio.core.designsystem.theme.style.surface
import com.mine.mio.core.designsystem.theme.styleColors
import com.mine.mio.core.designsystem.theme.textColors
import com.mine.mio.feature.creation.R

private val modeTrackPad = 3.dp
private val modeOptionGap = 2.dp
private val modeOptionPadH = 12.dp
private val modeOptionPadV = 5.dp
private val sourceDotSize = 8.dp
private val sourceChevronSize = 15.dp
private val sourcePillPadH = 12.dp
private val sourcePillPadV = 6.dp
private val sourcePillGap = 8.dp

// 与主聊天页同源：统一走 SurfaceEngine 的 Composer 槽位（混色底 + 磨砂颗粒 + 1dp glassBorderColor 发丝描边）。
@Composable
internal fun CreationSurfaceCard(
    shape: Shape,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val style = LocalSurfaceEngine.current.surface(SurfaceSlot.Composer, null)
    Box(
        modifier = modifier
            .surface(style, shape)
            .clip(shape),
    ) {
        CompositionLocalProvider(LocalContentColor provides MaterialTheme.styleColors.colorScheme.onSurface) {
            content()
        }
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

@Composable
internal fun MediaKindRow(
    video: Boolean,
    onVideoChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val trackStyle = LocalSurfaceEngine.current.surface(SurfaceSlot.BottomBar, null)
    val pillShape = MaterialTheme.mioShapes.pill
    Box(
        modifier = modifier
            .surface(trackStyle, pillShape)
            .clip(pillShape),
    ) {
        Row(
            modifier = Modifier.padding(modeTrackPad),
            horizontalArrangement = Arrangement.spacedBy(modeOptionGap),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            MediaKindOption(
                label = stringResource(R.string.creation_tab_image),
                selected = !video,
                onClick = { onVideoChange(false) },
            )
            MediaKindOption(
                label = stringResource(R.string.creation_tab_video),
                selected = video,
                onClick = { onVideoChange(true) },
            )
        }
    }
}

@Composable
private fun MediaKindOption(label: String, selected: Boolean, onClick: () -> Unit) {
    val pillShape = MaterialTheme.mioShapes.pill
    val selectedSurface = if (selected) LocalSurfaceEngine.current.surface(SurfaceSlot.ControlRaised, null) else null
    val fg = if (selected) MaterialTheme.styleColors.colorScheme.onSurface else MaterialTheme.textColors.secondary
    CompositionLocalProvider(LocalContentColor provides fg) {
        Box(
            modifier = Modifier
                .then(if (selectedSurface != null) Modifier.surface(selectedSurface, pillShape) else Modifier)
                .clip(pillShape)
                .semantics { this.selected = selected }
                .clickable(role = Role.Tab, onClick = onClick)
                .padding(horizontal = modeOptionPadH, vertical = modeOptionPadV),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            )
        }
    }
}

@Composable
internal fun SourceSelectorPill(label: String, isReady: Boolean, isMissing: Boolean, onClick: () -> Unit) {
    val dotColor = when {
        isMissing -> MaterialTheme.styleColors.colorScheme.error
        isReady -> MaterialTheme.styleColors.colorScheme.primary
        else -> MaterialTheme.styleColors.colorScheme.outline
    }
    val textColor = if (isReady) MaterialTheme.textColors.primary else MaterialTheme.textColors.secondary
    val pillShape = MaterialTheme.mioShapes.pill
    val pillStyle = LocalSurfaceEngine.current.surface(SurfaceSlot.ControlInset, null)
    CompositionLocalProvider(LocalContentColor provides textColor) {
        Row(
            modifier = Modifier
                .surface(pillStyle, pillShape)
                .clip(pillShape)
                .clickable(role = Role.Button, onClick = onClick)
                .padding(horizontal = sourcePillPadH, vertical = sourcePillPadV),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(sourcePillGap),
        ) {
            Box(modifier = Modifier.size(sourceDotSize).drawBehind { drawCircle(dotColor) })
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false),
            )
            Icon(
                imageVector = LocalMioIconPack.current.resolve(MioIconKey.ChevronRight),
                contentDescription = null,
                modifier = Modifier.size(sourceChevronSize),
            )
        }
    }
}
