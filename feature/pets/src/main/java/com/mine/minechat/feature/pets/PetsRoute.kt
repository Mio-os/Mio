package com.mine.minechat.feature.pets

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.ViewModelStoreOwner
import com.mine.minechat.core.designsystem.component.LocalNavForeground
import com.mine.minechat.feature.pets.component.PetBindingPicker
import org.koin.compose.viewmodel.koinViewModel

@Composable
fun PetsRoute(bottomInset: Dp, tabVisible: Boolean, owner: ViewModelStoreOwner, onOpenSession: (String) -> Unit) {
    val viewModel = koinViewModel<PetsViewModel>(viewModelStoreOwner = owner)
    val state by viewModel.state.collectAsStateWithLifecycle()
    val foreground = tabVisible && LocalNavForeground.current
    val context = LocalContext.current
    var active by remember { mutableStateOf(false) }
    var selecting by remember { mutableStateOf(false) }
    var modelFailed by remember(state.model) { mutableStateOf(false) }
    val import = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let(viewModel::onImport)
    }
    val microphone = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) viewModel.onMicrophone() else viewModel.onError("需要麦克风权限才能录音")
    }
    LifecycleStartEffect(foreground, viewModel) {
        active = foreground
        viewModel.onPageVisible(foreground)
        onStopOrDispose {
            active = false
            viewModel.onPageVisible(false)
        }
    }
    BackHandler(foreground && state.controls.panelOpen && !selecting, onBack = viewModel::onClosePanel)
    PetsScreen(
        state = if (active && !modelFailed) state else state.copy(model = null),
        bottomInset = bottomInset,
        volume = { viewModel.volume },
        actions = PetsActions(
            open = viewModel::onOpenPanel, close = viewModel::onClosePanel, bind = { selecting = true },
            importModel = { import.launch(ZipMimeTypes) },
            onDraft = viewModel::onDraft, send = viewModel::onSend,
            microphone = {
                if (context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
                    viewModel.onMicrophone()
                } else {
                    microphone.launch(Manifest.permission.RECORD_AUDIO)
                }
            },
            listen = viewModel::onListen, autoSpeak = viewModel::onAutoSpeak,
            openSession = { state.catalog.session?.id?.let(onOpenSession) },
            modelError = {
                modelFailed = true
                viewModel.onError("模型无法显示，可重新导入 ZIP")
            },
        ),
    )
    if (selecting && foreground) {
        PetBindingPicker(state.catalog, viewModel::onBind) { selecting = false }
    }
}

private val ZipMimeTypes = arrayOf("application/zip", "application/x-zip-compressed", "application/octet-stream")
