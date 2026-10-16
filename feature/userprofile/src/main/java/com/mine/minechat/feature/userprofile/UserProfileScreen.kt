package com.mine.minechat.feature.userprofile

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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.minechat.core.designsystem.component.AvatarCircle
import com.mine.minechat.core.designsystem.component.EditorTextField
import com.mine.minechat.core.designsystem.component.LocalNavForeground
import com.mine.minechat.core.designsystem.component.SettingsPage
import com.mine.minechat.core.designsystem.component.UserProfileSharedKeys
import com.mine.minechat.core.designsystem.component.sharedElementTransition
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import kotlinx.coroutines.launch
import org.koin.androidx.compose.koinViewModel

// 资料页大头像尺寸（抽屉小头像经共享元素飞行放大到此尺寸；私有，仅本页用）
private val profileAvatarSize = 88.dp

/**
 * 用户资料页：头像 / 用户名 / 用户设定，直接编辑。
 * 套 SettingsPage 骨架（IME inset 内置）；名称/设定为草稿态——无保存按钮，
 * 任何离开路径（顶栏返回 / 系统返回）统一 saveIfDirty 冲刷落库（对齐世界书详情页）；
 * 头像即选即落盘。与 home 设置页签顶部的用户头（feature/settings，2026-09-24 自 chat 抽屉迁入）
 * 经 [UserProfileSharedKeys] 配对做共享元素转场（**2026-09-25 用户拍板：只有头像飞，名称已退出共享**）。
 */
@Composable
fun UserProfileScreen(
    viewModel: UserProfileViewModel = koinViewModel(),
    onBack: () -> Unit = {},
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    // 点头像 → 相册选图 → 复制到私有目录 → 立即落盘（目录/前缀沿用原抽屉 UserBar，旧头像路径不受影响）
    val galleryLauncher = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) {
            scope.launch {
                copyImageToProfileInternal(context, uri, "avatars", "user_")?.let { viewModel.onAvatarPicked(it) }
            }
        }
    }

    // 返回 = 先冲刷草稿再出栈（dirty 判断在 VM 内，无改动直接过）
    val saveAndBack: () -> Unit = {
        scope.launch {
            viewModel.saveIfDirty()
            onBack()
        }
    }
    // 栈顶门（2026-10-16 手势被吞根治）：push 子页转场期间本页仍组合中，手势会被无条件
    // enabled 的 BackHandler 抢去吞掉——以 [LocalNavForeground] 加门，非栈顶时禁用
    BackHandler(enabled = LocalNavForeground.current) { saveAndBack() }

    UserProfileContent(
        uiState = uiState,
        onBack = saveAndBack,
        onNameChange = viewModel::onNameChange,
        onPersonaChange = viewModel::onPersonaChange,
        onAvatarClick = { galleryLauncher.launch("image/*") },
    )
}

@Composable
private fun UserProfileContent(
    uiState: UserProfileUiState,
    onBack: () -> Unit,
    onNameChange: (String) -> Unit,
    onPersonaChange: (String) -> Unit,
    onAvatarClick: () -> Unit,
) {
    SettingsPage(
        title = stringResource(R.string.user_profile_title),
        onBack = onBack,
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            AvatarCircle(
                text = uiState.name.trim().take(1).ifEmpty { "M" },
                image = uiState.avatar.takeIf { it.isNotBlank() },
                size = profileAvatarSize,
                // 与设置页签用户头小头像同 key 配对飞行；shared 在 clickable 之前，飞行边界 = 整圆
                modifier = Modifier
                    .sharedElementTransition(UserProfileSharedKeys.avatar)
                    .clickable(onClick = onAvatarClick),
            )
            Text(
                text = stringResource(R.string.user_profile_avatar_hint),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(top = Dimens.spacingS),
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
    MineChatTheme {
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
