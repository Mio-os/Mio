package com.mine.mio.navigation

import androidx.navigation3.runtime.EntryProviderScope
import androidx.navigation3.runtime.NavBackStack
import androidx.navigation3.runtime.NavKey
import com.mine.mio.core.model.VoiceKind
import com.mine.mio.core.model.VoiceProfile
import com.mine.mio.feature.imagegen.AdvancedImageProfileEditScreen
import com.mine.mio.feature.videogen.VideoProfileEditScreen
import com.mine.mio.feature.imagegen.AdvancedImageProfilesScreen
import com.mine.mio.feature.videogen.VideoProfilesScreen
import com.mine.mio.feature.imagegen.ImageProfileEditRoute
import com.mine.mio.feature.videogen.VideoProfileEditRoute
import com.mine.mio.feature.imagegen.ImageProfileTemplateDialog
import com.mine.mio.feature.videogen.VideoProfileTemplateDialog
import com.mine.mio.feature.imagegen.AdvancedImageProfilesViewModel
import com.mine.mio.feature.videogen.VideoProfilesViewModel
import com.mine.mio.feature.provider.ModelEditScreen
import com.mine.mio.feature.provider.ProviderDetailScreen
import com.mine.mio.feature.provider.ProviderScreen
import com.mine.mio.feature.provider.ProviderViewModel
import com.mine.mio.feature.provider.navigation.ModelEditRoute
import com.mine.mio.feature.provider.navigation.ProviderDetailRoute
import com.mine.mio.feature.provider.navigation.ProviderRoute
import com.mine.mio.feature.settings.ProviderHubScreen
import com.mine.mio.feature.settings.ProviderHubTab
import com.mine.mio.feature.voice.VoiceDetailScreen
import com.mine.mio.feature.voice.VoiceProfileDialogs
import com.mine.mio.feature.voice.VoiceScreen
import com.mine.mio.feature.voice.VoiceViewModel
import com.mine.mio.feature.voice.navigation.VoiceDetailRoute
import org.koin.androidx.compose.koinViewModel

// 提供商家族 entry 装配（列表 → 详情 → 模型编辑；自 SettingsNavEntries 拆出守 300 行硬门）。
// 快照槽：列表/模型页点击先写值再 push，entry 读值送屏——转场首帧即终态（DetailSnapshotSlots）。
internal fun EntryProviderScope<NavKey>.providerEntries(
    backStack: NavBackStack<NavKey>,
    slots: DetailSnapshotSlots,
) {
    entry<ProviderRoute> {
        val providers = koinViewModel<ProviderViewModel>()
        val voice = koinViewModel<VoiceViewModel>()
        val images = koinViewModel<AdvancedImageProfilesViewModel>()
        val videos = koinViewModel<VideoProfilesViewModel>()
        val openVoice: (VoiceProfile) -> Unit = { profile ->
            slots.voiceProfile.value = profile
            backStack.add(VoiceDetailRoute(profile.id))
        }
        ProviderHubScreen(
            onBack = { backStack.removeLastOrNull() },
            onAddGeneral = providers::onAddClick,
            onAddImage = images::openTemplates,
            onAddVideo = videos::openTemplates,
            onAddVoice = voice::onCreateClick,
        ) { tab ->
            when (tab) {
                ProviderHubTab.GENERAL -> ProviderScreen(providers) { provider ->
                    slots.provider.value = provider
                    backStack.add(ProviderDetailRoute(provider.id))
                }
                ProviderHubTab.IMAGE -> AdvancedImageProfilesScreen(onEdit = { backStack.add(ImageProfileEditRoute(it)) }, vm = images)
                ProviderHubTab.VIDEO -> VideoProfilesScreen(onEdit = { backStack.add(VideoProfileEditRoute(it)) }, vm = videos)
                ProviderHubTab.ASR -> VoiceScreen(VoiceKind.ASR, openVoice, voice)
                ProviderHubTab.TTS -> VoiceScreen(VoiceKind.TTS, openVoice, voice)
            }
        }
        VoiceProfileDialogs(voice, openVoice)
        ImageProfileTemplateDialog(images) { backStack.add(ImageProfileEditRoute(it)) }
        VideoProfileTemplateDialog(videos) { backStack.add(VideoProfileEditRoute(it)) }
    }
    entry<VoiceDetailRoute> { key ->
        VoiceDetailScreen(
            profileId = key.profileId,
            fallback = slots.voiceProfile.value,
            onBack = { backStack.removeLastOrNull() },
        )
    }
    entry<ImageProfileEditRoute> { key ->
        AdvancedImageProfileEditScreen(key, onBack = { backStack.removeLastOrNull() })
    }
    entry<VideoProfileEditRoute> { key ->
        VideoProfileEditScreen(key, onBack = { backStack.removeLastOrNull() })
    }
    entry<ProviderDetailRoute> { key ->
        ProviderDetailScreen(
            providerId = key.providerId,
            fallback = slots.provider.value,
            onBack = { backStack.removeLastOrNull() },
            onModelClick = { model ->
                slots.model.value = model
                backStack.add(ModelEditRoute(providerId = key.providerId, modelId = model.id))
            },
            onAddModelClick = {
                backStack.add(ModelEditRoute(providerId = key.providerId))
            },
        )
    }
    entry<ModelEditRoute> { key ->
        ModelEditScreen(
            providerId = key.providerId,
            modelId = key.modelId,
            fallback = slots.model.value,
            onBack = { backStack.removeLastOrNull() },
        )
    }
}
