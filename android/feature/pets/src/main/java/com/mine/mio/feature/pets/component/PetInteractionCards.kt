package com.mine.mio.feature.pets.component

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.mio.core.designsystem.component.MioCircularProgressIndicator
import com.mine.mio.core.designsystem.component.MioFilledIconButton
import com.mine.mio.core.designsystem.component.MioIconButton
import com.mine.mio.core.designsystem.component.MioTextButton
import com.mine.mio.core.designsystem.icon.LocalMioIconPack
import com.mine.mio.core.designsystem.icon.MioIconKey
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.ProvideMioStyleHost
import com.mine.mio.core.designsystem.theme.style.LocalMioStyleKit
import com.mine.mio.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.mio.core.designsystem.theme.style.SurfaceSlot
import com.mine.mio.core.designsystem.theme.style.surface
import com.mine.mio.core.designsystem.theme.styleColors
import com.mine.mio.core.designsystem.theme.textColors
import com.mine.mio.core.domain.repository.SettingsRepository
import com.mine.mio.core.model.ColorMode
import com.mine.mio.feature.pets.PetsUiState
import kotlinx.coroutines.flow.first

private val InputCapsuleCorner = 24.dp
private val InputCapsulePaddingStart = 16.dp
private val InputCapsulePaddingEnd = 8.dp
private val InputCapsulePaddingV = 8.dp
private val InputFieldMinHeight = 36.dp
private val InputActionButtonSize = 36.dp
private val InputActionIconSize = 18.dp
private val InputSpinnerStroke = 2.dp

@Composable
internal fun PetTheme(settings: SettingsRepository, content: @Composable () -> Unit) {
    val theme by settings.themeSettings.collectAsStateWithLifecycle(settings.themeSettingsSnapshot())
    val effect by settings.effectSettings.collectAsStateWithLifecycle(settings.effectSettingsSnapshot())
    val font by settings.fontSettings.collectAsStateWithLifecycle(settings.fontSettingsSnapshot())
    val dark = when (theme.colorMode) {
        ColorMode.System -> isSystemInDarkTheme()
        ColorMode.Dark -> true
        ColorMode.Light -> false
    }
    ProvideMioStyleHost(
        themeSettings = theme,
        effectSettings = effect,
        fontSettings = font,
        isDark = dark,
        allowGlass = true,
        content = content,
    )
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
    val shapes = LocalMioStyleKit.current.shapes
    val cardShape = shapes.shapeFor(shapes.largeCorner)
    val cardStyle = LocalSurfaceEngine.current.surface(SurfaceSlot.DialogSurface)
    Box(
        modifier = modifier
            .fillMaxWidth()
            .surface(cardStyle, cardShape),
    ) {
        val body = if (scrollable) Modifier.verticalScroll(rememberScrollState()) else Modifier
        Column(
            modifier = body.padding(horizontal = Dimens.spacingM, vertical = Dimens.spacingXs),
            verticalArrangement = Arrangement.spacedBy(Dimens.spacingXs),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (onBack != null) {
                    MioIconButton(onClick = onBack) {
                        Icon(
                            LocalMioIconPack.current.resolve(MioIconKey.Back),
                            "返回任务列表",
                            Modifier.size(Dimens.iconMedium),
                        )
                    }
                }
                Text(
                    title, Modifier.weight(1f), style = MaterialTheme.typography.titleSmall,
                    maxLines = 2, overflow = TextOverflow.Ellipsis,
                )
                MioIconButton(onClick = close) {
                    Icon(
                        LocalMioIconPack.current.resolve(MioIconKey.Close),
                        "关闭小窗",
                        Modifier.size(Dimens.iconMedium),
                    )
                }
            }
            content()
        }
    }
}

/**
 * 桌宠极简悬浮输入胶囊：单层大圆角气泡、无外框文本区（1..4 行自动长高）+ 右侧单枚 36dp 圆形图标钮
 * （空草稿显示语音话筒，键入文字切换为主色发送箭头），零标题栏与多余文字按钮。
 */
@Composable
internal fun PetInputCard(
    state: PetsUiState,
    onDraft: (String) -> Unit,
    send: () -> Unit,
    onVoice: (() -> Unit)?,
    fallback: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val ready = state.catalog.binding != null
    val canSend = ready && !state.busy && !state.voice.isBusy && state.draft.isNotBlank()
    val fieldState = rememberTextFieldState(initialText = state.draft)
    val latestOnDraft by rememberUpdatedState(onDraft)
    val latestSend by rememberUpdatedState(send)
    val latestCanSend by rememberUpdatedState(canSend)
    val requester = remember { FocusRequester() }
    val windowInfo = LocalWindowInfo.current
    val keyboard = LocalSoftwareKeyboardController.current
    val scheme = MaterialTheme.styleColors.colorScheme
    LaunchedEffect(fieldState) {
        snapshotFlow { fieldState.text.toString() }.collect { current ->
            latestOnDraft(current)
        }
    }
    LaunchedEffect(state.draft) {
        if (fieldState.text.toString() != state.draft) {
            fieldState.setTextAndPlaceCursorAtEnd(state.draft)
        }
    }
    LaunchedEffect(ready) {
        if (ready) {
            snapshotFlow { windowInfo.isWindowFocused }.first { it }
            if (requester.requestFocus()) keyboard?.show()
        }
    }
    val capsuleShape = LocalMioStyleKit.current.shapes.shapeFor(InputCapsuleCorner)
    val capsuleStyle = LocalSurfaceEngine.current.surface(SurfaceSlot.DialogSurface)
    Box(
        modifier = modifier
            .fillMaxWidth()
            .surface(capsuleStyle, capsuleShape),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(
                    start = InputCapsulePaddingStart,
                    end = InputCapsulePaddingEnd,
                    top = InputCapsulePaddingV,
                    bottom = InputCapsulePaddingV,
                ),
            verticalArrangement = Arrangement.spacedBy(Dimens.spacingXs),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.Bottom,
                horizontalArrangement = Arrangement.spacedBy(Dimens.spacingS),
            ) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = InputFieldMinHeight)
                        .padding(vertical = Dimens.spacingXs),
                    contentAlignment = Alignment.CenterStart,
                ) {
                    BasicTextField(
                        state = fieldState,
                        enabled = ready,
                        lineLimits = TextFieldLineLimits.MultiLine(minHeightInLines = 1, maxHeightInLines = 4),
                        textStyle = MaterialTheme.typography.bodyMedium.copy(color = MaterialTheme.textColors.primary),
                        cursorBrush = SolidColor(scheme.primary),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                        onKeyboardAction = { if (latestCanSend) latestSend() },
                        modifier = Modifier
                            .fillMaxWidth()
                            .focusRequester(requester),
                        decorator = { inner ->
                            if (fieldState.text.isEmpty()) {
                                Text(
                                    text = petInputPlaceholder(state),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.textColors.secondary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            inner()
                        },
                    )
                }
                PetInputActionCircle(
                    hasText = state.draft.isNotBlank(),
                    busy = state.busy,
                    canSend = canSend,
                    canVoice = ready && !state.busy && onVoice != null,
                    onSend = send,
                    onVoice = { onVoice?.invoke() },
                )
            }
            state.controls.error?.let { error ->
                Text(
                    text = error,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.textColors.danger,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (fallback != null) {
                MioTextButton(onClick = fallback) { Text("在 Mio 输入") }
            }
        }
    }
}

@Composable
private fun PetInputActionCircle(
    hasText: Boolean,
    busy: Boolean,
    canSend: Boolean,
    canVoice: Boolean,
    onSend: () -> Unit,
    onVoice: () -> Unit,
) {
    val scheme = MaterialTheme.styleColors.colorScheme
    val showVoice = !hasText && !busy && canVoice
    val enabled = when {
        busy -> false
        showVoice -> true
        else -> canSend
    }
    val description = if (showVoice) "语音输入" else "发送"
    val voiceColors = if (showVoice) {
        IconButtonDefaults.iconButtonColors(
            containerColor = scheme.surfaceContainerHighest,
            contentColor = scheme.onSurface,
            disabledContainerColor = scheme.surfaceContainerHighest,
            disabledContentColor = scheme.onSurface,
        )
    } else {
        null
    }
    MioFilledIconButton(
        onClick = { if (showVoice) onVoice() else onSend() },
        enabled = enabled,
        active = busy || canSend,
        colors = voiceColors,
        modifier = Modifier
            .size(InputActionButtonSize)
            .semantics { contentDescription = description },
    ) {
        val iconPack = LocalMioIconPack.current
        when {
            busy -> MioCircularProgressIndicator(
                modifier = Modifier.size(InputActionIconSize),
                strokeWidth = InputSpinnerStroke,
                color = LocalContentColor.current,
            )
            showVoice -> Icon(
                iconPack.resolve(MioIconKey.SettingsVoice),
                contentDescription = null,
                modifier = Modifier.size(InputActionIconSize),
            )
            else -> Icon(
                iconPack.resolve(MioIconKey.Send),
                contentDescription = null,
                modifier = Modifier.size(InputActionIconSize),
            )
        }
    }
}

private fun petInputPlaceholder(state: PetsUiState): String {
    val name = state.catalog.assistant?.name?.takeIf(String::isNotBlank)
    return when {
        name != null -> "问问 $name…"
        state.catalog.loaded -> "请先在配置中绑定助手"
        else -> "说点什么…"
    }
}

@Preview(showBackground = true)
@Composable
private fun PetInputCardPreview() {
    MioTheme {
        Column(
            modifier = Modifier.padding(Dimens.spacingM),
            verticalArrangement = Arrangement.spacedBy(Dimens.spacingS),
        ) {
            PetInputCard(PetsUiState(), {}, {}, {})
        }
    }
}
