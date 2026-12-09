package com.mine.mio.feature.settings

import android.content.Context
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import com.mine.mio.core.designsystem.icon.AppIcons
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.model.ChatBackgroundSettings
import com.mine.mio.feature.settings.component.AddBackgroundDialog
import com.mine.mio.feature.settings.component.BackgroundGalleryGroup
import com.mine.mio.feature.settings.component.BackgroundGradientGroup
import com.mine.mio.feature.settings.component.BackgroundOpacityGroup
import com.mine.mio.feature.settings.component.BackgroundPreviewCard
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.koin.androidx.compose.koinViewModel
import java.io.File

// 偏好·外观 → 聊天背景配置页：动态渐变开关 + 多图添加/切换/删除 + 不透明度调节。
@Composable
fun SettingsBackgroundScreen(
    viewModel: SettingsViewModel = koinViewModel(),
    onBack: () -> Unit = {},
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var showAddDialog by remember { mutableStateOf(false) }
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
        onAddClick = { showAddDialog = true },
        onGradientToggle = viewModel::onGradientBackgroundToggle,
        onSelectBackground = viewModel::onSelectBackground,
        onRequestDelete = { pendingDeletePath = it },
        onOpacityChange = viewModel::onBackgroundOpacityChange,
    )

    if (showAddDialog) {
        AddBackgroundDialog(
            onPickPhoto = {
                showAddDialog = false
                galleryLauncher.launch("image/*")
            },
            onConfirmUrl = { url ->
                viewModel.onAddBackground(url)
                showAddDialog = false
            },
            onDismiss = { showAddDialog = false },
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
    onAddClick: () -> Unit,
    onGradientToggle: (Boolean) -> Unit,
    onSelectBackground: (String) -> Unit,
    onRequestDelete: (String) -> Unit,
    onOpacityChange: (Float) -> Unit,
) {
    SettingsPage(
        title = stringResource(R.string.settings_item_background),
        onBack = onBack,
        topBarActions = {
            IconButton(onClick = onAddClick) {
                Icon(
                    imageVector = AppIcons.Add,
                    contentDescription = stringResource(R.string.settings_background_add),
                )
            }
        },
    ) {
        BackgroundGradientGroup(
            checked = settings.useGradientBackground,
            onToggle = onGradientToggle,
        )
        BackgroundGalleryGroup(
            settings = settings,
            onSelectSolid = {
                onGradientToggle(false)
                onSelectBackground("")
            },
            onSelectImage = onSelectBackground,
            onDeleteImage = onRequestDelete,
            onAddClick = onAddClick,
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

private suspend fun copyBackgroundToInternal(context: Context, uri: Uri): String? =
    withContext(Dispatchers.IO) {
        runCatching {
            val dir = File(context.filesDir, "backgrounds").apply { if (!exists()) mkdirs() }
            val ext = when (context.contentResolver.getType(uri)) {
                "image/png" -> "png"
                "image/webp" -> "webp"
                "image/gif" -> "gif"
                else -> "jpg"
            }
            val target = File(dir, "bg_${System.currentTimeMillis()}.$ext")
            context.contentResolver.openInputStream(uri)?.use { input ->
                target.outputStream().use { output -> input.copyTo(output) }
            } ?: return@runCatching null
            target.absolutePath
        }.getOrNull()
    }

@Preview(showBackground = true)
@Composable
private fun SettingsBackgroundScreenPreview() {
    MioTheme {
        SettingsBackgroundScreenContent(
            settings = ChatBackgroundSettings(useGradientBackground = false),
            onBack = {},
            onAddClick = {},
            onGradientToggle = {},
            onSelectBackground = {},
            onRequestDelete = {},
            onOpacityChange = {},
        )
    }
}
