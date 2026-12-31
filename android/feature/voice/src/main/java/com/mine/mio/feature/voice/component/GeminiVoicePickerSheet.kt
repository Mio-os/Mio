package com.mine.mio.feature.voice.component

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Text
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import com.mine.mio.core.designsystem.component.EntityOptionRow
import com.mine.mio.core.designsystem.component.MioIconButton
import com.mine.mio.core.designsystem.component.MioModalBottomSheet
import com.mine.mio.core.designsystem.component.MioTextButton
import com.mine.mio.core.designsystem.icon.LocalMioIconPack
import com.mine.mio.core.designsystem.icon.MioIconKey
import com.mine.mio.core.designsystem.theme.styleColors
import com.mine.mio.core.domain.repository.GeminiVoice
import com.mine.mio.core.model.VoiceProfile
import com.mine.mio.feature.voice.*
import com.mine.mio.core.designsystem.theme.mioIcons
import com.mine.mio.core.designsystem.theme.mioSpacing

@Composable
internal fun GeminiVoicePickerSheet(profile: VoiceProfile, state: GeminiLibraryState, library: GeminiVoiceLibrary) {
    val sheetState = rememberBottomSheetState(
        initialValue = SheetValue.Hidden,
        enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded),
    )
    MioModalBottomSheet(onDismissRequest = { library.dismiss(VoicePanel.Closed) }, sheetState = sheetState) {
        Column(Modifier.fillMaxWidth().padding(horizontal = MaterialTheme.mioSpacing.l)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("音色", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                MioIconButton(enabled = !state.busy && !state.needsRefresh && profile.apiKey.isNotBlank(),
                    onClick = { library.open(VoicePanel.Replication) }) {
                    Icon(LocalMioIconPack.current.resolve(MioIconKey.Add), "复刻音色", Modifier.size(MaterialTheme.mioIcons.lg))
                }
            }
            LazyColumn {
                item(key = "section_mine") {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("我的音色", Modifier.weight(1f))
                        MioTextButton(enabled = !state.busy, onClick = library::refresh) {
                            Text(if (state.busy) "处理中…" else "获取云端音色")
                        }
                    }
                    if (state.error.isNotEmpty()) Text(state.error, color = MaterialTheme.styleColors.colorScheme.error)
                    else if (state.needsRefresh) Text("请先获取云端音色，核对上次复刻结果")
                    if (state.complete && state.voices.isNullOrEmpty() && state.error.isEmpty() && !state.busy) {
                        Box(Modifier.fillMaxWidth().padding(MaterialTheme.mioSpacing.m), contentAlignment = Alignment.Center) { Text("暂无") }
                    }
                }
                items(state.voices.orEmpty(), key = { it.id }) { voice ->
                    val type = if (voice.type == "replicated") "复刻" else "设计"
                    EntityOptionRow(name = voice.displayName, subtitle = "$type · ${voice.id}",
                        selected = profile.voice == voice.id, onClick = { library.choose(voice) })
                }
                item(key = "section_prebuilt") { Text("预置音色", Modifier.padding(vertical = MaterialTheme.mioSpacing.s)) }
                items(profile.protocol.voiceChoices.keys.toList(), key = { it }) { name ->
                    EntityOptionRow(name = name, selected = profile.effectiveVoice == name,
                        onClick = { library.choose(GeminiVoice(name, name, "prebuilt")) })
                }
            }
        }
    }
}
