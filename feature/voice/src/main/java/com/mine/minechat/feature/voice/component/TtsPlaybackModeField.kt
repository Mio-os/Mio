package com.mine.minechat.feature.voice.component

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import com.mine.minechat.core.designsystem.component.OptionPickerItem
import com.mine.minechat.core.designsystem.component.ReadOnlyFieldRow
import com.mine.minechat.core.designsystem.component.SingleOptionPickerDialog
import com.mine.minechat.core.model.TtsPlaybackMode
import com.mine.minechat.feature.voice.R

@Composable
internal fun TtsPlaybackModeField(mode: TtsPlaybackMode, onSelect: (TtsPlaybackMode) -> Unit) {
    var showModes by remember { mutableStateOf(false) }
    val title = stringResource(R.string.voice_tts_playback_mode)
    val batch = stringResource(R.string.voice_tts_playback_batch)
    val streaming = stringResource(R.string.voice_tts_playback_streaming)
    ReadOnlyFieldRow(
        label = title,
        value = if (mode == TtsPlaybackMode.Streaming) streaming else batch,
        onClick = { showModes = true },
    )
    if (showModes) {
        SingleOptionPickerDialog(
            title = title,
            options = listOf(
                OptionPickerItem(id = TtsPlaybackMode.Batch.name, label = batch),
                OptionPickerItem(id = TtsPlaybackMode.Streaming.name, label = streaming),
            ),
            selectedId = mode.name,
            onSelect = { onSelect(TtsPlaybackMode.valueOf(it)) },
            onDismiss = { showModes = false },
        )
    }
}
