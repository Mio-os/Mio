package com.mine.mio.feature.creation.component

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.icon.AppIcons
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.glassBorderColor
import com.mine.mio.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.mio.core.designsystem.theme.style.SchemeColorSlot
import com.mine.mio.core.designsystem.theme.style.SurfaceSlot
import com.mine.mio.core.designsystem.theme.style.solidColor
import com.mine.mio.core.designsystem.theme.style.surface
import com.mine.mio.core.designsystem.theme.textColors
import com.mine.mio.feature.creation.R

private val creationHairlineWidth = 1.dp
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
    Surface(
        modifier = modifier.surface(style, shape),
        shape = shape,
        color = Color.Transparent,
        contentColor = MaterialTheme.colorScheme.onSurface,
        content = content,
    )
}

// 与当前激活材质包的描边强度联动：borderOpacity 归零时无描边，否则按比例缩放发丝描边。
@Composable
internal fun creationHairlineBorder(): BorderStroke? {
    val borderOpacity = LocalSurfaceEngine.current.activePack.borderOpacity
    if (borderOpacity <= 0.01f) return null
    val base = glassBorderColor()
    return BorderStroke(creationHairlineWidth, base.copy(alpha = base.alpha * borderOpacity))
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
    Surface(
        modifier = modifier.surface(trackStyle, CircleShape),
        shape = CircleShape,
        color = Color.Transparent,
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
    val bg = if (selected) solidColor(SchemeColorSlot.PrimaryContainer) else Color.Transparent
    val fg = if (selected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.textColors.secondary
    val borderMod = if (selected) {
        creationHairlineBorder()?.let { Modifier.border(it, CircleShape) } ?: Modifier
    } else Modifier
    CompositionLocalProvider(LocalContentColor provides fg) {
        Box(
            modifier = Modifier
                .defaultMinSize(minWidth = Dimens.touchTargetMin, minHeight = Dimens.touchTargetMin)
                .clip(CircleShape)
                .background(bg)
                .then(borderMod)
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
        isMissing -> MaterialTheme.colorScheme.error
        isReady -> MaterialTheme.colorScheme.primary
        else -> MaterialTheme.colorScheme.outline
    }
    val textColor = if (isReady) MaterialTheme.textColors.primary else MaterialTheme.textColors.secondary
    val pillStyle = LocalSurfaceEngine.current.surface(SurfaceSlot.ControlInset)
    CompositionLocalProvider(LocalContentColor provides textColor) {
        Box(
            modifier = Modifier
                .heightIn(min = Dimens.touchTargetMin)
                .surface(pillStyle, CircleShape),
            contentAlignment = Alignment.CenterStart,
            propagateMinConstraints = true,
        ) {
            Row(
                modifier = Modifier
                    .clip(CircleShape)
                    .clickable(role = Role.Button, onClick = onClick)
                    .padding(horizontal = sourcePillPadH, vertical = sourcePillPadV),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(sourcePillGap),
            ) {
                Box(modifier = Modifier.size(sourceDotSize).clip(CircleShape).background(dotColor))
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                Icon(AppIcons.Chevron_Right, contentDescription = null, modifier = Modifier.size(sourceChevronSize))
            }
        }
    }
}
