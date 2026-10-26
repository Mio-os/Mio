package com.mine.minechat.feature.chat.composer

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import com.mine.minechat.core.designsystem.icon.AppIcons
import com.mine.minechat.core.model.ChatMessagePart
import com.mine.minechat.core.model.ProviderType
import com.mine.minechat.core.model.SessionConfig
import com.mine.minechat.feature.chat.R
import com.mine.minechat.feature.chat.attachments.cameraPart
import com.mine.minechat.feature.chat.attachments.discardPendingFile
import com.mine.minechat.feature.chat.attachments.importContentUris
import com.mine.minechat.feature.chat.attachments.newCameraFile
import kotlinx.coroutines.launch
import java.io.File

// 附件弹窗私有尺寸（集中声明，design/claude/ui-rules.md §3.7）
private val attachButtonIconHozPadding = 32.dp
private val attachButtonIconVerPadding = 16.dp
private val attachButtonLabelGap = 2.dp
private val attachButtonCornerRadius = 8.dp
private val attachSheetHozPadding = 16.dp
private val attachButtonGap = 16.dp
private val configSectionTopGap = 14.dp
private val attachSheetBottomSpace = 12.dp

/**
 * 输入胶囊弹窗 = **附件区 + 配置区**（配置区以后持续扩展，新配置项一律往下追加）：
 *  - 附件区（常用，恒在最上）：「拍照 / 图库 / 文件」三按钮，选取逻辑见 [rememberAttachPickers]；
 *  - 配置区（[ConfigSection]）：思考 / 工具并排 + 绑定整宽，三块紧凑单行块（各 48dp）。
 *    跳转型点击（绑定 / 工具去向选定 / 详细）先收弹窗再导航；思考档位直切不收弹窗（即时生效、连续调档不折腾）。
 */
@Composable
internal fun AttachSheet(
    show: Boolean,
    onPicked: (List<ChatMessagePart>) -> Unit,
    onDismiss: () -> Unit,
    /** 当前生效协议（思考配置按协议各存一份，见 [ConfigSection]）；null = 协议未知 ⇒ 页面按 OpenAI 兜底。 */
    providerType: ProviderType? = null,
    onThinkingSelect: (Int) -> Unit = {},
    onCompressParamsChange: (targetTokens: Int, keepPercent: Int) -> Unit = { _, _ -> },
    /** 采样（温度 / Top-p）：会话私有配置（2026-10-26），null = 关闭。 */
    onSamplingChange: (temperature: Float?, topP: Float?) -> Unit = { _, _ -> },
    onCompressNow: () -> Unit = {},
    onBindingClick: () -> Unit = {},
    onLocalToolsClick: () -> Unit = {},
    onMcpClick: () -> Unit = {},
    /** 会话记忆（2026-10-20）：收本弹窗再开会话记忆 sheet。 */
    onMemoryClick: () -> Unit = {},
    /** 子代理（T4）：收本弹窗再开子代理会话 sheet。 */
    onSubagentClick: () -> Unit = {},
    /** 生效配置快照（#47：会话 config 优先，新聊天态回退助手当前值；配置区值源）。 */
    effectiveConfig: SessionConfig? = null,
    /** 当前会话直接子会话数（子代理 tile 值）。 */
    subagentCount: Int = 0,
) {
    val pickers = rememberAttachPickers(onPicked = onPicked, onDismiss = onDismiss)

    if (show) {
        ModalBottomSheet(onDismissRequest = onDismiss) {
            // 附件区：常用操作，恒在最上方
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = attachSheetHozPadding),
                horizontalArrangement = Arrangement.spacedBy(attachButtonGap, Alignment.CenterHorizontally),
            ) {
                AttachButton(
                    icon = AppIcons.Composer_Camera,
                    label = stringResource(R.string.chat_attach_camera),
                    onClick = pickers.onCamera,
                )
                AttachButton(
                    icon = AppIcons.Composer_Image,
                    label = stringResource(R.string.chat_attach_gallery),
                    onClick = pickers.onGallery,
                )
                AttachButton(
                    icon = AppIcons.Composer_File,
                    label = stringResource(R.string.chat_attach_file),
                    onClick = pickers.onFile,
                )
            }
            // 配置区：附件区下方，新配置项一律往这里追加
            ConfigSection(
                config = effectiveConfig,
                providerType = providerType,
                onThinkingSelect = onThinkingSelect,
                onCompressParamsChange = onCompressParamsChange,
                onSamplingChange = onSamplingChange,
                // 与跳转型点击同款先收弹窗：压缩结果只有底部 Snackbar 一条回音，弹窗不关就挡着看不见
                onCompressNow = { onDismiss(); onCompressNow() },
                onBindingClick = { onDismiss(); onBindingClick() },
                onLocalToolsClick = { onDismiss(); onLocalToolsClick() },
                onMcpClick = { onDismiss(); onMcpClick() },
                onMemoryClick = { onDismiss(); onMemoryClick() },
                onSubagentClick = { onDismiss(); onSubagentClick() },
                subagentCount = subagentCount,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = attachSheetHozPadding)
                    .padding(top = configSectionTopGap),
            )
            Spacer(Modifier.navigationBarsPadding().height(attachSheetBottomSpace))
        }
    }
}

/** 附件选取动作三件套（[rememberAttachPickers] 的返回载体）。 */
private class AttachPickers(
    val onCamera: () -> Unit,
    val onGallery: () -> Unit,
    val onFile: () -> Unit,
)

/**
 * 附件选取三件套：相机（权限 → 待发文件 → 系统相机）/ 图库（图片多选）/ 文件（任意多选）。
 * 选完素材立即读进**待发目录**（cacheDir/pending，见 attachments/AttachmentFiles.kt 的两段式说明），
 * 按 mime 自动甄别为 Image / Document 回调 [onPicked] 并收弹窗；取消（空结果）不收，弹窗保持待手动下滑关闭。
 * 「文件」里选到图片也自动归为图片附件。
 * 拍照取消 / 拍摄失败：当场把已写出的待发文件丢掉，不留在磁盘上。
 */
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

/** 附件按钮：上方图标方框 + 下方文字，对齐 MR 的 BigIconTextButton。 */
@Composable
private fun AttachButton(icon: ImageVector, label: String, onClick: () -> Unit) {
    Column(
        modifier = Modifier
            .clip(RoundedCornerShape(attachButtonCornerRadius))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClick,
            )
            .wrapContentWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(attachButtonLabelGap),
    ) {
        // 背景对齐下方 ConfigTile：同用 surfaceBright、去掉 tonalElevation
        // （否则浅色叠 ~7% 主色微发暗、深色吃默认 surface #111318 比 surfaceBright #2F323B 暗一大截）
        Surface(color = MaterialTheme.colorScheme.surfaceBright, shape = RoundedCornerShape(attachButtonCornerRadius)) {
            Box(
                Modifier.padding(
                    horizontal = attachButtonIconHozPadding,
                    vertical = attachButtonIconVerPadding,
                ),
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        Text(text = label, style = MaterialTheme.typography.bodySmall)
    }
}
