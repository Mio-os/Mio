package com.mine.mio.feature.userprofile

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.mio.core.designsystem.component.AppSnackbarType
import com.mine.mio.core.designsystem.component.EditorTextField
import com.mine.mio.core.designsystem.component.EntityIcon
import com.mine.mio.core.designsystem.component.LocalNavForeground
import com.mine.mio.core.designsystem.component.MioTextButton
import com.mine.mio.core.designsystem.component.entityAvatarStyle
import com.mine.mio.core.designsystem.component.SettingsPage
import com.mine.mio.core.designsystem.component.UserProfileSharedKeys
import com.mine.mio.core.designsystem.component.rememberAppSnackbarState
import com.mine.mio.core.designsystem.component.sharedElementTransition
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.textColors
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.koin.androidx.compose.koinViewModel
import com.mine.mio.core.designsystem.theme.mioSpacing

// 资料页大头像尺寸（私有，仅本页用）
private val profileAvatarSize = 88.dp

// 用户资料页：头像/用户名/用户设定直接编辑，无保存按钮，离开时统一 saveIfDirty 冲刷落库。
// 与 home 设置页签顶部用户头经 UserProfileSharedKeys 配对做共享元素转场。
@Composable
fun UserProfileScreen(
    viewModel: UserProfileViewModel = koinViewModel(),
    onBack: () -> Unit = {},
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val snackbarState = rememberAppSnackbarState()
    var exiting by remember { mutableStateOf(false) }

    LaunchedEffect(viewModel) {
        viewModel.errors.collect { message ->
            snackbarState.show(message, AppSnackbarType.Error)
        }
    }

    // 点头像 → 相册选图 → 复制到私有目录 → 立即落盘
    val galleryLauncher = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) {
            scope.launch {
                val copied = copyImageToProfileInternal(context, uri, "avatars", "user_")
                if (copied != null) {
                    viewModel.onAvatarPicked(copied)
                } else {
                    snackbarState.show("读取头像图片失败", AppSnackbarType.Error)
                }
            }
        }
    }

    // 返回 = 先冲刷草稿，保存成功才出栈；失败停留当前页并在顶栏提供「放弃」出口（exiting 防连点连弹）
    val saveAndBack: () -> Unit = {
        if (!exiting) {
            exiting = true
            scope.launch {
                val ok = try {
                    viewModel.saveIfDirty()
                } catch (e: CancellationException) {
                    exiting = false
                    throw e
                }
                if (ok) {
                    onBack()
                } else {
                    exiting = false
                }
            }
        }
    }
    val discardAndBack: () -> Unit = {
        if (!exiting) {
            exiting = true
            onBack()
        }
    }
    // 栈顶门：push 子页转场期间非栈顶时禁用 BackHandler，避免抢走手势
    BackHandler(enabled = LocalNavForeground.current) { saveAndBack() }

    UserProfileContent(
        uiState = uiState,
        onBack = saveAndBack,
        onDiscard = discardAndBack,
        onNameChange = viewModel::onNameChange,
        onPersonaChange = viewModel::onPersonaChange,
        onAvatarClick = { galleryLauncher.launch("image/*") },
    )
}

@Composable
private fun UserProfileContent(
    uiState: UserProfileUiState,
    onBack: () -> Unit,
    onDiscard: () -> Unit = onBack,
    onNameChange: (String) -> Unit,
    onPersonaChange: (String) -> Unit,
    onAvatarClick: () -> Unit,
) {
    SettingsPage(
        title = stringResource(R.string.user_profile_title),
        onBack = onBack,
        topBarActions = {
            if (uiState.errorMessage != null) {
                MioTextButton(onClick = onDiscard) {
                    Text(stringResource(R.string.user_profile_discard))
                }
            }
        },
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            EntityIcon(
                name = uiState.name.trim().take(1).ifEmpty { "M" },
                image = uiState.avatar.takeIf { it.isNotBlank() },
                style = entityAvatarStyle(profileAvatarSize),
                // 与设置页签用户头小头像同 key 配对飞行
                modifier = Modifier
                    .sharedElementTransition(UserProfileSharedKeys.avatar)
                    .clickable(onClick = onAvatarClick),
            )
            Text(
                text = stringResource(R.string.user_profile_avatar_hint),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.textColors.secondary,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(top = MaterialTheme.mioSpacing.s),
            )
        }

        EditorTextField(
            label = stringResource(R.string.user_profile_name_label),
            value = uiState.name,
            onValueChange = onNameChange,
        )
        EditorTextField(
            label = stringResource(R.string.user_profile_persona_label),
            value = uiState.persona,
            onValueChange = onPersonaChange,
            minLines = 4,
            placeholder = stringResource(R.string.user_profile_persona_hint),
        )
    }
}

@Preview(showBackground = true)
@Composable
private fun UserProfileScreenPreview() {
    MioTheme {
        UserProfileContent(
            uiState = UserProfileUiState(
                name = "Mine",
                persona = "喜欢角色扮演与写作，说话直接。",
                avatar = "",
                loaded = true,
            ),
            onBack = {},
            onNameChange = {},
            onPersonaChange = {},
            onAvatarClick = {},
        )
    }
}
