package com.mine.minechat.feature.pets.component

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.mine.minechat.core.designsystem.icon.AppIcons
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.feature.pets.overlay.PetShortcut

@Composable
internal fun PetShortcutButton(item: PetShortcut, onClick: () -> Unit) {
    val (label, icon) = when (item) {
        PetShortcut.Input -> "输入" to AppIcons.Chat_Edit
        PetShortcut.Voice -> "语音" to AppIcons.Settings_Voice
        PetShortcut.Tasks -> "任务" to AppIcons.Chat_Task
        PetShortcut.Stop -> "停止桌宠" to AppIcons.Close
    }
    val emphasis = item == PetShortcut.Input
    val scheme = MaterialTheme.colorScheme
    Surface(
        onClick = onClick,
        modifier = Modifier.fillMaxSize(),
        shape = CircleShape,
        color = if (emphasis) scheme.primary else scheme.surfaceContainerHigh,
        contentColor = if (emphasis) scheme.onPrimary else scheme.onSurface,
    ) {
        Row(
            Modifier.padding(horizontal = Dimens.spacingS),
            horizontalArrangement = Arrangement.spacedBy(Dimens.spacingXs, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(icon, null, Modifier.size(ShortcutIconSize))
            Text(label, style = MaterialTheme.typography.labelLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
internal fun PetStatusDot(status: String?) {
    if (status == null) return
    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surfaceContainerHigh, CircleShape)
        .padding(Dimens.spacingXs / 2f)
        .background(MaterialTheme.colorScheme.primary, CircleShape)
        .semantics { contentDescription = status })
}

private val ShortcutIconSize = 18.dp

@Preview
@Composable
private fun PetShortcutPreview() {
    MineChatTheme { Box(Modifier.size(112.dp, 48.dp)) { PetShortcutButton(PetShortcut.Input) {} } }
}
