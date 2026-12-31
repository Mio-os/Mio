package com.mine.mio.feature.pets.config

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.mio.core.designsystem.component.ConfirmDialog
import org.koin.compose.viewmodel.koinViewModel

@Composable
fun PetConfigRoute(onBack: () -> Unit) {
    val viewModel = koinViewModel<PetConfigViewModel>()
    val state by viewModel.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var askOverlayPermission by rememberSaveable { mutableStateOf(false) }
    var pendingEnableOutside by rememberSaveable { mutableStateOf(false) }
    var returnedFromSettings by rememberSaveable { mutableStateOf(false) }

    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        returnedFromSettings = true
    }

    LaunchedEffect(returnedFromSettings) {
        if (!returnedFromSettings) return@LaunchedEffect
        returnedFromSettings = false
        if (pendingEnableOutside && Settings.canDrawOverlays(context)) {
            viewModel.showOutsideApp(true)
        }
        pendingEnableOutside = false
    }

    PetConfigScreen(
        state = state,
        onBack = onBack,
        onBind = viewModel::bind,
        onSizePercent = viewModel::sizePercent,
        onAutoRoam = viewModel::autoRoam,
        onShowInApp = viewModel::showInApp,
        onShowOutsideApp = { enabled ->
            if (!enabled || Settings.canDrawOverlays(context)) {
                viewModel.showOutsideApp(enabled)
            } else {
                askOverlayPermission = true
            }
        },
        onBindTts = viewModel::bindTts,
        onAutoSpeak = viewModel::autoSpeak,
    )

    if (askOverlayPermission) {
        ConfirmDialog(
            title = "允许悬浮窗",
            message = "开启应用外显示需要允许 Mio 显示在其他应用上层。",
            confirmLabel = "去授权",
            onDismiss = { askOverlayPermission = false },
            onConfirm = {
                askOverlayPermission = false
                pendingEnableOutside = true
                try {
                    permissionLauncher.launch(
                        Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${context.packageName}")),
                    )
                } catch (_: ActivityNotFoundException) {
                    pendingEnableOutside = false
                }
            },
        )
    }
}
