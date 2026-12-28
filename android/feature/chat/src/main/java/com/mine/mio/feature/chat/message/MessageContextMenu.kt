package com.mine.mio.feature.chat.message

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.foundation.layout.size
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.PopupProperties
import com.mine.mio.core.designsystem.component.AppPopover
import com.mine.mio.core.designsystem.icon.LocalMioIconPack
import com.mine.mio.core.designsystem.icon.MioIconKey
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.mio.core.designsystem.theme.style.SurfaceSlot
import com.mine.mio.core.designsystem.theme.style.surface
import com.mine.mio.core.designsystem.theme.textColors
import com.mine.mio.feature.chat.R
import com.mine.mio.core.audio.TtsPlaybackPhase
import dev.chrisbanes.haze.HazeState

private val MenuIconSize = 20.dp
private val MenuAnchorSize = 0.dp

@Composable
internal fun MessageContextMenu(
    anchor: IntOffset,
    hazeState: HazeState?,
    ttsPhase: TtsPlaybackPhase?,
    onDismiss: () -> Unit,
    onCopy: (() -> Unit)?,
    onRetry: (() -> Unit)?,
    onListen: (() -> Unit)?,
    onSelect: (() -> Unit)?,
    onEdit: (() -> Unit)?,
    onDelete: (() -> Unit)?,
) {
    val style = LocalSurfaceEngine.current.surface(SurfaceSlot.Composer, hazeState)
    AppPopover(expanded = true, onDismiss = onDismiss, modifier = Modifier.absoluteOffset { anchor }) {
        Box(Modifier.size(MenuAnchorSize))
        DropdownMenu(
            expanded = true,
            onDismissRequest = onDismiss,
            containerColor = Color.Transparent,
            tonalElevation = 0.dp,
            shadowElevation = 0.dp,
            properties = PopupProperties(focusable = false, dismissOnClickOutside = false, dismissOnBackPress = false),
        ) {
            val menuShape = MaterialTheme.shapes.large
        val iconPack = LocalMioIconPack.current
        Column(
            Modifier
                .surface(style, menuShape, hazeState)
                .clip(menuShape),
        ) {
                onCopy?.let { MenuAction(iconPack.resolve(MioIconKey.Copy), com.mine.mio.core.contentui.R.string.chat_copy, onClick = { onDismiss(); it() }) }
                onRetry?.let { MenuAction(iconPack.resolve(MioIconKey.Retry), R.string.chat_message_retry) { onDismiss(); it() } }
                if (ttsPhase != null && onListen != null) VoiceMenuAction(ttsPhase) { onDismiss(); onListen() }
                onSelect?.let { MenuAction(iconPack.resolve(MioIconKey.ChatText), R.string.chat_message_select_text, onClick = it) }
                onEdit?.let { MenuAction(iconPack.resolve(MioIconKey.Edit), R.string.chat_edit) { onDismiss(); it() } }
                onDelete?.let {
                    MenuAction(iconPack.resolve(MioIconKey.Delete), R.string.chat_delete, destructive = true) { onDismiss(); it() }
                }
            }
        }
    }
}

@Composable
private fun VoiceMenuAction(phase: TtsPlaybackPhase, onClick: () -> Unit) {
    val iconPack = LocalMioIconPack.current
    val icon = iconPack.resolve(if (phase == TtsPlaybackPhase.Playing) MioIconKey.Stop else MioIconKey.SettingsVoice)
    val label = when (phase) {
        TtsPlaybackPhase.Idle -> R.string.chat_message_voice
        TtsPlaybackPhase.Loading -> R.string.chat_listen_loading
        TtsPlaybackPhase.Playing -> R.string.chat_listen_stop
    }
    MenuAction(icon, label, enabled = phase != TtsPlaybackPhase.Loading, onClick = onClick)
}

@Composable
private fun MenuAction(
    icon: ImageVector,
    label: Int,
    enabled: Boolean = true,
    destructive: Boolean = false,
    onClick: () -> Unit,
) {
    DropdownMenuItem(
        text = { Text(stringResource(label), color = if (destructive) MaterialTheme.textColors.danger else Color.Unspecified) },
        leadingIcon = {
            Icon(
                icon,
                contentDescription = null,
                modifier = Modifier.size(MenuIconSize),
                tint = if (destructive) MaterialTheme.colorScheme.error else LocalContentColor.current,
            )
        },
        enabled = enabled,
        onClick = onClick,
    )
}

@Preview(showBackground = true)
@Composable
private fun MessageContextMenuPreview() {
    MioTheme {
        MessageContextMenu(IntOffset.Zero, null, TtsPlaybackPhase.Idle, {}, {}, {}, {}, {}, {}, {})
    }
}
