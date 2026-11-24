package com.mine.mio.feature.browser

import android.net.Uri
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.icon.AppIcons
import com.mine.mio.core.designsystem.theme.Dimens

private val AddressCardHeight = 48.dp

// 1:1 非缩放网址/搜索输入浮层：脱离小窗缩放层独立呈现，字号/光标/视口恒与系统正常输入一致，绝不被小窗缩成小字。
@Composable
internal fun BrowserAddressOverlay(
    initialUrl: String,
    onSubmit: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val requester = remember { FocusRequester() }
    var draft by remember(initialUrl) {
        mutableStateOf(TextFieldValue(initialUrl, TextRange(0, initialUrl.length)))
    }
    LaunchedEffect(Unit) { requester.requestFocus() }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = .28f))
            .clickable(remember { MutableInteractionSource() }, indication = null, onClick = onDismiss)
            .statusBarsPadding()
            .padding(horizontal = Dimens.spacingM, vertical = Dimens.spacingS),
        contentAlignment = Alignment.TopCenter,
    ) {
        Surface(
            shape = RoundedCornerShape(BrowserWindowDimens.corner),
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            border = BorderStroke(BrowserWindowDimens.border, MaterialTheme.colorScheme.outlineVariant),
            shadowElevation = 8.dp,
            modifier = Modifier
                .fillMaxWidth()
                .height(AddressCardHeight)
                .clickable(remember { MutableInteractionSource() }, indication = null, onClick = {}),
        ) {
            Row(
                modifier = Modifier.fillMaxSize().padding(start = Dimens.spacingM, end = Dimens.spacingXs),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Dimens.spacingXs),
            ) {
                Icon(AppIcons.Search, null, Modifier.size(BrowserWindowDimens.smallIcon), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                BasicTextField(
                    value = draft,
                    onValueChange = { draft = it },
                    singleLine = true,
                    textStyle = MaterialTheme.typography.bodyMedium.copy(color = MaterialTheme.colorScheme.onSurface),
                    cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go),
                    keyboardActions = KeyboardActions(onGo = { if (draft.text.isNotBlank()) onSubmit(draft.text) }),
                    modifier = Modifier.weight(1f).focusRequester(requester),
                    decorationBox = { inner ->
                        if (draft.text.isEmpty()) {
                            Text(
                                stringResource(R.string.browser_address_hint),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        inner()
                    },
                )
                if (draft.text.isNotEmpty()) {
                    IconButton(onClick = { draft = TextFieldValue("") }, modifier = Modifier.size(32.dp)) {
                        Icon(AppIcons.Close, stringResource(R.string.browser_clear), Modifier.size(16.dp))
                    }
                }
                TextButton(onClick = onDismiss) { Text(stringResource(R.string.browser_cancel)) }
            }
        }
    }
}

internal fun formatDisplayAddress(url: String): String {
    if (url.isBlank()) return ""
    val uri = runCatching { Uri.parse(url) }.getOrNull() ?: return url
    val host = uri.host?.takeIf { it.isNotBlank() } ?: return url
    val path = uri.path?.takeIf { it.isNotBlank() && it != "/" }.orEmpty()
    return if (path.isEmpty()) host else "$host$path"
}
