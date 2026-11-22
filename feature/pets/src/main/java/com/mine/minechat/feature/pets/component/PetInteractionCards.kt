package com.mine.minechat.feature.pets.component

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.minechat.core.designsystem.component.EditorTextField
import com.mine.minechat.core.designsystem.icon.AppIcons
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.domain.repository.SettingsRepository
import com.mine.minechat.core.model.ColorMode
import com.mine.minechat.feature.pets.PetsUiState
import com.mine.minechat.feature.pets.labelFor
import kotlinx.coroutines.flow.first

@Composable
internal fun PetTheme(settings: SettingsRepository, content: @Composable () -> Unit) {
    val theme by settings.themeSettings.collectAsStateWithLifecycle(settings.themeSettingsSnapshot())
    val dark = when (theme.colorMode) {
        ColorMode.System -> isSystemInDarkTheme()
        ColorMode.Dark -> true
        ColorMode.Light -> false
    }
    MineChatTheme(theme.themeId, dark, theme.dynamicColor, theme.customThemes, content = content)
}

@Composable
internal fun PetCard(
    title: String,
    close: () -> Unit,
    modifier: Modifier = Modifier,
    scrollable: Boolean = true,
    onBack: (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
    ) {
        val body = if (scrollable) Modifier.verticalScroll(rememberScrollState()) else Modifier
        Column(
            modifier = body.padding(horizontal = Dimens.spacingM, vertical = Dimens.spacingXs),
            verticalArrangement = Arrangement.spacedBy(Dimens.spacingXs),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (onBack != null) {
                    IconButton(onClick = onBack) { Icon(AppIcons.Back, "返回任务列表", Modifier.size(Dimens.iconMedium)) }
                }
                Text(
                    title, Modifier.weight(1f), style = MaterialTheme.typography.titleSmall,
                    maxLines = 2, overflow = TextOverflow.Ellipsis,
                )
                IconButton(onClick = close) {
                    Icon(AppIcons.Close, "关闭小窗", Modifier.size(Dimens.iconMedium))
                }
            }
            content()
        }
    }
}

@Composable
internal fun PetInputCard(
    state: PetsUiState,
    close: () -> Unit,
    onDraft: (String) -> Unit,
    send: () -> Unit,
    onVoice: (() -> Unit)?,
    fallback: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val ready = state.catalog.binding != null
    val requester = remember { FocusRequester() }
    val windowInfo = LocalWindowInfo.current
    val keyboard = LocalSoftwareKeyboardController.current
    LaunchedEffect(ready) {
        if (ready) {
            snapshotFlow { windowInfo.isWindowFocused }.first { it }
            if (requester.requestFocus()) keyboard?.show()
        }
    }
    PetCard(petTargetTitle(state), close, modifier) {
        EditorTextField(
            label = null, value = state.draft, onValueChange = onDraft,
            modifier = Modifier.focusRequester(requester), minLines = 2, maxLines = 4,
            placeholder = "输入任务", enabled = ready,
        )
        PetSendActions(state, onVoice, send)
        PetInputFeedback(state)
        if (fallback != null) TextButton(onClick = fallback) { Text("在 MineChat 输入") }
    }
}

@Composable
private fun PetSendActions(state: PetsUiState, onVoice: (() -> Unit)?, send: () -> Unit) {
    val ready = state.catalog.binding != null
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
        if (onVoice != null) {
            TextButton(onClick = onVoice, enabled = ready && !state.busy) { Text("语音") }
        }
        Button(onClick = send, enabled = ready && !state.busy && !state.voice.isBusy && state.draft.isNotBlank()) {
            Text(if (state.busy) "发送中" else "发送")
        }
    }
}

@Composable
private fun PetInputFeedback(state: PetsUiState) {
    val submitted = state.submitted
    val label = when {
        state.controls.error != null -> state.controls.error
        submitted != null -> state.tasks.recent.firstOrNull { it.id == submitted.runId }?.let(state.tasks::labelFor)
            ?: if (submitted.queued && state.tasks.queued > 0) "已排队" else "已发送"
        else -> null
    }
    label?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
}

private fun petTargetTitle(state: PetsUiState): String =
    state.taskSession?.title?.ifBlank { "未命名会话" }
        ?: state.catalog.assistant?.name?.ifBlank { "未命名助手" }
        ?: if (state.catalog.loaded) "请在桌宠配置中选择目标" else "输入任务"

@Preview
@Composable
private fun PetInputCardPreview() {
    MineChatTheme { PetInputCard(PetsUiState(), {}, {}, {}, {}) }
}
