package com.mine.minechat.navigation

import androidx.navigation3.runtime.EntryProviderScope
import androidx.navigation3.runtime.NavBackStack
import androidx.navigation3.runtime.NavKey
import com.mine.minechat.feature.provider.ModelEditScreen
import com.mine.minechat.feature.provider.ProviderDetailScreen
import com.mine.minechat.feature.provider.ProviderScreen
import com.mine.minechat.feature.provider.navigation.ModelEditRoute
import com.mine.minechat.feature.provider.navigation.ProviderDetailRoute
import com.mine.minechat.feature.provider.navigation.ProviderRoute

// 提供商家族 entry 装配（列表 → 详情 → 模型编辑；自 SettingsNavEntries 拆出守 300 行硬门）。
// 快照槽：列表/模型页点击先写值再 push，entry 读值送屏——转场首帧即终态（DetailSnapshotSlots）。
internal fun EntryProviderScope<NavKey>.providerEntries(
    backStack: NavBackStack<NavKey>,
    slots: DetailSnapshotSlots,
) {
    entry<ProviderRoute> {
        ProviderScreen(
            frame = { actions, general ->
                com.mine.minechat.feature.settings.ProviderHubScreen(
                    onBack = { backStack.removeLastOrNull() }, generalActions = actions, general = general,
                    images = { com.mine.minechat.feature.imagegen.AdvancedImageProfilesScreen(onEdit = { id -> backStack.add(com.mine.minechat.feature.imagegen.ImageProfileEditRoute(id)) }) },
                    onVoice = { backStack.add(com.mine.minechat.feature.voice.navigation.VoiceRoute) },
                )
            },
            onProviderClick = { provider ->
                slots.provider.value = provider
                backStack.add(ProviderDetailRoute(providerId = provider.id))
            },
        )
    }
    entry<com.mine.minechat.feature.imagegen.ImageProfileEditRoute> { key ->
        com.mine.minechat.feature.imagegen.AdvancedImageProfileEditScreen(key.id, onBack = { backStack.removeLastOrNull() })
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
