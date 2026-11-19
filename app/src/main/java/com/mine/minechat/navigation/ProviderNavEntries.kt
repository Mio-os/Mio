package com.mine.minechat.navigation

import androidx.navigation3.runtime.EntryProviderScope
import androidx.navigation3.runtime.NavBackStack
import androidx.navigation3.runtime.NavKey
import com.mine.minechat.core.model.VoiceKind
import com.mine.minechat.core.model.VoiceProfile
import com.mine.minechat.feature.imagegen.AdvancedImageProfileEditScreen
import com.mine.minechat.feature.videogen.VideoProfileEditScreen
import com.mine.minechat.feature.imagegen.AdvancedImageProfilesScreen
import com.mine.minechat.feature.videogen.VideoProfilesScreen
import com.mine.minechat.feature.imagegen.ImageProfileEditRoute
import com.mine.minechat.feature.videogen.VideoProfileEditRoute
import com.mine.minechat.feature.imagegen.ImageProfileCreateRoute
import com.mine.minechat.feature.videogen.VideoProfileCreateRoute
import com.mine.minechat.feature.imagegen.ImageProfileTemplateDialog
import com.mine.minechat.feature.videogen.VideoProfileTemplateDialog
import com.mine.minechat.feature.imagegen.AdvancedImageProfilesViewModel
import com.mine.minechat.feature.videogen.VideoProfilesViewModel
import com.mine.minechat.feature.provider.ModelEditScreen
import com.mine.minechat.feature.provider.ProviderDetailScreen
import com.mine.minechat.feature.provider.ProviderScreen
import com.mine.minechat.feature.provider.ProviderViewModel
import com.mine.minechat.feature.provider.navigation.ModelEditRoute
import com.mine.minechat.feature.provider.navigation.ProviderDetailRoute
import com.mine.minechat.feature.provider.navigation.ProviderRoute
import com.mine.minechat.feature.settings.ProviderHubScreen
import com.mine.minechat.feature.settings.ProviderHubTab
import com.mine.minechat.feature.voice.VoiceDetailScreen
import com.mine.minechat.feature.voice.VoiceProfileDialogs
import com.mine.minechat.feature.voice.VoiceScreen
import com.mine.minechat.feature.voice.VoiceViewModel
import com.mine.minechat.feature.voice.navigation.VoiceDetailRoute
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
        ImageProfileTemplateDialog(images) { backStack.add(ImageProfileCreateRoute(it)) }
        VideoProfileTemplateDialog(videos) { backStack.add(VideoProfileCreateRoute(it)) }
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
    entry<ImageProfileCreateRoute> { key ->
        AdvancedImageProfileEditScreen(key, onBack = { backStack.removeLastOrNull() })
    }
    entry<VideoProfileEditRoute> { key ->
        VideoProfileEditScreen(key, onBack = { backStack.removeLastOrNull() })
    }
    entry<VideoProfileCreateRoute> { key ->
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
