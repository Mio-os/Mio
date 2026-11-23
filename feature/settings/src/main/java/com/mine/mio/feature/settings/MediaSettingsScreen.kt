package com.mine.mio.feature.settings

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
import com.mine.mio.core.designsystem.component.AppSnackbarType
import com.mine.mio.core.designsystem.component.SettingsPage
import com.mine.mio.core.designsystem.component.rememberAppSnackbarState
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.domain.repository.MediaRepository
import com.mine.mio.core.domain.repository.MediaSettings
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.koin.compose.koinInject

@Composable
fun MediaSettingsRouteContent(onBack: () -> Unit, repository: MediaRepository = koinInject()) {
    val settings by repository.settings.collectAsStateWithLifecycle()
    val snackbar = rememberAppSnackbarState()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var activeAction by remember { mutableStateOf<MediaAction?>(null) }
    var r2Error by remember { mutableStateOf<String?>(null) }
    var gatewayError by remember { mutableStateOf<String?>(null) }

    fun perform(
        kind: MediaAction,
        successMessage: () -> String,
        onSuccess: () -> Unit = {},
        action: suspend () -> Unit,
    ) {
        if (activeAction != null) return
        activeAction = kind
        if (kind == MediaAction.ConnectR2) r2Error = null else gatewayError = null
        scope.launch {
            try {
                action()
                onSuccess()
                snackbar.show(successMessage(), AppSnackbarType.Success)
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (e: Exception) {
                val message = e.message?.takeIf(String::isNotBlank)
                    ?: context.getString(R.string.settings_media_failed)
                if (kind == MediaAction.ConnectR2) r2Error = message else gatewayError = message
                snackbar.show(message, AppSnackbarType.Error)
            } finally {
                activeAction = null
            }
        }
    }

    MediaSettingsScreen(
        settings = settings,
        activeAction = activeAction,
        r2Error = r2Error,
        gatewayError = gatewayError,
        onBack = onBack,
        onConnectR2 = { endpoint, bucket, accessKey, secret ->
            perform(
                MediaAction.ConnectR2,
                successMessage = { context.getString(R.string.settings_media_r2_connected, bucket.trim()) },
                onSuccess = { repository.settings.value.let { R2MediaDraft.onConnected(it.r2Endpoint, it.r2Bucket) } },
            ) { repository.connectR2(endpoint, bucket, accessKey, secret) }
        },
        onPair = { endpoint, code ->
            perform(MediaAction.PairGateway, { context.getString(R.string.settings_media_gateway_connected) }) {
                repository.pair(endpoint, code)
            }
        },
        onCloudOutput = { enabled ->
            perform(MediaAction.CloudOutput, { context.getString(R.string.settings_media_success) }) {
                repository.setCloudOutput(enabled)
            }
        },
        onTestConnection = {
            perform(MediaAction.TestConnection, { context.getString(R.string.settings_media_test_ok) }) {
                repository.testConnection()
            }
        },
    )
}

@Composable
internal fun MediaSettingsScreen(
    settings: MediaSettings,
    activeAction: MediaAction?,
    r2Error: String?,
    gatewayError: String?,
    onBack: () -> Unit,
    onConnectR2: (String, String, String, String) -> Unit,
    onPair: (String, String) -> Unit,
    onCloudOutput: (Boolean) -> Unit,
    onTestConnection: () -> Unit,
) {
    val working = activeAction != null
    var gateway by remember(settings.gateway) { mutableStateOf(settings.gateway) }
    var code by remember { mutableStateOf("") }
    SettingsPage(title = stringResource(R.string.settings_media_title), onBack = onBack) {
        R2MediaSettings(
            settings = settings,
            working = working,
            connecting = activeAction == MediaAction.ConnectR2,
            errorMessage = r2Error,
            onConnect = onConnectR2,
        )
        GatewayMediaSection(
            gateway = gateway,
            code = code,
            settings = settings,
            activeAction = activeAction,
            gatewayError = gatewayError,
            onGatewayChange = { gateway = it },
            onCodeChange = { code = it },
            onPair = { onPair(gateway, code); code = "" },
            onTestConnection = onTestConnection,
            onCloudOutput = onCloudOutput,
        )
    }
}

@Preview
@Composable
private fun MediaSettingsPreview() {
    MioTheme { MediaSettingsScreen(MediaSettings(), null, null, null, {}, { _, _, _, _ -> }, { _, _ -> }, {}, {}) }
}
