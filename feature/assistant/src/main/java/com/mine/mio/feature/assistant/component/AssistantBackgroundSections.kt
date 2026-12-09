package com.mine.mio.feature.assistant.component

import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.component.EntityIcon
import com.mine.mio.core.designsystem.component.entityAvatarStyle
import com.mine.mio.core.designsystem.component.sharedElementTransition
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.textColors
import com.mine.mio.feature.assistant.R
import com.mine.mio.feature.assistant.navigation.assistantAvatarSharedKey

// 助手头像设定头部私有尺寸
internal val SettingsAvatarSize = 96.dp

// 头像头部：点击相册换真实图片；相册 launcher 留在主件，本件无状态。
@Composable
internal fun SettingsAvatarHeader(
    name: String,
    avatar: String,
    avatarId: String,
    onPickImage: () -> Unit,
) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        EntityIcon(
            name = name.trim().take(1).ifBlank { "A" },
            image = avatar.takeIf { it.isNotBlank() },
            style = entityAvatarStyle(SettingsAvatarSize),
            modifier = Modifier
                .sharedElementTransition(assistantAvatarSharedKey(avatarId))
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = onPickImage,
                ),
        )
        Text(
            text = stringResource(R.string.assistant_avatar_hint),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.textColors.secondary,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(top = Dimens.spacingS),
        )
    }
}
