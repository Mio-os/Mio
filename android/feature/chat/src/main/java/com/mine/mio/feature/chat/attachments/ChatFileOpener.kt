package com.mine.mio.feature.chat.attachments

import android.content.Context
import android.content.Intent
import android.webkit.MimeTypeMap
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.FileProvider
import com.mine.mio.core.designsystem.component.AppSnackbarType
import com.mine.mio.core.designsystem.component.rememberAppSnackbarState
import com.mine.mio.core.domain.coroutines.runSuspendCatching
import com.mine.mio.core.domain.repository.NodeFileRepository
import com.mine.mio.core.model.log.MineLog
import com.mine.mio.feature.chat.R
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.mine.mio.feature.chat.LocalChatRuntimeDeps

// 聊天内置文件阅读页路由桥（由 app 导航壳注入，兼容主聊天与子代理页）。
val LocalOpenChatFile = staticCompositionLocalOf<((path: String, displayName: String) -> Unit)?> { null }

// 统一聊天文件/交付物打开动作（收口 DeliverableBar / DeliverableCard / DocumentAttachment）：
// - 文本/源码 → 进内置只读高亮阅读页（ChatFileViewerRoute）；
// - 二进制 → 经 NodeFileRepository.openLocalCopy 获取本地零拷贝或云端流式缓存句柄，交系统 ACTION_VIEW；
// - 失败给可读提示，绝不静默吞错。
@Composable
internal fun rememberChatFileOpener(): (path: String, displayName: String) -> Unit {
    val context = LocalContext.current
    val snackbar = rememberAppSnackbarState()
    val scope = rememberCoroutineScope()
    val openInApp = LocalOpenChatFile.current
    val nodeFiles = LocalChatRuntimeDeps.current.nodeFiles
    return remember(context, snackbar, openInApp, nodeFiles) {
        { path: String, displayName: String ->
            scope.launch {
                val repo = nodeFiles
                if (repo == null) {
                    snackbar.show(context.getString(R.string.chat_file_open_failed), AppSnackbarType.Error)
                    return@launch
                }
                val stat = cachedAttachmentMetadata(repo.scopeNodeId, path)
                    ?: runSuspendCatching { repo.stat(path) }
                        .onFailure { MineLog.w("ChatFileOpener", "读取文件元信息失败: path=$path", it) }
                        .getOrNull()?.let {
                            cacheAttachmentMetadata(repo.scopeNodeId, path, it)
                        }
                if (stat == null) {
                    snackbar.show(context.getString(R.string.chat_file_read_failed), AppSnackbarType.Error)
                    return@launch
                }
                if (stat.isText && openInApp != null) {
                    openInApp(path, displayName.ifBlank { stat.name })
                    return@launch
                }
                val localFile = runSuspendCatching { repo.openLocalCopy(path) }
                    .onFailure { MineLog.w("ChatFileOpener", "获取本地文件副本失败: path=$path", it) }
                    .getOrNull()
                if (localFile == null) {
                    snackbar.show(context.getString(R.string.chat_file_open_failed), AppSnackbarType.Error)
                    return@launch
                }
                val prepared = withContext(Dispatchers.IO) {
                    prepareExternalFileUri(context, localFile)
                }
                if (prepared == null || !launchExternalFileUri(context, prepared, localFile, stat.mimeType)) {
                    snackbar.show(context.getString(R.string.chat_file_no_external_app), AppSnackbarType.Error)
                }
            }
        }
    }
}

internal fun prepareExternalFileUri(
    context: Context,
    file: File,
): android.net.Uri? = runCatching {
    val authority = "${context.packageName}.fileprovider"
    runCatching {
        FileProvider.getUriForFile(context, authority, file)
    }.getOrElse {
        val exportDir = File(context.cacheDir, "container_open").apply { mkdirs() }
        val exported = File(exportDir, file.name)
        file.copyTo(exported, overwrite = true)
        FileProvider.getUriForFile(context, authority, exported)
    }
}.getOrNull()

internal fun launchExternalFileUri(
    context: Context,
    uri: android.net.Uri,
    file: File,
    mimeHint: String? = null,
): Boolean = runCatching {
    val mime = mimeHint?.takeIf { it.isNotBlank() && it != "application/octet-stream" }
        ?: MimeTypeMap.getSingleton().getMimeTypeFromExtension(file.extension.lowercase())
        ?: "*/*"
    val intent = Intent(Intent.ACTION_VIEW)
        .setDataAndType(uri, mime)
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    context.startActivity(Intent.createChooser(intent, null))
}.isSuccess

internal fun launchExternalFileViewer(
    context: Context,
    file: File,
    mimeHint: String? = null,
): Boolean {
    val uri = prepareExternalFileUri(context, file) ?: return false
    return launchExternalFileUri(context, uri, file, mimeHint)
}
