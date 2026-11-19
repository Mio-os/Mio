package com.mine.minechat.feature.settings

import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import com.mine.minechat.core.designsystem.component.SettingsTabsPage
import com.mine.minechat.core.designsystem.icon.AppIcons
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.model.VoiceKind

internal const val ProviderHubVisibleTabs = 3

enum class ProviderHubTab(val title: Int, val addLabel: Int) {
    GENERAL(R.string.provider_tab_general, R.string.provider_add_general),
    IMAGE(R.string.provider_tab_image, R.string.provider_add_image),
    ASR(R.string.provider_tab_asr, R.string.provider_add_asr),
    TTS(R.string.provider_tab_tts, R.string.provider_add_tts),
    VIDEO(R.string.provider_tab_video, R.string.provider_add_video);

    internal fun create(general: () -> Unit, image: () -> Unit, voice: (VoiceKind) -> Unit, video: () -> Unit) = when (this) {
        GENERAL -> general()
        IMAGE -> image()
        VIDEO -> video()
        ASR -> voice(VoiceKind.ASR)
        TTS -> voice(VoiceKind.TTS)
    }
}

@Composable
fun ProviderHubScreen(
    onBack: () -> Unit,
    onAddGeneral: () -> Unit,
    onAddImage: () -> Unit,
    onAddVoice: (VoiceKind) -> Unit,
    onAddVideo: () -> Unit,
    content: @Composable (ProviderHubTab) -> Unit,
) {
    var selected by rememberSaveable { mutableStateOf(ProviderHubTab.GENERAL) }
    val tabs = ProviderHubTab.entries
    SettingsTabsPage(
        title = stringResource(R.string.settings_provider),
        onBack = onBack,
        tabs = tabs.map { stringResource(it.title) },
        maxVisibleTabs = ProviderHubVisibleTabs,
        selectedTab = selected.ordinal,
        onTabSelect = { selected = tabs[it] },
        topBarActions = {
            IconButton(onClick = { selected.create(onAddGeneral, onAddImage, onAddVoice, onAddVideo) }) {
                Icon(AppIcons.Add, stringResource(selected.addLabel), Modifier.size(Dimens.iconMedium))
            }
        },
    ) { page -> content(tabs[page]) }
}

@Preview
@Composable
private fun ProviderHubPreview() = MineChatTheme { ProviderHubScreen({}, {}, {}, {}, {}) {} }
