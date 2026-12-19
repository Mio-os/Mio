package com.mine.mio.feature.settings

import android.content.Context
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.mio.core.designsystem.component.ConfirmDeleteDialog
import com.mine.mio.core.designsystem.component.SettingsPage
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.model.ChatBackgroundSettings
import com.mine.mio.feature.settings.component.BackgroundOpacityGroup
import com.mine.mio.feature.settings.component.BackgroundPickerDialog
import com.mine.mio.feature.settings.component.BackgroundPreviewCard
import com.mine.mio.feature.settings.component.BackgroundSettingsGroup
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.koin.androidx.compose.koinViewModel
import java.io.File

// 偏好·外观 → 聊天背景配置页：渐变背景开关 + 全局配置同款「聊天背景」绑定胶囊（短按切换/更改，长按删除回退纯色默认）+ 预览与透明度。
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

    val galleryLauncher = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) {
            scope.launch {
                copyBackgroundToInternal(context, uri)?.let(viewModel::onAddBackground)
            }
        }
    }

    SettingsBackgroundScreenContent(
        settings = uiState.chatBackground,
        onBack = onBack,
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
    onBack: () -> Unit,
    onGradientToggle: (Boolean) -> Unit,
    onBackgroundClick: () -> Unit,
    onBackgroundLongClick: () -> Unit,
    onOpacityChange: (Float) -> Unit,
) {
    SettingsPage(
        title = stringResource(R.string.settings_item_background),
        onBack = onBack,
    ) {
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

private const val MAX_BACKGROUND_IMAGE_BYTES = 20L * 1024L * 1024L

private suspend fun copyBackgroundToInternal(context: Context, uri: Uri): String? =
    withContext(Dispatchers.IO) {
        try {
            val dir = File(context.filesDir, "backgrounds").apply { if (!exists()) mkdirs() }
            val ext = when (context.contentResolver.getType(uri)) {
                "image/png" -> "png"
                "image/webp" -> "webp"
                "image/gif" -> "gif"
                else -> "jpg"
            }
            val target = File(dir, "bg_${System.currentTimeMillis()}.$ext")
            context.contentResolver.openInputStream(uri)?.use { input ->
                com.mine.mio.core.model.copyStreamBoundedToFile(input, target, MAX_BACKGROUND_IMAGE_BYTES, "背景图片")
            } ?: return@withContext null
            target.absolutePath
        } catch (ce: kotlinx.coroutines.CancellationException) {
            throw ce
        } catch (e: Exception) {
            com.mine.mio.core.model.log.MineLog.w("SettingsBackground", "复制背景图失败: uri=$uri", e)
            null
        }
    }

@Preview(showBackground = true)
@Composable
private fun SettingsBackgroundScreenPreview() {
    MioTheme {
        SettingsBackgroundScreenContent(
            settings = ChatBackgroundSettings(useGradientBackground = false),
            onBack = {},
            onGradientToggle = {},
            onBackgroundClick = {},
            onBackgroundLongClick = {},
            onOpacityChange = {},
        )
    }
}
