package com.mine.minechat.feature.chat.message.parts.richtext

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.ContextCompat
import com.mine.minechat.core.designsystem.icon.AppIcons
import com.mine.minechat.feature.chat.R
import kotlinx.coroutines.launch

// 全屏预览尺寸（私有，仅本文件使用）
private val PreviewTopInset = 8.dp             // 右上关闭钮额外边距（叠在状态栏 inset 上）
private val PreviewBottomInset = 24.dp         // 底部下载钮额外边距（叠在导航栏 inset 上）
private val PreviewDownloadIconSize = 28.dp    // 下载图标（TokenOut 圆环下箭头）
private val PreviewSavingProgressSize = 24.dp  // 保存中圈进度（替代下载钮防连点）

/**
 * 图片全屏预览弹窗（2026-09-20 用户拍板：点击渲染出的图片块 → 全屏放大预览 + 下方下载按钮）。
 * 纯黑全屏 Dialog，不占路由、聊天页内自持；正文见 [ImagePreviewContent]。
 */
@Composable
internal fun ImagePreviewDialog(
    src: String,
    onDismiss: () -> Unit,
) {
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        ImagePreviewContent(src = src, onDismiss = onDismiss)
    }
}

/**
 * 预览界面本体：可缩放图（[ZoomablePreviewImage]，单击 = 关闭）+ 右上关闭钮 + 底部居中下载钮。
 * 下载图标复用 [AppIcons.Chat_TokenOut]（圆环 + 向下箭头，与统计行「输出 token」同款——2026-09-20 用户点名）；
 * 保存中按钮换成圈进度防连点；API 26–28 先请求 WRITE_EXTERNAL_STORAGE 运行时权限再存（Q+ MediaStore 免权限）；
 * 结果 Toast 提示（弹窗独立悬浮于 ChatScreen，走 SnackbarHost 需层层回传回调，Toast 最短路径）。
 */
@Composable
private fun ImagePreviewContent(
    src: String,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var saving by remember { mutableStateOf(false) }
    val savedText = stringResource(R.string.chat_image_download_saved)
    val failedText = stringResource(R.string.chat_image_download_failed)
    val deniedText = stringResource(R.string.chat_image_download_permission_denied)

    fun startSave() {
        if (saving) return
        scope.launch {
            saving = true
            val ok = saveImageToGallery(context, src)
            saving = false
            Toast.makeText(context, if (ok) savedText else failedText, Toast.LENGTH_SHORT).show()
        }
    }
    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        if (granted) startSave() else Toast.makeText(context, deniedText, Toast.LENGTH_SHORT).show()
    }

    Box(modifier = Modifier.fillMaxSize().background(Color.Black)) {
        ZoomablePreviewImage(src = src, onSingleTap = onDismiss, modifier = Modifier.fillMaxSize())
        PreviewCloseButton(onDismiss = onDismiss, modifier = Modifier.align(Alignment.TopEnd))
        PreviewDownloadButton(
            saving = saving,
            onClick = {
                val needPermission = Build.VERSION.SDK_INT < Build.VERSION_CODES.Q &&
                    ContextCompat.checkSelfPermission(
                        context,
                        Manifest.permission.WRITE_EXTERNAL_STORAGE,
                    ) != PackageManager.PERMISSION_GRANTED
                if (needPermission) {
                    permissionLauncher.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
                } else {
                    startSave()
                }
            },
            modifier = Modifier.align(Alignment.BottomCenter),
        )
    }
}

/** 右上关闭钮（系统返回手势之外的显式出口）。 */
@Composable
private fun PreviewCloseButton(onDismiss: () -> Unit, modifier: Modifier = Modifier) {
    IconButton(
        onClick = onDismiss,
        modifier = modifier.statusBarsPadding().padding(PreviewTopInset),
    ) {
        Icon(
            imageVector = AppIcons.Close,
            contentDescription = stringResource(R.string.chat_image_preview_close),
            tint = Color.White.copy(alpha = 0.85f),
        )
    }
}

/** 底部居中下载钮：空闲 = TokenOut 圆环下箭头图标，保存中 = 白色圈进度（防连点）。 */
@Composable
private fun PreviewDownloadButton(
    saving: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(modifier = modifier.navigationBarsPadding().padding(bottom = PreviewBottomInset)) {
        if (saving) {
            CircularProgressIndicator(
                modifier = Modifier.size(PreviewSavingProgressSize),
                color = Color.White,
                strokeWidth = 2.dp,
            )
        } else {
            IconButton(onClick = onClick) {
                Icon(
                    imageVector = AppIcons.Chat_TokenOut,
                    contentDescription = stringResource(R.string.chat_image_download),
                    tint = Color.White,
                    modifier = Modifier.size(PreviewDownloadIconSize),
                )
            }
        }
    }
}

@Preview(widthDp = 360, heightDp = 640, showBackground = true, backgroundColor = 0xFF000000)
@Composable
private fun ImagePreviewContentPreview() {
    ImagePreviewContent(
        src = "https://storage.moegirl.org.cn/moegirl/commons/2/22/Moegirlpedia-logo.png",
        onDismiss = {},
    )
}
