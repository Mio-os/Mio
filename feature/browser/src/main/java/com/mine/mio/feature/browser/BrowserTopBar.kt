package com.mine.mio.feature.browser

import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.mine.mio.core.browser.BrowserPanelState
import com.mine.mio.core.browser.BrowserStatus
import com.mine.mio.core.designsystem.icon.AppIcons
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.textColors

private val StatusDotSize = 7.dp
private val AddressPillHeight = 34.dp
private val ActionButtonSize = 34.dp

// 浏览器顶栏：可编辑地址栏（实时同步跳转 URL）+ 加载进度条 + 刷新/停止 + 最小化/全屏；按住顶栏直接拖窗。
@Composable
internal fun BrowserTopBar(
    state: BrowserPanelState,
    window: BrowserWindowState,
    area: BrowserWindowSize,
    maximized: Boolean,
    onNavigate: (String) -> Unit,
    onReloadOrStop: () -> Unit,
    onMinimize: () -> Unit,
    onToggleMaximize: () -> Unit,
    onMoveFrom: (BrowserWindowGeometry, Float, Float) -> Unit,
) {
    val isLoading = state.status == BrowserStatus.Loading && state.progress in 1..99
    val dragMod = if (window.editingUrl) Modifier else Modifier.browserRootDrag(
        window = window,
        key = "top",
        onStart = {
            val next = window.geometry.beginMove(area)
            window.geometry = next
            next
        },
        onDrag = { anchor, total -> onMoveFrom(anchor, total.x, total.y) },
    )

    Surface(color = MaterialTheme.colorScheme.surfaceContainer) {
        Column(modifier = Modifier.fillMaxWidth().then(if (maximized) Modifier.statusBarsPadding() else Modifier).then(dragMod)) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(BrowserWindowDimens.topBarHeight)
                    .padding(horizontal = Dimens.spacingS),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Dimens.spacingXs),
            ) {
                if (window.editingUrl) {
                    AddressInputRow(
                        initialUrl = state.url,
                        onSubmit = { text ->
                            window.editingUrl = false
                            window.page = BrowserWindowPage.Web
                            onNavigate(text)
                        },
                        onCancel = { window.editingUrl = false },
                        modifier = Modifier.weight(1f),
                    )
                } else {
                    AddressDisplayPill(
                        state = state,
                        isLoading = isLoading,
                        onClickAddress = { window.editingUrl = true },
                        onReloadOrStop = onReloadOrStop,
                        modifier = Modifier.weight(1f),
                    )
                    IconButton(onClick = onMinimize, modifier = Modifier.size(ActionButtonSize)) {
                        Icon(AppIcons.Browser_Minimize, stringResource(R.string.browser_window_minimize), Modifier.size(BrowserWindowDimens.smallIcon))
                    }
                    IconButton(onClick = onToggleMaximize, modifier = Modifier.size(ActionButtonSize)) {
                        Icon(
                            imageVector = if (maximized) AppIcons.Browser_Restore else AppIcons.Chat_Expand,
                            contentDescription = stringResource(if (maximized) R.string.browser_window_restore else R.string.browser_window_maximize),
                            modifier = Modifier.size(BrowserWindowDimens.smallIcon),
                        )
                    }
                }
            }
            if (isLoading) {
                LinearProgressIndicator(
                    progress = { (state.progress / 100f).coerceIn(0.05f, 1f) },
                    modifier = Modifier.fillMaxWidth().height(BrowserWindowDimens.progressHeight),
                )
            }
        }
    }
}

@Composable
private fun AddressDisplayPill(
    state: BrowserPanelState,
    isLoading: Boolean,
    onClickAddress: () -> Unit,
    onReloadOrStop: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val display = formatDisplayAddress(state.url)
    val dotColor = when (state.status) {
        BrowserStatus.Working -> MaterialTheme.colorScheme.primary
        BrowserStatus.Manual -> MaterialTheme.textColors.warning
        BrowserStatus.Failed, BrowserStatus.RendererGone -> MaterialTheme.textColors.danger
        else -> null
    }
    Surface(
        shape = RoundedCornerShape(BrowserWindowDimens.addressCorner),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier = modifier.height(AddressPillHeight),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().clickable(onClick = onClickAddress).padding(start = Dimens.spacingM, end = Dimens.spacingXs),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Dimens.spacingS),
        ) {
            if (dotColor != null) {
                Box(Modifier.size(StatusDotSize).clip(CircleShape).background(dotColor))
            }
            Text(
                text = display.ifBlank { stringResource(R.string.browser_address_hint) },
                style = MaterialTheme.typography.bodySmall,
                color = if (display.isBlank()) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (state.url.isNotBlank()) {
                IconButton(onClick = onReloadOrStop, modifier = Modifier.size(28.dp)) {
                    Icon(
                        imageVector = if (isLoading) AppIcons.Close else AppIcons.Refresh,
                        contentDescription = stringResource(if (isLoading) R.string.browser_stop else R.string.browser_reload),
                        modifier = Modifier.size(16.dp),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

@Composable
private fun AddressInputRow(
    initialUrl: String,
    onSubmit: (String) -> Unit,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val requester = remember { FocusRequester() }
    var draft by remember(initialUrl) {
        mutableStateOf(TextFieldValue(initialUrl, TextRange(0, initialUrl.length)))
    }
    LaunchedEffect(Unit) { requester.requestFocus() }

    Row(modifier = modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Dimens.spacingXs)) {
        Surface(
            shape = RoundedCornerShape(BrowserWindowDimens.addressCorner),
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            modifier = Modifier.weight(1f).height(AddressPillHeight),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = Dimens.spacingM),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                BasicTextField(
                    value = draft,
                    onValueChange = { draft = it },
                    singleLine = true,
                    textStyle = MaterialTheme.typography.bodySmall.copy(color = MaterialTheme.colorScheme.onSurface),
                    cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go),
                    keyboardActions = KeyboardActions(onGo = { onSubmit(draft.text) }),
                    modifier = Modifier.weight(1f).focusRequester(requester),
                    decorationBox = { inner ->
                        if (draft.text.isEmpty()) {
                            Text(stringResource(R.string.browser_address_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        inner()
                    },
                )
                if (draft.text.isNotEmpty()) {
                    IconButton(onClick = { draft = TextFieldValue("") }, modifier = Modifier.size(26.dp)) {
                        Icon(AppIcons.Close, stringResource(R.string.browser_clear), Modifier.size(15.dp))
                    }
                }
            }
        }
        TextButton(onClick = onCancel) { Text(stringResource(R.string.browser_cancel)) }
    }
}

internal fun formatDisplayAddress(url: String): String {
    if (url.isBlank()) return ""
    val uri = runCatching { Uri.parse(url) }.getOrNull() ?: return url
    val host = uri.host?.takeIf { it.isNotBlank() } ?: return url
    val path = uri.path?.takeIf { it.isNotBlank() && it != "/" }.orEmpty()
    return if (path.isEmpty()) host else "$host$path"
}

@Preview(showBackground = true)
@Composable
private fun BrowserTopBarPreview() {
    MioTheme {
        val state = BrowserPanelState("s1", null, "https://github.com/octocat/Hello-World", status = BrowserStatus.Loading, progress = 60)
        val win = BrowserWindowState(BrowserWindowGeometry.initial(BrowserWindowSize(400f, 800f)))
        BrowserTopBar(
            state = state,
            window = win,
            area = BrowserWindowSize(400f, 800f),
            maximized = false,
            onNavigate = {},
            onReloadOrStop = {},
            onMinimize = {},
            onToggleMaximize = {},
            onMoveFrom = { _, _, _ -> },
        )
    }
}
