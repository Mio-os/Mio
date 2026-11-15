package com.mine.minechat.feature.settings

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.PasswordVisualTransformation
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
    OutlinedTextField(endpoint, { endpoint = it }, Modifier.fillMaxWidth(), enabled = !working,
        singleLine = true, label = { Text(stringResource(R.string.settings_media_r2_endpoint)) })
    OutlinedTextField(bucket, { bucket = it }, Modifier.fillMaxWidth(), enabled = !working,
        singleLine = true, label = { Text(stringResource(R.string.settings_media_r2_bucket)) })
    OutlinedTextField(accessKey, { accessKey = it }, Modifier.fillMaxWidth(), enabled = !working,
        singleLine = true, label = { Text(stringResource(R.string.settings_media_r2_access)) })
    OutlinedTextField(secret, { secret = it }, Modifier.fillMaxWidth(), enabled = !working,
        singleLine = true, visualTransformation = PasswordVisualTransformation(),
        label = { Text(stringResource(R.string.settings_media_r2_secret)) })
    Button(enabled = !working && listOf(endpoint, bucket, accessKey, secret).all(String::isNotBlank),
        onClick = { onConnect(endpoint, bucket, accessKey, secret) }) {
        Text(stringResource(R.string.settings_media_r2_connect))
    }
    if (settings.r2Bucket.isNotEmpty()) {
        Text(stringResource(R.string.settings_media_r2_active, settings.r2Bucket))
    }
}
