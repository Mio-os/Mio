package com.mine.minechat.feature.chat.notify

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat

// 聊天页 ↔ 通知的唯一接线点：进入组合即标记在屏（通知器据此决定要不要发完成通知），并在首次点发送时申请通知权限。
@Composable
internal fun rememberChatNotificationGate(notifier: ChatGenerationNotifier): () -> Unit {
    val context = LocalContext.current
    DisposableEffect(notifier) {
        notifier.attachUi()
        onDispose { notifier.detachUi() }
    }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    return remember(context, launcher) {
        {
            if (needsNotificationPermission(context)) {
                launcher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }
}

// POST_NOTIFICATIONS 自 API 33 起才是运行时权限，需带版本判断（minSdk 26）。
private fun needsNotificationPermission(context: Context): Boolean =
    Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
        ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
        PackageManager.PERMISSION_GRANTED