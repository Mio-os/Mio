package com.mine.mio.feature.chat.background

import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.style.LocalMioStyleKit
import com.mine.mio.core.designsystem.theme.style.dataTrackSurface
import com.mine.mio.core.designsystem.theme.style.mioShapes
import com.mine.mio.core.designsystem.theme.style.surface
import com.mine.mio.core.designsystem.theme.styleColors

private val rowCorner = 10.dp
private val rowPadding = 12.dp
private val rowVerticalPadding = 10.dp
private val runningDotSize = 8.dp

// 后台中心会话与任务入口，共用子代理的单行排版。
@Composable
internal fun BackgroundWorkRow(
    title: String,
    onClick: () -> Unit,
    running: Boolean = false,
    status: String? = null,
    onLongClick: (() -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null,
) {
    Row(
        modifier = Modifier.fillMaxWidth()
            .clip(LocalMioStyleKit.current.shapes.shapeFor(rowCorner))
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
            .padding(horizontal = rowPadding, vertical = if (trailing == null) rowVerticalPadding else 0.dp),
        horizontalArrangement = Arrangement.spacedBy(rowPadding),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(title, style = MaterialTheme.typography.bodyLarge, maxLines = 1,
            overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        if (status != null) {
            Text(status, style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.styleColors.colorScheme.onSurfaceVariant, maxLines = 1)
        }
        if (running) {
            Box(
                Modifier
                    .size(runningDotSize)
                    .surface(dataTrackSurface(MaterialTheme.styleColors.colorScheme.primary), MaterialTheme.mioShapes.pill),
            )
        }
        trailing?.invoke()
    }
}

@Preview
@Composable
private fun BackgroundWorkRowPreview() {
    MioTheme { BackgroundWorkRow("分析", onClick = {}, running = true, status = "1/2") }
}
