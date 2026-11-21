package com.mine.minechat.feature.settings

import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.PasswordVisualTransformation
import com.mine.minechat.core.designsystem.component.EditorTextField
import com.mine.minechat.core.domain.repository.MediaSettings

@Composable
internal fun R2MediaSettings(
    settings: MediaSettings,
    working: Boolean,
    onConnect: (String, String, String, String) -> Unit,
) {
    var endpoint by remember(settings.r2Endpoint) { mutableStateOf(settings.r2Endpoint) }
    var bucket by remember(settings.r2Bucket) { mutableStateOf(settings.r2Bucket) }
    var accessKey by remember { mutableStateOf("") }
    var secret by remember { mutableStateOf("") }
    Text(stringResource(R.string.settings_media_r2_title))
    EditorTextField(
        label = stringResource(R.string.settings_media_r2_endpoint),
        value = endpoint,
        onValueChange = { endpoint = it },
        enabled = !working,
    )
    EditorTextField(
        label = stringResource(R.string.settings_media_r2_bucket),
        value = bucket,
        onValueChange = { bucket = it },
        enabled = !working,
    )
    EditorTextField(
        label = stringResource(R.string.settings_media_r2_access),
        value = accessKey,
        onValueChange = { accessKey = it },
        enabled = !working,
    )
    EditorTextField(
        label = stringResource(R.string.settings_media_r2_secret),
        value = secret,
        onValueChange = { secret = it },
        enabled = !working,
        visualTransformation = PasswordVisualTransformation(),
    )
    Button(enabled = !working && listOf(endpoint, bucket, accessKey, secret).all(String::isNotBlank),
        onClick = { onConnect(endpoint, bucket, accessKey, secret) }) {
        Text(stringResource(R.string.settings_media_r2_connect))
    }
    if (settings.r2Bucket.isNotEmpty()) {
        Text(stringResource(R.string.settings_media_r2_active, settings.r2Bucket))
    }
}
