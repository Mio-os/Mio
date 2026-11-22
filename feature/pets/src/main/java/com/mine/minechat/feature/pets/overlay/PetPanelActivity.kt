package com.mine.minechat.feature.pets.overlay

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.domain.repository.SettingsRepository
import com.mine.minechat.core.model.ColorMode
import com.mine.minechat.feature.pets.PetInteraction
import com.mine.minechat.feature.pets.PetsUiState
import com.mine.minechat.feature.pets.component.PetPanel
import com.mine.minechat.feature.pets.component.PetPanelActions
import org.koin.android.ext.android.inject

class PetPanelActivity : ComponentActivity() {
    private val interaction: PetInteraction by inject()
    private val overlay: PetOverlayController by inject()
    private val settings: SettingsRepository by inject()

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        if (!overlay.state.value.active) {
            finish()
            return
        }
        setContent {
            val theme by settings.themeSettings.collectAsStateWithLifecycle(settings.themeSettingsSnapshot())
            val dark = when (theme.colorMode) {
                ColorMode.System -> isSystemInDarkTheme()
                ColorMode.Dark -> true
                ColorMode.Light -> false
            }
            MineChatTheme(theme.themeId, dark, theme.dynamicColor, theme.customThemes) {
                PetPanelRoute(interaction, overlay, ::finish, ::openSession)
            }
        }
    }

    override fun onStart() {
        super.onStart()
        if (overlay.state.value.active) interaction.onPageVisible(true)
    }

    override fun onStop() {
        interaction.onPageVisible(false)
        super.onStop()
    }

    private fun openSession(id: String) {
        val target = Uri.Builder().scheme("minechat").authority("chat").appendPath(id).build()
        startActivity(Intent(Intent.ACTION_VIEW, target).setPackage(packageName).addFlags(
            Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP,
        ))
        finish()
    }
}

@Composable
private fun PetPanelRoute(
    interaction: PetInteraction,
    overlay: PetOverlayController,
    onClose: () -> Unit,
    onOpenSession: (String) -> Unit,
) {
    val state by interaction.state.collectAsStateWithLifecycle()
    val running by overlay.state.collectAsStateWithLifecycle()
    LaunchedEffect(running.active) { if (!running.active) onClose() }
    val context = LocalContext.current
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) interaction.onMicrophone() else interaction.onError("需要麦克风权限才能录音")
    }
    PetPanelScreen(
        state,
        PetPanelActions(
            close = onClose,
            onDraft = interaction::onDraft,
            send = interaction::onSend,
            microphone = {
                if (context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
                    interaction.onMicrophone()
                } else {
                    permission.launch(Manifest.permission.RECORD_AUDIO)
                }
            },
            listen = interaction::onListen,
            autoSpeak = interaction::onAutoSpeak,
            openSession = { state.catalog.session?.id?.let(onOpenSession) },
        ),
    )
}

@Composable
private fun PetPanelScreen(state: PetsUiState, actions: PetPanelActions) {
    Box(
        Modifier.fillMaxSize().safeDrawingPadding().padding(Dimens.pageSideInset),
        contentAlignment = Alignment.BottomCenter,
    ) {
        Box(Modifier.widthIn(max = PetPanelWidth).verticalScroll(rememberScrollState())) {
            PetPanel(state, actions)
        }
    }
}

private val PetPanelWidth = 520.dp

@Preview
@Composable
private fun PetPanelScreenPreview() {
    MineChatTheme { PetPanelScreen(PetsUiState(), PetPanelActions()) }
}
