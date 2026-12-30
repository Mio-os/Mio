package com.mine.mio.feature.settings

import android.content.Context
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.mio.core.designsystem.component.CardGroup
import com.mine.mio.core.designsystem.component.ConfirmDeleteDialog
import com.mine.mio.core.designsystem.component.SettingsPage
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.mio.core.designsystem.theme.styleColors
import com.mine.mio.core.model.ChatBackgroundSettings
import com.mine.mio.core.model.NodeBackground
import com.mine.mio.core.model.NodeBackgroundSlot
import com.mine.mio.feature.settings.component.BackgroundOpacityGroup
import com.mine.mio.feature.settings.component.BackgroundPickerDialog
import com.mine.mio.feature.settings.component.BackgroundPreviewCard
import com.mine.mio.feature.settings.component.BackgroundSettingsGroup
import com.mine.mio.feature.settings.component.BackgroundSourcePolicyGroup
import com.mine.mio.feature.settings.component.NodeBackgroundSettingsGroup
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.koin.androidx.compose.koinViewModel
import java.io.File

// 偏好·外观 → 聊天背景配置页：支持「跟随当前节点云端双槽壁纸」与「仅本机覆盖（含实况照片）」。
@Composable
fun SettingsBackgroundScreen(
    viewModel: SettingsViewModel = koinViewModel(),
    onBack: () -> Unit = {},
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var showPickerDialog by remember { mutableStateOf(false) }
    var pendingDeletePath by remember { mutableStateOf<String?>(null) }
    var pendingNodeSlotWire by rememberSaveable { mutableStateOf<String?>(null) }
    var pendingNodeId by rememberSaveable { mutableStateOf<String?>(null) }
    var localCopyError by remember { mutableStateOf<String?>(null) }

    val galleryLauncher = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        val slotWire = pendingNodeSlotWire
        val launchedNodeId = pendingNodeId
        pendingNodeSlotWire = null
        pendingNodeId = null
        val slot = NodeBackgroundSlot.entries.firstOrNull { it.wire == slotWire }
        if (uri != null) {
            localCopyError = null
            if (slot != null) {
                // 云端上传全流程托管至 ViewModelScope + applicationContext，旋转屏幕不中断且保证后台清理临时文件
                viewModel.onUploadNodeBackgroundUri(context, slot, uri, expectedNodeId = launchedNodeId)
            } else {
                scope.launch {
                    val copied = copyLocalBackgroundToFiles(context, uri)
                    if (copied == null) {
                        localCopyError = "读取所选图片失败（仅支持 16 MiB 以内的有效图片）"
                        return@launch
                    }
                    viewModel.onAddBackground(copied)
                }
            }
        }
    }

    val combinedError = localCopyError ?: uiState.nodeBackgroundError

    SettingsBackgroundScreenContent(
        settings = uiState.chatBackground,
        nodeBackground = uiState.nodeBackground,
        errorBanner = combinedError,
        onBack = onBack,
        onFollowNodeToggle = {
            localCopyError = null
            viewModel.onFollowNodeBackgroundToggle(it)
        },
        onNodeModeSelect = {
            localCopyError = null
            viewModel.onNodeBackgroundModeSelect(it)
        },
        onNodeUploadSlot = { slot ->
            localCopyError = null
            viewModel.clearNodeBackgroundError()
            pendingNodeSlotWire = slot.wire
            pendingNodeId = viewModel.currentActiveNodeId
            galleryLauncher.launch("image/*")
        },
        onNodeDeleteSlot = {
            localCopyError = null
            viewModel.onDeleteNodeBackground(it)
        },
        onNodeOpacityChange = viewModel::onNodeBackgroundOpacityChange,
        onNodeLockScreenToggle = viewModel::onNodeBackgroundLockScreenToggle,
        onGradientToggle = viewModel::onGradientBackgroundToggle,
        onBackgroundClick = { showPickerDialog = true },
        onBackgroundLongClick = {
            val active = uiState.chatBackground.activeBackground
            if (active.isNotBlank()) pendingDeletePath = active
        },
        onOpacityChange = viewModel::onBackgroundOpacityChange,
    )

    if (showPickerDialog) {
        BackgroundPickerDialog(
            settings = uiState.chatBackground,
            onSelectImage = { path ->
                viewModel.onSelectBackground(path)
                showPickerDialog = false
            },
            onDeleteImage = { path ->
                showPickerDialog = false
                pendingDeletePath = path
            },
            onPickPhoto = {
                showPickerDialog = false
                localCopyError = null
                pendingNodeSlotWire = null
                pendingNodeId = null
                galleryLauncher.launch("image/*")
            },
            onConfirmUrl = { url ->
                viewModel.onAddBackground(url)
                showPickerDialog = false
            },
            onDismiss = { showPickerDialog = false },
        )
    }

    pendingDeletePath?.let { target ->
        ConfirmDeleteDialog(
            title = stringResource(R.string.settings_background_remove_title),
            message = stringResource(R.string.settings_background_remove_confirm),
            onDismiss = { pendingDeletePath = null },
            onConfirm = {
                viewModel.onRemoveBackground(target)
                pendingDeletePath = null
            },
        )
    }
}

@Composable
private fun SettingsBackgroundScreenContent(
    settings: ChatBackgroundSettings,
    nodeBackground: NodeBackground,
    errorBanner: String?,
    onBack: () -> Unit,
    onFollowNodeToggle: (Boolean) -> Unit,
    onNodeModeSelect: (String) -> Unit,
    onNodeUploadSlot: (NodeBackgroundSlot) -> Unit,
    onNodeDeleteSlot: (NodeBackgroundSlot) -> Unit,
    onNodeOpacityChange: (Float) -> Unit,
    onNodeLockScreenToggle: (Boolean) -> Unit,
    onGradientToggle: (Boolean) -> Unit,
    onBackgroundClick: () -> Unit,
    onBackgroundLongClick: () -> Unit,
    onOpacityChange: (Float) -> Unit,
) {
    SettingsPage(
        title = stringResource(R.string.settings_item_background),
        onBack = onBack,
    ) {
        if (LocalSurfaceEngine.current.suspendsWallpaper) {
            CardGroup {
                item(
                    headlineContent = {
                        Text(text = "当前风格已暂挂背景显示")
                    },
                    supportingContent = {
                        Text(
                            text = "当前视觉风格为保持专属画布质感已暂挂自定义壁纸；已保存的云端与本机壁纸完好保留，切回常规风格后自动恢复。",
                            color = MaterialTheme.styleColors.colorScheme.onSurfaceVariant,
                        )
                    },
                )
            }
        }
        BackgroundSourcePolicyGroup(
            followNode = settings.followNodeBackground,
            onToggleFollowNode = onFollowNodeToggle,
        )
        if (!errorBanner.isNullOrBlank()) {
            CardGroup {
                item(
                    headlineContent = {
                        Text(text = errorBanner, color = MaterialTheme.styleColors.colorScheme.error)
                    },
                )
            }
        }
        if (settings.followNodeBackground) {
            NodeBackgroundSettingsGroup(
                nodeBg = nodeBackground,
                onSelectMode = onNodeModeSelect,
                onUploadSlot = onNodeUploadSlot,
                onDeleteSlot = onNodeDeleteSlot,
                onOpacityChange = onNodeOpacityChange,
                onToggleLockScreen = onNodeLockScreenToggle,
            )
        } else {
            BackgroundSettingsGroup(
                settings = settings,
                onGradientToggle = onGradientToggle,
                onBackgroundClick = onBackgroundClick,
                onBackgroundLongClick = onBackgroundLongClick,
            )
            if (!settings.useGradientBackground && settings.activeBackground.isNotBlank()) {
                BackgroundPreviewCard(background = settings.activeBackground)
                BackgroundOpacityGroup(
                    opacity = settings.backgroundOpacity,
                    onOpacityChange = onOpacityChange,
                )
            }
        }
    }
}

private const val MAX_BACKGROUND_IMAGE_BYTES = 16L * 1024L * 1024L

private suspend fun copyLocalBackgroundToFiles(
    context: Context,
    uri: Uri,
): String? = withContext(Dispatchers.IO) {
    val baseDir = File(context.filesDir, "backgrounds").apply { if (!exists()) mkdirs() }
    val ext = when (context.contentResolver.getType(uri)) {
        "image/png" -> "png"
        "image/webp" -> "webp"
        "image/gif" -> "gif"
        else -> "jpg"
    }
    val target = File(baseDir, "bg_${System.currentTimeMillis()}_${System.nanoTime()}.$ext")
    try {
        context.contentResolver.openInputStream(uri)?.use { input ->
            com.mine.mio.core.model.copyStreamBoundedToFile(input, target, MAX_BACKGROUND_IMAGE_BYTES, "背景图片")
        } ?: return@withContext null
        target.absolutePath
    } catch (ce: kotlinx.coroutines.CancellationException) {
        runCatching { target.delete() }
        throw ce
    } catch (e: Exception) {
        runCatching { target.delete() }
        com.mine.mio.core.model.log.MineLog.w("SettingsBackground", "复制背景图失败: uri=$uri", e)
        null
    }
}

@Preview(showBackground = true)
@Composable
private fun SettingsBackgroundScreenPreview() {
    MioTheme {
        SettingsBackgroundScreenContent(
            settings = ChatBackgroundSettings(useGradientBackground = false, followNodeBackground = true),
            nodeBackground = NodeBackground(),
            errorBanner = null,
            onBack = {},
            onFollowNodeToggle = {},
            onNodeModeSelect = {},
            onNodeUploadSlot = {},
            onNodeDeleteSlot = {},
            onNodeOpacityChange = {},
            onNodeLockScreenToggle = {},
            onGradientToggle = {},
            onBackgroundClick = {},
            onBackgroundLongClick = {},
            onOpacityChange = {},
        )
    }
}
