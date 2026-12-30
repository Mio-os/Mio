package com.mine.mio.feature.assistant

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.mio.core.designsystem.component.AppSnackbarType
import com.mine.mio.core.designsystem.component.CardGroup
import com.mine.mio.core.designsystem.component.EntityIcon
import com.mine.mio.core.designsystem.component.SettingsPage
import com.mine.mio.core.designsystem.component.entityAvatarStyle
import com.mine.mio.core.designsystem.component.rememberAppSnackbarState
import com.mine.mio.core.designsystem.component.sharedBoundsTransition
import com.mine.mio.core.designsystem.component.sharedElementTransition
import com.mine.mio.core.designsystem.icon.LocalMioIconPack
import com.mine.mio.core.designsystem.icon.MioIconKey
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.styleColors
import com.mine.mio.core.designsystem.theme.textColors
import com.mine.mio.core.model.Assistant
import com.mine.mio.feature.assistant.R
import com.mine.mio.feature.assistant.navigation.assistantAvatarSharedKey
import com.mine.mio.feature.assistant.navigation.assistantNameSharedKey
import kotlinx.coroutines.launch
import org.koin.androidx.compose.koinViewModel

// 助手详情中枢页私有尺寸
private val DetailAvatarSize = 96.dp

// 助手详情＝角色卡挂载编辑页：点击头像换图 + 角色卡 / 私有显示正则。
// 模型、工具、预设、压缩等运行配置已收归全局配置与会话配置二层；记忆已归入工作区与会话。
@Composable
fun AssistantDetailScreen(
    assistantId: String? = null,
    viewModel: AssistantDetailViewModel = koinViewModel(),
    onBack: () -> Unit = {},
    onCardClick: (Assistant) -> Unit = {},
    onRegexClick: (String) -> Unit = {},
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbarState = rememberAppSnackbarState()
    LaunchedEffect(viewModel) {
        viewModel.errors.collect { message ->
            snackbarState.show(message, AppSnackbarType.Error)
        }
    }
    val pickAvatar = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) {
            scope.launch {
                copyImageToInternal(context, uri, "avatars", "avatar")?.let(viewModel::onAvatarChange)
            }
        }
    }
    LaunchedEffect(assistantId) { viewModel.load(assistantId) }

    val a = uiState.assistant
    AssistantDetailContent(
        uiState = uiState,
        onBack = onBack,
        onPickAvatar = { if (a != null) pickAvatar.launch("image/*") },
        onCardClick = { _ -> a?.let(onCardClick) },
        onRegexClick = onRegexClick,
    )
}

@Composable
private fun AssistantDetailContent(
    uiState: AssistantDetailUiState,
    onBack: () -> Unit,
    onPickAvatar: () -> Unit,
    onCardClick: (String) -> Unit,
    onRegexClick: (String) -> Unit,
) {
    val id = uiState.id
    val avatarShared = id?.let { Modifier.sharedElementTransition(assistantAvatarSharedKey(it)) } ?: Modifier
    val nameShared = id?.let { Modifier.sharedBoundsTransition(assistantNameSharedKey(it)) } ?: Modifier
    SettingsPage(
        title = stringResource(if (id == null) R.string.assistant_create else R.string.assistant_detail_title),
        onBack = onBack,
    ) {
        DetailHeader(
            uiState = uiState,
            avatarShared = avatarShared,
            nameShared = nameShared,
            onPickAvatar = onPickAvatar,
        )
        PromptEngineeringGroup(
            id = id,
            onCardClick = onCardClick,
            onRegexClick = onRegexClick,
        )
    }
}

// 详情头部：可点击换头像 + 名字（共享元素 Modifier 由主件解析后下传）。
@Composable
private fun DetailHeader(
    uiState: AssistantDetailUiState,
    avatarShared: Modifier,
    nameShared: Modifier,
    onPickAvatar: () -> Unit,
) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        EntityIcon(
            name = uiState.name.trim().take(1).ifBlank { "A" },
            image = uiState.avatar.takeIf { it.isNotBlank() },
            style = entityAvatarStyle(DetailAvatarSize),
            modifier = avatarShared.clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onPickAvatar,
            ),
        )
        if (uiState.name.isNotBlank()) {
            Text(
                text = uiState.name,
                style = MaterialTheme.typography.titleLarge,
                textAlign = TextAlign.Center,
                modifier = Modifier
                    .padding(top = Dimens.spacingS)
                    .then(nameShared),
            )
        }
        Text(
            text = stringResource(R.string.assistant_avatar_hint),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.textColors.secondary,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(top = Dimens.spacingS),
        )
    }
}

@Composable
private fun PromptEngineeringGroup(
    id: String?,
    onCardClick: (String) -> Unit,
    onRegexClick: (String) -> Unit,
) {
    val iconPack = LocalMioIconPack.current
    CardGroup(title = { Text(stringResource(R.string.assistant_prompt_section)) }) {
        item(
            onClick = id?.let { i -> { onCardClick(i) } },
            leadingContent = { DetailItemIcon(iconPack.resolve(MioIconKey.CharacterCard)) },
            headlineContent = { Text(stringResource(R.string.assistant_card_entry)) },
            supportingContent = { Text(stringResource(R.string.assistant_card_desc)) },
        )
        item(
            onClick = id?.let { i -> { onRegexClick(i) } },
            leadingContent = { DetailItemIcon(iconPack.resolve(MioIconKey.SettingsRegex)) },
            headlineContent = { Text(stringResource(R.string.assistant_regex)) },
            supportingContent = { Text(stringResource(R.string.assistant_regex_desc)) },
        )
    }
}

// 条目前置图标：primary 色 24dp
@Composable
private fun DetailItemIcon(icon: ImageVector) {
    Icon(
        imageVector = icon,
        contentDescription = null,
        modifier = Modifier.size(Dimens.iconMedium),
        tint = MaterialTheme.styleColors.colorScheme.primary,
    )
}

@Preview(showBackground = true)
@Composable
private fun AssistantDetailPreview() {
    MioTheme {
        AssistantDetailContent(
            uiState = AssistantDetailUiState(
                id = "a1",
                assistant = Assistant("a1", "默认助手", ""),
            ),
            onBack = {},
            onPickAvatar = {},
            onCardClick = {},
            onRegexClick = {},
        )
    }
}