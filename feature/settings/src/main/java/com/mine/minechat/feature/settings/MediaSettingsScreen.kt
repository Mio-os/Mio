package com.mine.minechat.feature.settings

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.tooling.preview.Preview
import com.mine.minechat.core.designsystem.component.SettingsPage
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.domain.repository.MediaRepository
import com.mine.minechat.core.domain.repository.MediaSettings
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.koin.compose.koinInject

@Composable
fun MediaSettingsRouteContent(onBack: () -> Unit, repository: MediaRepository = koinInject()) {
    val settings by repository.settings.collectAsState()
    val scope = rememberCoroutineScope()
    var working by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<Boolean?>(null) }
    fun perform(action: suspend () -> Unit) {
        if (working) return
        working = true
        scope.launch {
            try {
                action()
                result = true
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                result = false
            } finally {
                working = false
            }
        }
    }
    MediaSettingsScreen(settings, working, result, onBack,
        onConnectR2 = { endpoint, bucket, accessKey, secret ->
            perform { repository.connectR2(endpoint, bucket, accessKey, secret) }
        },
        onPair = { endpoint, code -> perform { repository.pair(endpoint, code) } },
        onCloudOutput = { enabled -> perform { repository.setCloudOutput(enabled) } },
        onOutbound = { endpoint, model -> perform { repository.setOutbound(endpoint, model) } },
    )
}

@Composable
private fun MediaSettingsScreen(
    settings: MediaSettings,
    working: Boolean,
    result: Boolean?,
    onBack: () -> Unit,
    onConnectR2: (String, String, String, String) -> Unit,
    onPair: (String, String) -> Unit,
    onCloudOutput: (Boolean) -> Unit,
    onOutbound: (String, String) -> Unit,
) {
    var gateway by remember(settings.gateway) { mutableStateOf(settings.gateway) }
    var code by remember { mutableStateOf("") }
    SettingsPage(title = stringResource(R.string.settings_media_title), onBack = onBack) {
        R2MediaSettings(settings, working, onConnectR2)
        OutlinedTextField(gateway, { gateway = it }, Modifier.fillMaxWidth(), singleLine = true,
            enabled = !working, label = { Text(stringResource(R.string.settings_media_gateway)) })
        OutlinedTextField(code, { code = it }, Modifier.fillMaxWidth(), singleLine = true,
            enabled = !working, visualTransformation = PasswordVisualTransformation(),
            label = { Text(stringResource(R.string.settings_media_code)) })
        Button(onClick = { onPair(gateway, code); code = "" },
            enabled = !working && gateway.isNotBlank() && code.isNotBlank()) {
            Text(stringResource(R.string.settings_media_pair))
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.settings_media_cloud_output), Modifier.weight(1f))
            Switch(settings.cloudOutput, onCloudOutput, enabled = !working && (settings.gateway.isNotBlank() || settings.r2Bucket.isNotBlank()))
        }
        OutboundMediaSettings(settings, working, onOutbound)
        result?.let {
            Text(stringResource(if (it) R.string.settings_media_success else R.string.settings_media_failed))
        }
    }
}

@Preview
@Composable
private fun MediaSettingsPreview() {
    MineChatTheme { MediaSettingsScreen(MediaSettings(), false, null, {}, { _, _, _, _ -> }, { _, _ -> }, {}, { _, _ -> }) }
}

@Composable
private fun OutboundMediaSettings(settings: MediaSettings, working: Boolean, onSave: (String, String) -> Unit) {
    var endpoint by remember(settings.outboundEndpoint) { mutableStateOf(settings.outboundEndpoint) }
    var model by remember(settings.outboundModel) { mutableStateOf(settings.outboundModel) }
    Text(stringResource(R.string.settings_media_outbound_consent))
    OutlinedTextField(endpoint, { endpoint = it }, Modifier.fillMaxWidth(),
        label = { Text(stringResource(R.string.settings_media_outbound_endpoint)) }, singleLine = true)
    OutlinedTextField(model, { model = it }, Modifier.fillMaxWidth(),
        label = { Text(stringResource(R.string.settings_media_outbound_model)) }, singleLine = true)
    Button(enabled = !working, onClick = { onSave(endpoint, model) }) {
        Text(stringResource(R.string.settings_media_outbound_apply))
    }
}
