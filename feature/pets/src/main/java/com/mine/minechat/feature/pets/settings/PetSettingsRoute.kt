package com.mine.minechat.feature.pets.settings

import android.content.ClipData
import android.content.ClipboardManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation3.runtime.NavKey
import kotlinx.serialization.Serializable
import org.koin.compose.viewmodel.koinViewModel

@Serializable
data class PetSettingsDestination(val focusMissing: Boolean = false) : NavKey

@Composable
fun PetSettingsRoute(focusMissing: Boolean, onBack: () -> Unit) {
    val settings = koinViewModel<PetSettingsViewModel>()
    val state by settings.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let(settings::import)
    }
    PetSettingsScreen(
        state = state,
        focusMissing = focusMissing,
        actions = PetSettingsActions(
            back = onBack,
            import = { picker.launch(PetZipTypes) },
            selectModel = settings::selectModel,
            selectAssistant = settings::selectAssistant,
            selectSession = settings::selectSession,
            save = settings::save,
            copyCode = { code ->
                context.getSystemService(ClipboardManager::class.java)
                    ?.setPrimaryClip(ClipData.newPlainText("桌宠绑定码", code))
            },
        ),
    )
}

private val PetZipTypes = arrayOf("application/zip", "application/x-zip-compressed", "application/octet-stream")
