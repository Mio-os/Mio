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

/**
 * 聊天页 ↔ 通知的唯一接线点（ChatScreen 只加两行：取一次本回调、点发送时先调它）。
 *
 * 两件事合成一个 Composable，为的是把 ChatScreen 的增量压到最小（该文件有 200 行硬上限）：
 *  - **uiAttached 生命周期**：进入组合 = 在屏、离开 = 离屏（进 Home 真换页即离屏）。通知器据此判断
 *    「完成通知要不要发」（用户裁定：只在前台 + 在屏 + 正看着该会话时不发）。
 *  - **通知权限**：申请时机 = **首次点发送**（上下文最贴切，避开冷启动弹窗）。只在 API 33+ 且尚未授权时
 *    弹一次；用户二次拒绝后系统会静默自动拒绝，故**不记「已问过」**、不会骚扰。
 *    未授权时一切照旧（通知器 `areNotificationsEnabled()` 为 false 直接跳过投递）。
 */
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

/** POST_NOTIFICATIONS 自 API 33 起才是运行时权限（minSdk 26 ⇒ 必须带版本判断）。 */
private fun needsNotificationPermission(context: Context): Boolean =
    Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
        ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
        PackageManager.PERMISSION_GRANTED