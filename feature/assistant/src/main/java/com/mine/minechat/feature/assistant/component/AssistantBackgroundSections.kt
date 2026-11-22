package com.mine.minechat.feature.assistant.component

import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.rememberSliderState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.mine.minechat.core.designsystem.component.BindingBubble
import com.mine.minechat.core.designsystem.component.CardGroup
import com.mine.minechat.core.designsystem.component.ConfirmDeleteDialog
import com.mine.minechat.core.designsystem.component.EntityIcon
import com.mine.minechat.core.designsystem.component.HollowThumbSlider
import com.mine.minechat.core.designsystem.component.entityAvatarStyle
import com.mine.minechat.core.designsystem.component.sharedElementTransition
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.textColors
import com.mine.minechat.feature.assistant.BackgroundPickerDialog
import com.mine.minechat.feature.assistant.R
import com.mine.minechat.feature.assistant.navigation.assistantAvatarSharedKey
import kotlin.math.roundToInt

// 助手设定页私有尺寸（该页 Preview 仍引用，故 internal）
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
            // 头像三页飞行（详情页 → 本页）：shared 在 clickable 之前；关闭点击涟漪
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

// 渐变背景开关气泡组。
@Composable
internal fun BackgroundGradientGroup(checked: Boolean, onToggle: (Boolean) -> Unit) {
    CardGroup(title = { Text(stringResource(R.string.assistant_background_section)) }) {
        item(
            headlineContent = { Text(stringResource(R.string.assistant_background_gradient)) },
            supportingContent = { Text(stringResource(R.string.assistant_background_gradient_desc)) },
            trailingContent = {
                Switch(checked = checked, onCheckedChange = onToggle)
            },
        )
    }
}

// 背景图独立区块：点击弹选择弹窗、长按弹移除确认。
@Composable
internal fun BackgroundPickGroup(
    background: String,
    onPick: () -> Unit,
    onLongRemove: () -> Unit,
) {
    BindingBubble(
        title = stringResource(R.string.assistant_background_pick),
        description = stringResource(R.string.assistant_background_pick_desc),
        boundName = background.fileNameOrNull(),
        noneText = stringResource(R.string.assistant_background_none),
        onClick = onPick,
        // 长按移除：仅已设背景时挂动作
        onLongClick = if (background.isNotBlank()) onLongRemove else null,
    )
}

// 选图后：图片全貌预览；背景为空不渲染。
@Composable
internal fun BackgroundPreviewImage(background: String) {
    if (background.isNotBlank()) {
        AsyncImage(
            model = background,
            contentDescription = null,
            contentScale = ContentScale.FillWidth,
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(Dimens.cardGroupCorner)),
        )
    }
}

// 选图后：不透明度气泡（背景为空不渲染）；滑条有状态、外部变化经 LaunchedEffect 同步回。
@Composable
internal fun BackgroundOpacityGroup(
    background: String,
    opacity: Float,
    onOpacityChange: (Float) -> Unit,
) {
    if (background.isNotBlank()) {
        CardGroup {
            item(
                headlineContent = { Text(stringResource(R.string.assistant_background_opacity)) },
                supportingContent = { Text("${(opacity * 100).roundToInt()}%") },
                trailingContent = {
                    // 滑条持拖动位、经 onValueChange 回写 VM；外部变化再同步回 state
                    val sliderState =
                        rememberSliderState(value = opacity, trackRange = 0f..1f)
                    LaunchedEffect(opacity) {
                        if (sliderState.value != opacity) {
                            sliderState.value = opacity
                        }
                    }
                    HollowThumbSlider(
                        state = sliderState,
                        onValueChange = onOpacityChange,
                        modifier = Modifier.width(140.dp),
                    )
                },
            )
        }
    }
}

// 背景两弹窗合集：「照片/链接」选择弹窗 + 长按移除确认。
@Composable
internal fun SettingsBackgroundDialogs(
    showPicker: Boolean,
    showRemoveConfirm: Boolean,
    onBackgroundChange: (String) -> Unit,
    onDismissPicker: () -> Unit,
    onDismissRemove: () -> Unit,
) {
    if (showPicker) {
        BackgroundPickerDialog(
            onBackgroundChange = onBackgroundChange,
            onDismiss = onDismissPicker,
        )
    }

    if (showRemoveConfirm) {
        ConfirmDeleteDialog(
            title = stringResource(R.string.assistant_background_remove),
            message = stringResource(R.string.assistant_background_remove_confirm),
            onDismiss = onDismissRemove,
            onConfirm = {
                onBackgroundChange("")
                onDismissRemove()
            },
        )
    }
}

// 背景图引用 → 文件名（空串 = null）；取末段路径名，无 '/' 则原样。
private fun String.fileNameOrNull(): String? =
    if (isBlank()) null else substringAfterLast('/').ifBlank { this }
