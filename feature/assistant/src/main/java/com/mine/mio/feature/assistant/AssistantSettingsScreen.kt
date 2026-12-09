package com.mine.mio.feature.assistant

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.mio.core.designsystem.component.EntityIcon
import com.mine.mio.core.designsystem.component.SettingsPage
import com.mine.mio.core.designsystem.component.entityAvatarStyle
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.model.Assistant
import com.mine.mio.feature.assistant.component.SettingsAvatarHeader
import com.mine.mio.feature.assistant.component.SettingsAvatarSize
import kotlinx.coroutines.launch
import org.koin.androidx.compose.koinViewModel

// 助手头像设定子页（背景图与渐变已迁移至「偏好设置 → 外观 → 聊天背景」）。
@Composable
fun AssistantSettingsScreen(
    assistantId: String,
    fallback: Assistant? = null,
    viewModel: AssistantEditViewModel = koinViewModel(),
    onBack: () -> Unit = {},
) {
    remember(viewModel, fallback) { fallback?.let(viewModel::seed); true }
    val assistant by viewModel.assistant.collectAsStateWithLifecycle()
    LaunchedEffect(assistantId) { viewModel.load(assistantId) }

    val context = LocalContext.current
    val scope = rememberCoroutineScope()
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
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun AssistantSettingsPreview() {
    MioTheme {
        Box(modifier = Modifier.padding(Dimens.spacingL)) {
            EntityIcon(name = "默", style = entityAvatarStyle(SettingsAvatarSize))
        }
    }
}
