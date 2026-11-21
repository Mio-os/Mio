package com.mine.minechat.feature.assistant

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.mine.minechat.core.designsystem.component.TextInputDialog
import com.mine.minechat.core.designsystem.theme.Dimens
import kotlinx.coroutines.launch

// 背景图选择弹窗：左「照片」（相册选图复制进私有目录）右「链接」（二级 URL 弹窗），选完自动关。
@Composable
fun BackgroundPickerDialog(
    onBackgroundChange: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var showUrlDialog by remember { mutableStateOf(false) }
    val galleryLauncher = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) {
            scope.launch {
                copyImageToInternal(context, uri, "backgrounds", "bg_")?.let(onBackgroundChange)
                onDismiss() // 选完图自动关
            }
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.assistant_background_pick)) },
        text = {
            // 左照片右链接，保持左右结构
            Row(horizontalArrangement = Arrangement.spacedBy(Dimens.spacingS)) {
                Button(
                    onClick = { galleryLauncher.launch("image/*") },
                    modifier = Modifier.weight(1f),
                ) {
                    Text(stringResource(R.string.assistant_background_photo))
                }
                OutlinedButton(
                    onClick = { showUrlDialog = true },
                    modifier = Modifier.weight(1f),
                ) {
                    Text(stringResource(R.string.assistant_background_link))
                }
            }
        },
        confirmButton = {},
        dismissButton = {},
    )

    if (showUrlDialog) {
        UrlInputDialog(
            onConfirm = { url ->
                onBackgroundChange(url.trim())
                showUrlDialog = false
                onDismiss() // 链接确认后自动关
            },
            onDismiss = { showUrlDialog = false },
        )
    }
}

// URL 输入弹窗：确认后回调去除首尾空白的链接。
@Composable
private fun UrlInputDialog(
    onConfirm: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var url by remember { mutableStateOf("") }
    TextInputDialog(
        title = stringResource(R.string.assistant_background_url),
        value = url,
        onValueChange = { url = it },
        placeholder = stringResource(R.string.assistant_background_url_hint),
        confirmLabel = stringResource(R.string.assistant_save),
        confirmEnabled = url.isNotBlank(),
        onConfirm = { onConfirm(url) },
        onDismiss = onDismiss,
    )
}
