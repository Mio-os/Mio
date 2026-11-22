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
import com.mine.minechat.core.model.Assistant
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
import com.mine.minechat.feature.assistant.component.AssistantPetSpeechSection
import com.mine.minechat.feature.assistant.component.BackgroundGradientGroup
import com.mine.minechat.feature.assistant.component.BackgroundOpacityGroup
import com.mine.minechat.feature.assistant.component.BackgroundPickGroup
import com.mine.minechat.feature.assistant.component.BackgroundPreviewImage
import com.mine.minechat.feature.assistant.component.SettingsAvatarHeader
import com.mine.minechat.feature.assistant.component.SettingsAvatarSize
import com.mine.minechat.feature.assistant.component.SettingsBackgroundDialogs
import kotlinx.coroutines.launch
import org.koin.androidx.compose.koinViewModel

// 助手设定子页：头像 + 渐变背景开关 + 背景图选择与不透明度；即时 upsert。
// fallback = 详情页快照（点击瞬间随路由送入），组合期种进 VM——首帧即终态，load() 到场以库真值接管。
@Composable
fun AssistantSettingsScreen(
    assistantId: String,
    fallback: Assistant? = null,
    viewModel: AssistantEditViewModel = koinViewModel(),
    onBack: () -> Unit = {},
) {
    // 首帧兜底（先于 collect）：快照组合期一次种进 VM
    remember(viewModel, fallback) { fallback?.let(viewModel::seed); true }
    val assistant by viewModel.assistant.collectAsStateWithLifecycle()
    val petSpeech by viewModel.petSpeech.collectAsStateWithLifecycle()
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

            // ── 背景图：独立区块 ──
            BackgroundPickGroup(
                background = a.background,
                onPick = { showBackgroundPicker = true },
                onLongRemove = { showRemoveBackgroundConfirm = true },
            )

            // ── 选图后：全貌预览 + 不透明度气泡 ──
            BackgroundPreviewImage(background = a.background)
            BackgroundOpacityGroup(
                background = a.background,
                opacity = a.backgroundOpacity,
                onOpacityChange = viewModel::onBackgroundOpacityChange,
            )
            AssistantPetSpeechSection(petSpeech, viewModel::bindPetTts, viewModel::setPetAutoSpeak)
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
