package com.mine.mio.feature.chat.message.parts

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.icon.LocalMioIconPack
import com.mine.mio.core.designsystem.icon.MioIconKey
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.style.LocalMioStyleKit
import com.mine.mio.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.mio.core.designsystem.theme.style.SurfaceSlot
import com.mine.mio.core.designsystem.theme.style.surface
import com.mine.mio.core.designsystem.theme.styleColors
import com.mine.mio.core.designsystem.theme.textColors
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.feature.chat.R

private val CardIconSize = 20.dp
private val ChevronSize = 18.dp
private val SubtitleGap = 2.dp

// MCP Apps 聊天气泡入口卡：固定紧凑高度、零内嵌 WebView（滚动零抖动）；点击进入全屏沙箱交互容器。
@Composable
internal fun McpAppCard(
    part: ChatMessagePart.McpApp,
    modifier: Modifier = Modifier,
) {
    var expanded by rememberSaveable(part.serverId, part.resourceUri, part.toolName) { mutableStateOf(false) }

    McpAppEntryRow(
        title = part.title.ifBlank { part.toolName },
        subtitle = part.toolName,
        onClick = { expanded = true },
        modifier = modifier,
    )

    if (expanded) {
        McpAppFullscreenDialog(
            part = part,
            onDismiss = { expanded = false },
        )
    }
}

@Composable
private fun McpAppEntryRow(
    title: String,
    subtitle: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val shapes = LocalMioStyleKit.current.shapes
    val cardShape = shapes.shapeFor(shapes.mediumCorner)
    val iconPack = LocalMioIconPack.current
    Box(
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = Dimens.spacingXs)
            .surface(LocalSurfaceEngine.current.surface(SurfaceSlot.Card), cardShape),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(cardShape)
                .clickable(role = Role.Button, onClick = onClick)
                .padding(horizontal = Dimens.spacingM, vertical = Dimens.spacingS),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Dimens.spacingS),
        ) {
            Icon(
                imageVector = iconPack.resolve(MioIconKey.SettingsMcp),
                contentDescription = null,
                tint = MaterialTheme.styleColors.colorScheme.primary,
                modifier = Modifier.size(CardIconSize),
            )
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(SubtitleGap),
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.textColors.secondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Text(
                text = stringResource(R.string.chat_mcp_app_open),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.styleColors.colorScheme.primary,
            )
            Icon(
                imageVector = iconPack.resolve(MioIconKey.ChevronRight),
                contentDescription = null,
                tint = MaterialTheme.styleColors.colorScheme.outline,
                modifier = Modifier.size(ChevronSize),
            )
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun McpAppCardPreview() {
    MioTheme {
        McpAppEntryRow(
            title = "Excalidraw 画板",
            subtitle = "create_view",
            onClick = {},
        )
    }
}
