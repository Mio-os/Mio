package com.mine.minechat.feature.assistant.component

import androidx.compose.foundation.clickable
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.mine.minechat.core.designsystem.component.AvatarCircle
import com.mine.minechat.core.designsystem.component.CardGroup
import com.mine.minechat.core.designsystem.component.ConfirmDeleteDialog
import com.mine.minechat.core.designsystem.component.HollowThumbSlider
import com.mine.minechat.core.designsystem.component.sharedElementTransition
import com.mine.minechat.core.designsystem.component.WideCapsule
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.feature.assistant.BackgroundPickerDialog
import com.mine.minechat.feature.assistant.R
import com.mine.minechat.feature.assistant.navigation.assistantAvatarSharedKey
import kotlin.math.roundToInt

// 助手设定页私有尺寸（原 AssistantSettingsScreen.kt 私有 val，随分区件迁来；该页 Preview 仍引用，故 internal）
internal val SettingsAvatarSize = 96.dp

/**
 * 头像头部（2026-09-26 ④ B批拆包自 AssistantSettingsScreen 主件）：点击相册换真实图片；
 * 相册 launcher 留在主件，本件只收 [onPickImage] 回调；无状态。
 */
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
        AvatarCircle(
            text = name.trim().take(1).ifBlank { "A" },
            image = avatar.takeIf { it.isNotBlank() },
            size = SettingsAvatarSize,
            // 头像三页飞行（详情页 → 本页）：shared 在 clickable 之前，飞行边界 = 整圆
            modifier = Modifier
                .sharedElementTransition(assistantAvatarSharedKey(avatarId))
                .clickable { onPickImage() },
        )
        Text(
            text = stringResource(R.string.assistant_avatar_hint),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(top = Dimens.spacingS),
        )
    }
}

/** 渐变背景开关气泡组（2026-09-26 ④ B批拆包自 AssistantSettingsScreen 主件）。 */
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

/**
 * 背景图独立区块（对齐「模型设置·聊天模型」的标题 + 宽胶囊形式）：点击弹居中「照片/链接」
 * 选择弹窗、长按弹移除确认（仅已设背景时挂动作，2026-09-18 拍板）。
 */
@Composable
internal fun BackgroundPickGroup(
    background: String,
    onPick: () -> Unit,
    onLongRemove: () -> Unit,
) {
    CardGroup(title = { Text(stringResource(R.string.assistant_background_pick)) }) {
        item(
            onClick = onPick,
            // 长按移除（仅已设背景时挂动作）：弹公共 ConfirmDeleteDialog，确认即清空（2026-09-18 拍板）
            onLongClick = if (background.isNotBlank()) {
                { onLongRemove() }
            } else {
                null
            },
            headlineContent = { Text(stringResource(R.string.assistant_background_pick)) },
            supportingContent = {
                WideCapsule(
                    text = background.fileNameOrNull(),
                    noneText = stringResource(R.string.assistant_background_none),
                )
            },
        )
    }
}

/** 选图后：图片全貌预览（宽与胶囊等宽、高自适应）；背景为空不渲染。 */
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

/**
 * 选图后：不透明度气泡（背景为空不渲染）。
 * alpha28 有状态滑条 + designsystem HollowThumbSlider 空心环换皮（全项目滑条滑块统一）：
 * rememberSliderState 持拖动位、经回调回写 VM；VM 侧外部变化（如切换助手重载）再同步回 state，单向数据流不变。
 */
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
                    // alpha28 有状态滑条 + designsystem HollowThumbSlider 空心环换皮（全项目滑条滑块统一）：
                    // rememberSliderState 持拖动位、经 onValueChange 回写 VM；
                    // VM 侧外部变化（如切换助手重载）再同步回 state，单向数据流不变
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

/**
 * 背景两弹窗合集（2026-09-26 ④ B批拆包自 AssistantSettingsScreen 主件）：
 * 「照片/链接」选择弹窗 + 长按移除确认（确认即清空背景并关闭，顺序与拆前一致）。
 */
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

/** 背景图引用 → 文件名（空串 = null）；取末段路径名，无 '/' 则原样。（原 AssistantSettingsScreen.kt 私有件，随分区件迁来） */
private fun String.fileNameOrNull(): String? =
    if (isBlank()) null else substringAfterLast('/').ifBlank { this }
