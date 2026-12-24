package com.mine.mio.feature.chat.composer

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import dev.chrisbanes.haze.HazeState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.log.MineLog
import com.mine.mio.feature.chat.attachments.InAppFile
import com.mine.mio.feature.chat.attachments.cameraPart
import com.mine.mio.feature.chat.attachments.discardPendingFile
import com.mine.mio.feature.chat.attachments.importContentUris
import com.mine.mio.feature.chat.attachments.listInAppDocuments
import com.mine.mio.feature.chat.attachments.listInAppImages
import com.mine.mio.core.domain.api.MioApi
import com.mine.mio.core.domain.repository.AttachmentRepository
import org.koin.compose.koinInject
import kotlinx.coroutines.CancellationException
import com.mine.mio.feature.chat.attachments.newCameraFile
import com.mine.mio.feature.chat.attachments.warmAttachmentMetadata
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import com.mine.mio.core.designsystem.component.MioModalBottomSheet

// 附件入口锚在胶囊：横向无焦点浮层；系统选择器与应用内文件选择沿用原选取流程。
@Composable
internal fun AttachSheet(
    show: Boolean,
    onPicked: (List<ChatMessagePart>) -> Unit,
    onDismiss: () -> Unit,
    hazeState: HazeState? = null,
) {
    val context = LocalContext.current
    val runtimeDeps = com.mine.mio.feature.chat.LocalChatRuntimeDeps.current
    val api = koinInject<MioApi>()
    val media = runtimeDeps.media ?: api.media.library
    val attachments = api.assets.attachments
    val nodeId = runtimeDeps.nodeFiles?.scopeNodeId ?: "local"
    val pickers = rememberAttachPickers(
        onPicked = onPicked,
        onDismiss = onDismiss,
        attachmentRepo = attachments,
        nodeId = nodeId,
    )
    val scope = rememberCoroutineScope()
    var showInApp by remember(nodeId) { mutableStateOf(false) }
    var inAppFiles by remember(nodeId) { mutableStateOf<List<InAppFile>>(emptyList()) }
    val latestShow by rememberUpdatedState(show)
    val latestNodeId by rememberUpdatedState(nodeId)
    LaunchedEffect(show) {
        if (!show) showInApp = false
    }
    AttachMenuPopup(
        expanded = show && !showInApp,
        onDismiss = onDismiss,
        hazeState = hazeState,
        onCamera = pickers.onCamera,
        onGallery = pickers.onGallery,
        onFile = pickers.onFile,
        onInApp = {
            val requestNodeId = nodeId
            scope.launch {
                val images = try {
                    listInAppImages(media)
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (e: Exception) {
                    MineLog.w("AttachSheet", "加载应用内图片列表失败", e)
                    emptyList()
                }
                val docs = try {
                    listInAppDocuments(attachments)
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (e: Exception) {
                    MineLog.w("AttachSheet", "加载应用内文档列表失败", e)
                    emptyList()
                }
                if (!latestShow || latestNodeId != requestNodeId) return@launch
                inAppFiles = images + docs
                showInApp = true
            }
        },
    )
    if (show && showInApp) {
        MioModalBottomSheet(
            onDismissRequest = { showInApp = false; onDismiss() },
            dragHandle = null,
        ) {
            com.mine.mio.feature.chat.component.InertSheetDragHandle()
            InAppFilesPicker(files = inAppFiles, onConfirm = { parts ->
                val requestNodeId = nodeId
                showInApp = false
                onDismiss()
                scope.launch {
                    withContext(Dispatchers.IO) { parts.forEach { warmAttachmentMetadata(it, requestNodeId) } }
                    if (latestNodeId == requestNodeId) onPicked(parts)
                }
            })
        }
    }
}

// 附件选取动作三件套（rememberAttachPickers 的返回载体）。
internal class AttachPickers(
    val onCamera: () -> Unit,
    val onGallery: () -> Unit,
    val onFile: () -> Unit,
)

// 附件选取三件套：相机 / 图库（仅图片多选）/ 文件（任意多选，图片自动归图片附件）。
// 选完立即读进待发目录并回调 onPicked 收弹窗；取消不收，弹窗保持；拍照失败当场丢弃待发文件。
@Composable
private fun rememberAttachPickers(
    onPicked: (List<ChatMessagePart>) -> Unit,
    onDismiss: () -> Unit,
    attachmentRepo: AttachmentRepository? = null,
    nodeId: String = "local",
): AttachPickers {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val latestNodeId by rememberUpdatedState(nodeId)
    // 相机：待发目录里的一个待写文件 → FileProvider 拉起系统相机 → 拍成即成为附件（无需再复制）
    var cameraSource by remember { mutableStateOf<File?>(null) }
    var pendingRequestNodeId by remember { mutableStateOf<String?>(null) }

    val takePictureLauncher =
        rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { success ->
            val src = cameraSource
            val requestNodeId = pendingRequestNodeId ?: latestNodeId
            cameraSource = null
            pendingRequestNodeId = null
            if (src == null) return@rememberLauncherForActivityResult
            scope.launch {
                if (latestNodeId != requestNodeId) {
                    discardPendingFile(context, src)
                    return@launch
                }
                // 只有真正拍到照片（success 且文件非空）才收回；取消/失败则当场丢弃待发文件并保持弹窗
                val part = if (success) cameraPart(src, requestNodeId) else null
                if (part != null && latestNodeId == requestNodeId) {
                    onPicked(listOf(part))
                    onDismiss()
                } else {
                    discardPendingFile(context, src)
                }
            }
        }
    // 相机启动：在待发目录里开一个待写文件 + FileProvider 拉起系统相机（lambda 先声明，供下方权限回调后置调用）
    val launchCamera: () -> Unit = {
        val file = newCameraFile(context)
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        cameraSource = file
        pendingRequestNodeId = nodeId
        takePictureLauncher.launch(uri)
    }
    // 相机权限：通过后再拉起相机
    val cameraPermissionLauncher =
        rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (granted) launchCamera()
        }
    // 图库：仅图片，多选
    val galleryLauncher =
        rememberLauncherForActivityResult(ActivityResultContracts.GetMultipleContents()) { uris ->
            val requestNodeId = pendingRequestNodeId ?: latestNodeId
            pendingRequestNodeId = null
            scope.launch {
                if (latestNodeId != requestNodeId) return@launch
                val parts = importContentUris(context, uris, attachmentRepo, requestNodeId)
                // 选到图才收回；直接返回（空列表）不收回，弹窗保持
                if (parts.isNotEmpty() && latestNodeId == requestNodeId) {
                    onPicked(parts)
                    onDismiss()
                }
            }
        }
    // 文件：任意类型多选；importContentUris 按 mime 自动甄别，选到图片即归为图片附件
    val fileLauncher =
        rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
            val requestNodeId = pendingRequestNodeId ?: latestNodeId
            pendingRequestNodeId = null
            scope.launch {
                if (latestNodeId != requestNodeId) return@launch
                val parts = importContentUris(context, uris, attachmentRepo, requestNodeId)
                // 选到文件才收回；直接返回（空列表）不收回，弹窗保持
                if (parts.isNotEmpty() && latestNodeId == requestNodeId) {
                    onPicked(parts)
                    onDismiss()
                }
            }
        }

    return AttachPickers(
        onCamera = {
            val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
                PackageManager.PERMISSION_GRANTED
            if (granted) launchCamera() else cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
        },
        onGallery = {
            pendingRequestNodeId = nodeId
            galleryLauncher.launch("image/*")
        },
        onFile = {
            pendingRequestNodeId = nodeId
            fileLauncher.launch(arrayOf("*/*"))
        },
    )
}
