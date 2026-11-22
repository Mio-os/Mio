package com.mine.minechat.feature.pets.component

import android.os.SystemClock
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import com.mine.minechat.core.audio.VoiceInputPhase
import com.mine.minechat.core.audio.VoiceInputState
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import kotlinx.coroutines.delay
import java.util.Locale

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
            if (state.isBusy || starting) TextButton(onClick = close) { Text("取消") }
            when (state.phase) {
                VoiceInputPhase.Recording -> Button(onClick = stop) { Text("结束录音") }
                VoiceInputPhase.Transcribing -> Unit
                VoiceInputPhase.Idle -> if (transcript != null) {
                    TextButton(onClick = start, enabled = !sending) { Text("重录") }
                    Button(onClick = send, enabled = !sending) { Text(if (sending) "发送中" else "发送") }
                } else if (!starting) {
                    Button(onClick = start) { Text(if (error != null) "重试" else "开始录音") }
                }
            }
        }
    }
}

@Preview
@Composable
private fun PetVoiceCardPreview() {
    MineChatTheme { PetVoiceCard(VoiceInputState(), null, false, "看一下今天的任务", false, {}, {}, {}, {}) }
}
