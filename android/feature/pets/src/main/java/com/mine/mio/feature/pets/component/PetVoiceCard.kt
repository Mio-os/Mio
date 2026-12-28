package com.mine.mio.feature.pets.component

import android.os.SystemClock
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import com.mine.mio.core.audio.VoiceInputPhase
import com.mine.mio.core.audio.VoiceInputState
import com.mine.mio.core.designsystem.theme.MioTheme
import kotlinx.coroutines.delay
import java.util.Locale
import com.mine.mio.core.designsystem.component.MioButton
import com.mine.mio.core.designsystem.component.MioTextButton

@Composable
internal fun PetVoiceCard(
    state: VoiceInputState,
    localError: String?,
    starting: Boolean,
    transcript: String?,
    sending: Boolean,
    start: () -> Unit,
    stop: () -> Unit,
    send: () -> Unit,
    close: () -> Unit,
) {
    val error = localError ?: state.error
    val seconds by produceState(0L, state.isRecording) {
        value = 0L
        if (state.isRecording) {
            val startTime = SystemClock.elapsedRealtime()
            while (true) {
                delay(1000)
                value = (SystemClock.elapsedRealtime() - startTime) / 1000
            }
        }
    }
    PetCard("语音输入", close) {
        val label = when (state.phase) {
            VoiceInputPhase.Recording -> "正在录音  " + String.format(Locale.ROOT, "%02d:%02d", seconds / 60, seconds % 60)
            VoiceInputPhase.Transcribing -> "正在转写"
            VoiceInputPhase.Idle -> error ?: if (starting) "正在打开麦克风" else null
        }
        label?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
        transcript?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            if (state.isBusy || starting) MioTextButton(onClick = close) { Text("取消") }
            when (state.phase) {
                VoiceInputPhase.Recording -> MioButton(onClick = stop) { Text("结束录音") }
                VoiceInputPhase.Transcribing -> Unit
                VoiceInputPhase.Idle -> if (transcript != null) {
                    MioTextButton(onClick = start, enabled = !sending) { Text("重录") }
                    MioButton(onClick = send, enabled = !sending) { Text(if (sending) "发送中" else "发送") }
                } else if (!starting) {
                    MioButton(onClick = start) { Text(if (error != null) "重试" else "开始录音") }
                }
            }
        }
    }
}

@Preview
@Composable
private fun PetVoiceCardPreview() {
    MioTheme { PetVoiceCard(VoiceInputState(), null, false, "看一下今天的任务", false, {}, {}, {}, {}) }
}
