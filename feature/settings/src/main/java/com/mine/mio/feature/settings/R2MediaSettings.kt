package com.mine.mio.feature.settings

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.component.EditorTextField
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.textColors
import com.mine.mio.core.domain.repository.MediaSettings

private val ActionSpinnerSize = 16.dp
private val ActionSpinnerStroke = 2.dp

internal enum class MediaAction { ConnectR2, PairGateway, TestConnection, CloudOutput }

// 进程内草稿：返回设置页再进入时保留尚未连接成功的输入内容；连接成功后仅回填规范化端点/桶名并清掉明文密钥。
internal object R2MediaDraft {
    var endpoint by mutableStateOf("")
    var bucket by mutableStateOf("")
    var accessKey by mutableStateOf("")
    var secret by mutableStateOf("")

    fun seedIfBlank(savedEndpoint: String, savedBucket: String) {
        if (endpoint.isBlank() && savedEndpoint.isNotBlank()) endpoint = savedEndpoint
        if (bucket.isBlank() && savedBucket.isNotBlank()) bucket = savedBucket
    }

    fun onConnected(savedEndpoint: String, savedBucket: String) {
        endpoint = savedEndpoint
        bucket = savedBucket
        accessKey = ""
        secret = ""
    }

    fun clearForTest() {
        endpoint = ""
        bucket = ""
        accessKey = ""
        secret = ""
    }
}

@Composable
internal fun R2MediaSettings(
    settings: MediaSettings,
    working: Boolean,
    connecting: Boolean,
    errorMessage: String?,
    onConnect: (String, String, String, String) -> Unit,
) {
    LaunchedEffect(settings.r2Endpoint, settings.r2Bucket) {
        R2MediaDraft.seedIfBlank(settings.r2Endpoint, settings.r2Bucket)
    }
    Text(stringResource(R.string.settings_media_r2_title), style = MaterialTheme.typography.titleSmall)
    EditorTextField(
        label = stringResource(R.string.settings_media_r2_endpoint),
        value = R2MediaDraft.endpoint,
        onValueChange = { R2MediaDraft.endpoint = it },
        enabled = !working,
    )
    EditorTextField(
        label = stringResource(R.string.settings_media_r2_bucket),
        value = R2MediaDraft.bucket,
        onValueChange = { R2MediaDraft.bucket = it },
        enabled = !working,
    )
    EditorTextField(
        label = stringResource(R.string.settings_media_r2_access),
        value = R2MediaDraft.accessKey,
        onValueChange = { R2MediaDraft.accessKey = it },
        enabled = !working,
    )
    EditorTextField(
        label = stringResource(R.string.settings_media_r2_secret),
        value = R2MediaDraft.secret,
        onValueChange = { R2MediaDraft.secret = it },
        enabled = !working,
        visualTransformation = PasswordVisualTransformation(),
    )
    val canSubmit = !working && listOf(
        R2MediaDraft.endpoint,
        R2MediaDraft.bucket,
        R2MediaDraft.accessKey,
        R2MediaDraft.secret,
    ).all(String::isNotBlank)
    MediaActionButton(
        idleText = stringResource(R.string.settings_media_r2_connect),
        busyText = stringResource(R.string.settings_media_connecting),
        busy = connecting,
        enabled = canSubmit,
        onClick = { onConnect(R2MediaDraft.endpoint, R2MediaDraft.bucket, R2MediaDraft.accessKey, R2MediaDraft.secret) },
    )
    if (errorMessage != null) {
        Text(errorMessage, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.textColors.danger)
    }
    if (settings.r2Bucket.isNotEmpty()) {
        Text(
            text = stringResource(R.string.settings_media_r2_active, settings.r2Bucket),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.primary,
        )
    }
}

@Composable
internal fun GatewayMediaSection(
    gateway: String,
    code: String,
    settings: MediaSettings,
    activeAction: MediaAction?,
    gatewayError: String?,
    onGatewayChange: (String) -> Unit,
    onCodeChange: (String) -> Unit,
    onPair: () -> Unit,
    onTestConnection: () -> Unit,
    onCloudOutput: (Boolean) -> Unit,
) {
    val working = activeAction != null
    EditorTextField(
        label = stringResource(R.string.settings_media_gateway),
        value = gateway,
        onValueChange = onGatewayChange,
        enabled = !working,
    )
    EditorTextField(
        label = stringResource(R.string.settings_media_code),
        value = code,
        onValueChange = onCodeChange,
        enabled = !working,
        visualTransformation = PasswordVisualTransformation(),
    )
    MediaActionButton(
        idleText = stringResource(R.string.settings_media_pair),
        busyText = stringResource(R.string.settings_media_connecting),
        busy = activeAction == MediaAction.PairGateway,
        enabled = !working && gateway.isNotBlank() && code.isNotBlank(),
        onClick = onPair,
    )
    if (settings.connected) {
        MediaActionButton(
            idleText = stringResource(R.string.media_test_connection),
            busyText = stringResource(R.string.settings_media_testing),
            busy = activeAction == MediaAction.TestConnection,
            enabled = !working,
            onClick = onTestConnection,
        )
    }
    if (gatewayError != null) {
        Text(gatewayError, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.textColors.danger)
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(stringResource(R.string.media_store_cloud_copy), Modifier.weight(1f))
        Switch(settings.cloudOutput, onCloudOutput, enabled = !working && settings.connected)
    }
}

@Composable
internal fun MediaActionButton(
    idleText: String,
    busyText: String,
    busy: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    Button(onClick = onClick, enabled = enabled) {
        if (busy) {
            CircularProgressIndicator(modifier = Modifier.size(ActionSpinnerSize), strokeWidth = ActionSpinnerStroke)
            Spacer(Modifier.width(Dimens.spacingS))
            Text(busyText)
        } else {
            Text(idleText)
        }
    }
}
