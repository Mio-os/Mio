package com.mine.mio.navigation

import androidx.navigation3.runtime.EntryProviderScope
import androidx.navigation3.runtime.NavBackStack
import androidx.navigation3.runtime.NavKey
import com.mine.mio.feature.preset.PresetDetailScreen
import com.mine.mio.feature.preset.PresetEntryScreen
import com.mine.mio.feature.preset.navigation.PresetDetailRoute
import com.mine.mio.feature.preset.navigation.PresetEntryRoute
import com.mine.mio.feature.regex.RegexDetailScreen
import com.mine.mio.feature.regex.RegexScreen
import com.mine.mio.feature.regex.navigation.RegexDetailRoute
import com.mine.mio.feature.regex.navigation.RegexRoute

// 预设与显示正则详情/编辑页导航装配（列表均由 PromptInjectionScreen 统一承载）。
internal fun EntryProviderScope<NavKey>.tavernEntries(
    backStack: NavBackStack<NavKey>,
    slots: DetailSnapshotSlots,
) {
    entry<PresetDetailRoute> { key ->
        PresetDetailScreen(
            presetId = key.presetId,
            fallback = slots.preset.value,
            onBack = { backStack.removeLastOrNull() },
            onEntryClick = { entry ->
                slots.presetEntry.value = entry
                backStack.add(PresetEntryRoute(presetId = key.presetId, entryIndex = entry.entryIndex))
            },
        )
    }
    entry<PresetEntryRoute> { key ->
        PresetEntryScreen(
            presetId = key.presetId,
            entryIndex = key.entryIndex,
            fallback = slots.presetEntry.value,
            onBack = { backStack.removeLastOrNull() },
        )
    }
    entry<RegexRoute> { key ->
        RegexScreen(
            ownerAssistantId = key.ownerAssistantId,
            groupId = key.groupId,
            onBack = { backStack.removeLastOrNull() },
            onScriptClick = { script ->
                slots.regexScript.value = script.takeIf { it.id.isNotBlank() }
                backStack.add(
                    RegexDetailRoute(
                        scriptId = script.id,
                        ownerAssistantId = script.ownerAssistantId,
                        groupId = script.groupId,
                        initialName = if (script.id.isBlank()) script.name else "",
                    ),
                )
            },
        )
    }
    entry<RegexDetailRoute> { key ->
        RegexDetailScreen(
            scriptId = key.scriptId,
            ownerAssistantId = key.ownerAssistantId,
            groupId = key.groupId,
            initialName = key.initialName,
            fallback = slots.regexScript.value?.takeIf { key.scriptId.isNotBlank() && it.id == key.scriptId },
            onBack = { backStack.removeLastOrNull() },
        )
    }
}
