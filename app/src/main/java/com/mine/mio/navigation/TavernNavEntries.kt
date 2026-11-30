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
import com.mine.mio.feature.worldbook.WorldBookDetailScreen
import com.mine.mio.feature.worldbook.WorldBookEntryScreen
import com.mine.mio.feature.worldbook.navigation.WorldBookDetailRoute
import com.mine.mio.feature.worldbook.navigation.WorldBookEntryRoute

// 提示词工程层详情与编辑页导航装配（列表均由 PromptInjectionScreen 统一承载）。
internal fun EntryProviderScope<NavKey>.tavernEntries(
    backStack: NavBackStack<NavKey>,
    // 详情页首帧兜底快照槽：列表点击先写值再 push，对应 entry 读值送屏（首帧即终态）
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
            onNavigateToRegex = { presetId -> backStack.add(RegexRoute(presetId = presetId)) },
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
    entry<WorldBookDetailRoute> { key ->
        WorldBookDetailScreen(
            bookId = key.bookId,
            fallback = slots.worldBook.value,
            onBack = { backStack.removeLastOrNull() },
            onEntryClick = { entry ->
                slots.worldBookEntry.value = entry
                backStack.add(WorldBookEntryRoute(bookId = key.bookId, entryId = entry.entryId))
            },
        )
    }
    entry<WorldBookEntryRoute> { key ->
        WorldBookEntryScreen(
            bookId = key.bookId,
            entryId = key.entryId,
            fallback = slots.worldBookEntry.value,
            onBack = { backStack.removeLastOrNull() },
        )
    }
    entry<RegexRoute> { key ->
        RegexScreen(
            ownerAssistantId = key.ownerAssistantId,
            presetId = key.presetId,
            groupId = key.groupId,
            onBack = { backStack.removeLastOrNull() },
            // 新建：Screen 内弹窗命名落库 → 携整脚本进编辑器
            onScriptClick = { script ->
                slots.regexScript.value = script
                backStack.add(RegexDetailRoute(scriptId = script.id))
            },
        )
    }
    entry<RegexDetailRoute> { key ->
        RegexDetailScreen(
            scriptId = key.scriptId,
            ownerAssistantId = key.ownerAssistantId,
            fallback = slots.regexScript.value,
            onBack = { backStack.removeLastOrNull() },
        )
    }
}
