package com.mine.minechat.feature.assistant

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.minechat.core.designsystem.component.EntityIcon
import com.mine.minechat.core.designsystem.component.SettingsPage
import com.mine.minechat.core.designsystem.component.entityAvatarStyle
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.feature.assistant.component.BackgroundGradientGroup
import com.mine.minechat.feature.assistant.component.BackgroundOpacityGroup
import com.mine.minechat.feature.assistant.component.BackgroundPickGroup
import com.mine.minechat.feature.assistant.component.BackgroundPreviewImage
import com.mine.minechat.feature.assistant.component.SettingsAvatarHeader
import com.mine.minechat.feature.assistant.component.SettingsAvatarSize
import com.mine.minechat.feature.assistant.component.SettingsBackgroundDialogs
import kotlinx.coroutines.launch
import org.koin.androidx.compose.koinViewModel

/**
 * 助手设定子页：顶部头像（点击相册换真实图片）+ 渐变背景开关 + 背景图（独立区块·宽胶囊，
 * 点击弹居中「照片/链接」选择弹窗、长按弹移除确认·拍板）+ 选图后的全貌预览与不透明度。
 * 即时 upsert，无保存按钮。
 * ④ B批拆包：主件只留收集/加载 + 相册 launcher + 两个弹窗态（有效 120 → ~42）；
 * 分区/弹窗全迁 component/AssistantBackgroundSections.kt（Screen 200 行门：文件有效 217 → ~80）；
 * WideCapsule 按两次法则（Tavern 绑定页共用）整件迁 component/WideCapsule.kt。
 */
@Composable
fun AssistantSettingsScreen(
    assistantId: String,
    viewModel: AssistantEditViewModel = koinViewModel(),
    onBack: () -> Unit = {},
) {
    val assistant by viewModel.assistant.collectAsStateWithLifecycle()
    LaunchedEffect(assistantId) { viewModel.load(assistantId) }

    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var showBackgroundPicker by remember { mutableStateOf(false) }
    var showRemoveBackgroundConfirm by remember { mutableStateOf(false) }
    val galleryLauncher = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) {
            scope.launch {
                copyImageToInternal(context, uri, "avatars", "av_")?.let(viewModel::onAvatarChange)
            }
        }
    }

    val a = assistant
    SettingsPage(title = stringResource(R.string.assistant_settings), onBack = onBack) {
        if (a != null) {
            SettingsAvatarHeader(
                name = a.name, avatar = a.avatar, avatarId = a.id,
                onPickImage = { galleryLauncher.launch("image/*") },
            )

            // ── 渐变背景 ──
            BackgroundGradientGroup(checked = a.useGradientBackground, onToggle = viewModel::onGradientBackgroundToggle)

            // ── 背景图：独立区块（对齐「模型设置·聊天模型」的标题 + 宽胶囊形式） ──
            BackgroundPickGroup(
                background = a.background,
                onPick = { showBackgroundPicker = true },
                onLongRemove = { showRemoveBackgroundConfirm = true },
            )

            // ── 选图后：图片全貌预览（宽与胶囊等宽、高自适应）+ 不透明度气泡 ──
            BackgroundPreviewImage(background = a.background)
            BackgroundOpacityGroup(
                background = a.background,
                opacity = a.backgroundOpacity,
                onOpacityChange = viewModel::onBackgroundOpacityChange,
            )
        }
    }

    SettingsBackgroundDialogs(
        showPicker = showBackgroundPicker, showRemoveConfirm = showRemoveBackgroundConfirm,
        onBackgroundChange = viewModel::onBackgroundChange,
        onDismissPicker = { showBackgroundPicker = false },
        onDismissRemove = { showRemoveBackgroundConfirm = false },
    )
}

@Preview(showBackground = true)
@Composable
private fun AssistantSettingsPreview() {
    MineChatTheme {
        Box(modifier = Modifier.padding(Dimens.spacingL)) {
            EntityIcon(name = "默", style = entityAvatarStyle(SettingsAvatarSize))
        }
    }
}
