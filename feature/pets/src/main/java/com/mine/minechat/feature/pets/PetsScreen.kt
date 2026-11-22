package com.mine.minechat.feature.pets

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.mine.minechat.core.audio.TtsPlaybackPhase
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.designsystem.theme.textColors
import com.mine.minechat.feature.pets.component.PetPanel
import com.mine.minechat.feature.pets.component.petRunStatus
import com.mine.minechat.feature.pets.model.PetTextureView

internal data class PetsActions(
    val open: () -> Unit = {},
    val close: () -> Unit = {},
    val bind: () -> Unit = {},
    val importModel: () -> Unit = {},
    val onDraft: (String) -> Unit = {},
    val send: () -> Unit = {},
    val microphone: () -> Unit = {},
    val listen: (PetReply) -> Unit = {},
    val autoSpeak: (Boolean) -> Unit = {},
    val openSession: () -> Unit = {},
    val modelError: () -> Unit = {},
)

@Composable
internal fun PetsScreen(state: PetsUiState, bottomInset: Dp, volume: () -> Float, actions: PetsActions) {
    Column(
        modifier = Modifier.fillMaxSize().statusBarsPadding().imePadding()
            .padding(
                start = Dimens.pageSideInset,
                end = Dimens.pageSideInset,
                top = Dimens.spacingL,
                bottom = bottomInset,
            ),
        verticalArrangement = Arrangement.spacedBy(Dimens.spacingXs),
    ) {
        PetHeader(state, actions)
        PetPageStatus(state)
        Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
            val model = state.model
            if (model != null) {
                key(model.manifest) {
                    Box(
                        Modifier.fillMaxSize().clickable(
                            onClickLabel = "打开小窗", role = Role.Button, onClick = actions.open,
                        ),
                    ) {
                        AndroidView(
                            factory = { PetTextureView(it, model, volume, actions.modelError) },
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                }
            } else if (!state.controls.panelOpen) {
                TextButton(onClick = actions.open) { Text("打开小窗") }
            }
        }
        AnimatedVisibility(state.controls.panelOpen) { PetPanel(state, actions) }
        state.error?.let {
            Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
        }
    }
}

@Composable
private fun PetHeader(state: PetsUiState, actions: PetsActions) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(
            text = "桌宠",
            modifier = Modifier.weight(1f),
            style = MaterialTheme.typography.headlineMedium,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.textColors.primary,
        )
        TextButton(onClick = actions.bind, enabled = state.catalog.loaded && !state.busy) { Text("绑定") }
        TextButton(onClick = actions.importModel, enabled = !state.controls.importing) {
            Text(if (state.controls.importing) "导入中" else "导入模型")
        }
    }
}

@Composable
private fun PetPageStatus(state: PetsUiState) {
    val voice = if (state.controls.panelOpen) null else when (state.playback.phase) {
        TtsPlaybackPhase.Idle -> null
        TtsPlaybackPhase.Loading -> "合成中"
        TtsPlaybackPhase.Playing -> "播报中"
    }
    val status = listOfNotNull(petRunStatus(state.tasks), voice).joinToString(" · ")
    if (status.isNotEmpty()) {
        Text(status, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.textColors.secondary)
    }
}

@Preview(showBackground = true)
@Composable
private fun PetsScreenPreview() {
    MineChatTheme {
        PetsScreen(PetsUiState(controls = PetsControls(panelOpen = true)), 0.dp, { 0f }, PetsActions())
    }
}
