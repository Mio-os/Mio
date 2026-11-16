package com.mine.minechat.feature.chat.message.parts.richtext

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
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
import coil3.ImageLoader
import coil3.SingletonImageLoader
import com.mine.minechat.core.designsystem.icon.AppIcons
import com.mine.minechat.feature.chat.R
import com.mine.minechat.feature.chat.message.LocalListAnchor
import com.mine.minechat.feature.chat.message.rememberReadingToken
import kotlinx.coroutines.launch

private val PreviewTopInset = 8.dp
private val PreviewBottomInset = 24.dp
private val PreviewActionsInset = 8.dp
private val PreviewActionsCorner = 24.dp
private val PreviewCloseIconSize = 24.dp
private val PreviewDownloadIconSize = 28.dp
private val PreviewSavingProgressSize = 24.dp
private val PreviewSavingStroke = 2.dp

@Composable
internal fun ImagePreviewDialog(
    src: String,
    onDismiss: () -> Unit,
    model: Any = src,
    imageLoader: ImageLoader = SingletonImageLoader.get(LocalContext.current),
    showGalleryDownload: Boolean = true,
    actions: (@Composable RowScope.() -> Unit)? = null,
) {
    rememberReadingToken(active = true, listAnchor = LocalListAnchor.current)
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        ImagePreviewContent(src, onDismiss, model, imageLoader, showGalleryDownload, actions)
    }
}

@Composable
private fun ImagePreviewContent(
    src: String,
    onDismiss: () -> Unit,
    model: Any,
    imageLoader: ImageLoader,
    showGalleryDownload: Boolean,
    actions: (@Composable RowScope.() -> Unit)?,
) {
    Box(modifier = Modifier.fillMaxSize().background(Color.Black)) {
        ZoomablePreviewImage(model, onDismiss, Modifier.fillMaxSize(), imageLoader)
        PreviewCloseButton(onDismiss = onDismiss, modifier = Modifier.align(Alignment.TopEnd))
        if (showGalleryDownload || actions != null) {
            Row(
                modifier = Modifier.align(Alignment.BottomCenter).navigationBarsPadding()
                    .padding(bottom = PreviewBottomInset)
                    .background(Color.Black.copy(alpha = 0.65f), RoundedCornerShape(PreviewActionsCorner))
                    .padding(horizontal = PreviewActionsInset),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (showGalleryDownload) PreviewGalleryDownload(src)
                actions?.invoke(this)
            }
        }
    }
}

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
            modifier = Modifier.size(PreviewCloseIconSize),
        )
    }
}

@Composable
private fun PreviewGalleryDownload(src: String) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var saving by remember { mutableStateOf(false) }
    val savedText = stringResource(R.string.chat_image_download_saved)
    val failedText = stringResource(R.string.chat_image_download_failed)
    val deniedText = stringResource(R.string.chat_image_download_permission_denied)

    fun startSave() {
        if (saving) return
        saving = true
        scope.launch {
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

    IconButton(
        enabled = !saving,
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
    ) {
        if (saving) {
            CircularProgressIndicator(
                modifier = Modifier.size(PreviewSavingProgressSize),
                color = Color.White,
                strokeWidth = PreviewSavingStroke,
            )
        } else {
            Icon(
                imageVector = AppIcons.Chat_TokenOut,
                contentDescription = stringResource(R.string.chat_image_download),
                tint = Color.White,
                modifier = Modifier.size(PreviewDownloadIconSize),
            )
        }
    }
}

@Preview(widthDp = 360, heightDp = 640, showBackground = true, backgroundColor = 0xFF000000)
@Composable
private fun ImagePreviewContentPreview() {
    val src = "https://storage.moegirl.org.cn/moegirl/commons/2/22/Moegirlpedia-logo.png"
    ImagePreviewContent(src, {}, src, SingletonImageLoader.get(LocalContext.current), true, null)
}
