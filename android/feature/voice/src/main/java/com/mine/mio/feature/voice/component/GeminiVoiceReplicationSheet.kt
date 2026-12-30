package com.mine.mio.feature.voice.component

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Text
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.mine.mio.core.audio.*
import com.mine.mio.core.designsystem.component.EditorTextField
import com.mine.mio.core.designsystem.component.MioButton
import com.mine.mio.core.designsystem.component.MioModalBottomSheet
import com.mine.mio.core.designsystem.component.MioTextButton
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.styleColors
import com.mine.mio.feature.voice.*

@Composable
internal fun GeminiVoiceReplicationSheet(state: GeminiLibraryState, library: GeminiVoiceLibrary) {
    val scope = rememberCoroutineScope()
    val draft = remember { VoiceSampleDraft(scope) }
    var name by remember { mutableStateOf("") }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_STOP) draft.stop() }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    val sheetState = rememberBottomSheetState(
        initialValue = SheetValue.Hidden,
        enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded),
    )
    MioModalBottomSheet(onDismissRequest = { library.dismiss(VoicePanel.Picker) }, sheetState = sheetState) {
        Column(Modifier.fillMaxWidth().imePadding().verticalScroll(rememberScrollState()).padding(Dimens.spacingL),
            verticalArrangement = Arrangement.spacedBy(Dimens.spacingM)) {
            Text("复刻音色", style = MaterialTheme.typography.titleLarge)
            EditorTextField(label = "音色名称", value = name, onValueChange = { if (!state.busy) name = it })
            Text("声音样本须为同一位成年人自然讲话的 10–30 秒录音。")
            SampleInput(VoiceSampleKind.Reference, draft, state.busy)
            Text("请由本人另行朗读授权声明")
            Text("我是此声音的拥有者并授权谷歌使用此声音创建语音合成模型")
            SampleInput(VoiceSampleKind.Consent, draft, state.busy)
            Text("提交会将两段录音发送到当前配置的服务。Google 项目需开通 Paid Tier 1 或以上。")
            val error = draft.error.ifBlank { state.error }
            if (error.isNotBlank()) Text(error, color = MaterialTheme.styleColors.colorScheme.error)
            MioButton(
                enabled = !state.busy && draft.active == null && name.isNotBlank() && draft.sample != null && draft.consent != null,
                onClick = { draft.error = ""; library.replicate(name.trim(), requireNotNull(draft.sample), requireNotNull(draft.consent)) },
            ) { Text(if (state.busy) "正在复刻…" else "复刻并使用") }
        }
    }
}

@Composable
private fun SampleInput(kind: VoiceSampleKind, draft: VoiceSampleDraft, busy: Boolean) {
    val context = LocalContext.current
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) draft.import(kind) { decodeVoiceSample(context, uri, kind) }
    }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { allowed ->
        if (allowed) draft.record(kind) else draft.error = "未获得录音权限，可选择音频文件"
    }
    val reference = kind == VoiceSampleKind.Reference
    val wav = if (reference) draft.sample else draft.consent
    val title = if (reference) "声音样本" else "授权录音"
    val enabled = !busy && draft.active == null
    val recording = draft.active == kind && draft.recording
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title)
            if (wav != null) Text("%.1f 秒".format((wav.size - VoiceSampleFormat.Header) / (2.0 * VoiceSampleFormat.Rate)),
                style = MaterialTheme.typography.bodySmall)
        }
        MioTextButton(enabled = enabled, onClick = { pick.launch(arrayOf("audio/*")) }) { Text("选文件") }
        MioTextButton(enabled = enabled || recording, onClick = {
            when {
                recording -> draft.stop()
                context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED -> draft.record(kind)
                else -> permission.launch(Manifest.permission.RECORD_AUDIO)
            }
        }) { Text(if (recording) "停止" else "录音") }
    }
}
