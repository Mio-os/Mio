package com.mine.minechat.feature.chat.composer

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import com.mine.minechat.core.model.ChatMessagePart
import com.mine.minechat.feature.chat.attachments.InAppFile
import com.mine.minechat.feature.chat.attachments.cameraPart
import com.mine.minechat.feature.chat.attachments.discardPendingFile
import com.mine.minechat.feature.chat.attachments.importContentUris
import com.mine.minechat.feature.chat.attachments.listInAppFiles
import com.mine.minechat.feature.chat.attachments.newCameraFile
import kotlinx.coroutines.launch
import java.io.File

// 附件短 sheet：主面四按钮（相机/图库/文件/应用内），选完即收；配置区已迁配置盒（锚定菜单 + 整页路由）。
// 应用内 = 复用选择器：同一 ModalBottomSheet 内主面 ↔ 选择器内容互换，进入时扫真相目录。
@Composable
internal fun AttachSheet(
    show: Boolean,
    onPicked: (List<ChatMessagePart>) -> Unit,
    onDismiss: () -> Unit,
) {
    val pickers = rememberAttachPickers(onPicked = onPicked, onDismiss = onDismiss)
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var showInApp by remember { mutableStateOf(false) }
    var inAppFiles by remember { mutableStateOf<List<InAppFile>>(emptyList()) }

    if (show) {
        // dragHandle = null：M3 默认把手的按压发亮/长按 tooltip/点按收面板随包装层整体退役（用户令），
        // 朴素把手作内容首元素补位（InertSheetDragHandle）
        ModalBottomSheet(
            onDismissRequest = { showInApp = false; onDismiss() },
            dragHandle = null,
        ) {
            com.mine.minechat.feature.chat.component.InertSheetDragHandle()
            if (showInApp) {
                InAppFilesPicker(
                    files = inAppFiles,
                    onConfirm = { parts ->
                        showInApp = false
                        onPicked(parts)
                        onDismiss()
                    },
                )
            } else {
                AttachSheetMain(
                    onCamera = pickers.onCamera,
                    onGallery = pickers.onGallery,
                    onFile = pickers.onFile,
                    onInApp = {
                        scope.launch {
                            inAppFiles = listInAppFiles(context)
                            showInApp = true
                        }
                    },
                )
            }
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
): AttachPickers {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    // 相机：待发目录里的一个待写文件 → FileProvider 拉起系统相机 → 拍成即成为附件（无需再复制）
    var cameraSource by remember { mutableStateOf<File?>(null) }

    val takePictureLauncher =
        rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { success ->
            val src = cameraSource
            cameraSource = null
            if (src == null) return@rememberLauncherForActivityResult
            scope.launch {
                // 只有真正拍到照片（success 且文件非空）才收回；取消/失败则当场丢弃待发文件并保持弹窗
                val part = if (success) cameraPart(src) else null
                if (part != null) {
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
            scope.launch {
                val parts = importContentUris(context, uris)
                // 选到图才收回；直接返回（空列表）不收回，弹窗保持
                if (parts.isNotEmpty()) {
                    onPicked(parts)
                    onDismiss()
                }
            }
        }
    // 文件：任意类型多选；importContentUris 按 mime 自动甄别，选到图片即归为图片附件
    val fileLauncher =
        rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
            scope.launch {
                val parts = importContentUris(context, uris)
                // 选到文件才收回；直接返回（空列表）不收回，弹窗保持
                if (parts.isNotEmpty()) {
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
        onGallery = { galleryLauncher.launch("image/*") },
        onFile = { fileLauncher.launch(arrayOf("*/*")) },
    )
}
