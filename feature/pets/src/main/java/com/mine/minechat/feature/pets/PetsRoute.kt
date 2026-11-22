package com.mine.minechat.feature.pets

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
import androidx.compose.ui.unit.Dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.minechat.core.designsystem.component.ConfirmDialog
import com.mine.minechat.core.designsystem.component.LocalNavForeground
import com.mine.minechat.feature.pets.overlay.PetOverlayController
import com.mine.minechat.feature.pets.overlay.PetOverlayPhase
import com.mine.minechat.feature.pets.runtime.PetRuntime
import org.koin.compose.koinInject

@Composable
fun PetsRoute(bottomInset: Dp, tabVisible: Boolean, onModels: () -> Unit, onConfig: () -> Unit) {
    val configuration = koinInject<PetConfiguration>()
    val overlay = koinInject<PetOverlayController>()
    koinInject<PetRuntime>() // 确保双宿主运行时已挂载至 controller
    val catalog by configuration.catalog.collectAsStateWithLifecycle()
    val status by overlay.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val foreground = tabVisible && LocalNavForeground.current
    val launchKey = catalog.launchKey()
    var askPermission by rememberSaveable { mutableStateOf(false) }
    var requestedKey by rememberSaveable { mutableStateOf<String?>(null) }
    var returned by rememberSaveable { mutableStateOf(false) }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { returned = true }

    LaunchedEffect(returned, foreground, catalog.loaded, launchKey) {
        if (!returned || !catalog.loaded) return@LaunchedEffect
        if (shouldResumePetStart(requestedKey, launchKey, foreground, Settings.canDrawOverlays(context))) {
            overlay.start()
        }
        requestedKey = null
        returned = false
    }

    PetsScreen(catalog, status, bottomInset, { if (foreground) onModels() }, { if (foreground) onConfig() }) {
        if (foreground) {
            val settings = catalog.settings
            when {
                status.phase == PetOverlayPhase.Running -> overlay.stop()
                !catalog.loaded -> Unit
                catalog.model == null -> onModels()
                launchKey == null || !settings.anyHostEnabled -> onConfig()
                settings.showOutsideApp && !Settings.canDrawOverlays(context) -> askPermission = true
                else -> overlay.start()
            }
        }
    }
    if (foreground && askPermission) {
        ConfirmDialog(
            title = "允许悬浮窗",
            message = "已开启应用外显示，请允许 MineChat 显示在其他应用上层。",
            confirmLabel = "去授权",
            onDismiss = { askPermission = false },
            onConfirm = {
                askPermission = false
                requestedKey = launchKey
                if (requestedKey != null) {
                    try {
                        permission.launch(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${context.packageName}")))
                    } catch (_: ActivityNotFoundException) {
                        requestedKey = null
                        overlay.reportFailure("系统未提供悬浮窗授权页")
                    }
                }
            },
        )
    }
}
