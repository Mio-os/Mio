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

/**
 * 背景图选择居中弹窗（2026-09-18 用户拍板：底部弹层改居中，版式对齐新建助手弹窗）：
 * 标题「背景图」+ 横排两键——左「照片」primary 实底 Button / 右「链接」描边 OutlinedButton，
 * 无底部确认/取消（点外部即关）。照片 → 相册选图复制到私有目录回传后自动关；
 * 链接 → 弹二级 URL 输入弹窗，确认后自动关。预览图已砍（设置页行下自带全貌预览）；
 * 移除入口移至设置页背景图行长按（ConfirmDeleteDialog，见 AssistantSettingsScreen）。
 * 相册选中的图先复制到应用私有目录再回传绝对路径，URL 原样回传；
 * 复制到 filesDir/backgrounds 的 helper 见 [copyImageToInternal]。
 */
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
                onDismiss() // 选完图自动关（2026-09-18 用户拍板）
            }
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.assistant_background_pick)) },
        text = {
            // 左照片（主色实底）右链接（描边）：配色与新建助手弹窗两键同款，结构保持左右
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
                onDismiss() // 链接确认后自动关（2026-09-18 用户拍板）
            },
            onDismiss = { showUrlDialog = false },
        )
    }
}

/** URL 输入弹窗（委托公共 TextInputDialog，2026-09-18 上提归一）：确认后回调去除首尾空白的链接。 */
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
