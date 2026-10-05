package com.mine.minechat.navigation

import androidx.navigation3.runtime.EntryProviderScope
import androidx.navigation3.runtime.NavBackStack
import androidx.navigation3.runtime.NavKey
import com.mine.minechat.feature.preset.PresetDetailScreen
import com.mine.minechat.feature.preset.PresetEntryScreen
import com.mine.minechat.feature.preset.PresetScreen
import com.mine.minechat.feature.preset.navigation.PresetDetailRoute
import com.mine.minechat.feature.preset.navigation.PresetEntryRoute
import com.mine.minechat.feature.preset.navigation.PresetRoute
import com.mine.minechat.feature.regex.RegexDetailScreen
import com.mine.minechat.feature.regex.RegexGroupScreen
import com.mine.minechat.feature.regex.RegexScreen
import com.mine.minechat.feature.regex.navigation.RegexDetailRoute
import com.mine.minechat.feature.regex.navigation.RegexGroupRoute
import com.mine.minechat.feature.regex.navigation.RegexRoute
import com.mine.minechat.feature.worldbook.WorldBookDetailScreen
import com.mine.minechat.feature.worldbook.WorldBookEntryScreen
import com.mine.minechat.feature.worldbook.WorldBookScreen
import com.mine.minechat.feature.worldbook.navigation.WorldBookDetailRoute
import com.mine.minechat.feature.worldbook.navigation.WorldBookEntryRoute
import com.mine.minechat.feature.worldbook.navigation.WorldBookRoute

/**
 * 全局酒馆三件套导航装配（阶段 H）：
 * 预设 列表 → 详情（条目编排 / 模板 / 采样参数 / 配置）→ 条目编辑；
 * 世界书 列表（纯全局）→ 详情 → 条目编辑；正则 列表 → 脚本编辑（新建经弹窗命名落库，携真实 id 进编辑器）。
 * 助手级世界书不走列表——单内置书，助手详情入口 ensurePrivateBook 后直达
 * WorldBookDetailRoute（见 [assistantEntries]）；
 * 正则：全局入口走组列表（RegexGroupRoute，组制仅全局级），点组进 RegexRoute(groupId)；
 * 脚本列表路由三作用域：ownerAssistantId（助手级）/ presetId（预设内置，自预设详情「配置」
 * 页签跳入）/ groupId（全局组详情），助手与预设入口只需 add RegexRoute(id) / RegexRoute(presetId = id)。
 */
internal fun EntryProviderScope<NavKey>.tavernEntries(backStack: NavBackStack<NavKey>) {
    entry<PresetRoute> {
        PresetScreen(
            onBack = { backStack.removeLastOrNull() },
            onPresetClick = { id -> backStack.add(PresetDetailRoute(presetId = id)) },
        )
    }
    entry<PresetDetailRoute> { key ->
        PresetDetailScreen(
            presetId = key.presetId,
            onBack = { backStack.removeLastOrNull() },
            onEntryClick = { presetId, entryIndex ->
                backStack.add(PresetEntryRoute(presetId = presetId, entryIndex = entryIndex))
            },
            onNavigateToRegex = { presetId -> backStack.add(RegexRoute(presetId = presetId)) },
        )
    }
    entry<PresetEntryRoute> { key ->
        PresetEntryScreen(
            presetId = key.presetId,
            entryIndex = key.entryIndex,
            onBack = { backStack.removeLastOrNull() },
        )
    }
    entry<WorldBookRoute> {
        WorldBookScreen(
            onBack = { backStack.removeLastOrNull() },
            onBookClick = { id -> backStack.add(WorldBookDetailRoute(bookId = id)) },
        )
    }
    entry<WorldBookDetailRoute> { key ->
        WorldBookDetailScreen(
            bookId = key.bookId,
            onBack = { backStack.removeLastOrNull() },
            onEntryClick = { bookId, entryId ->
                backStack.add(WorldBookEntryRoute(bookId = bookId, entryId = entryId))
            },
        )
    }
    entry<WorldBookEntryRoute> { key ->
        WorldBookEntryScreen(
            bookId = key.bookId,
            entryId = key.entryId,
            onBack = { backStack.removeLastOrNull() },
        )
    }
    entry<RegexGroupRoute> {
        RegexGroupScreen(
            onBack = { backStack.removeLastOrNull() },
            // 新建组落库后回调直接进组详情续建脚本；点卡片同路
            onGroupClick = { id -> backStack.add(RegexRoute(groupId = id)) },
        )
    }
    entry<RegexRoute> { key ->
        RegexScreen(
            ownerAssistantId = key.ownerAssistantId,
            presetId = key.presetId,
            groupId = key.groupId,
            onBack = { backStack.removeLastOrNull() },
            // 新建在 Screen 内弹窗命名 → VM 落库 → 回调进编辑器（真实 id，不再走空串新建模式）
            onScriptClick = { id -> backStack.add(RegexDetailRoute(scriptId = id)) },
        )
    }
    entry<RegexDetailRoute> { key ->
        RegexDetailScreen(
            scriptId = key.scriptId,
            ownerAssistantId = key.ownerAssistantId,
            onBack = { backStack.removeLastOrNull() },
        )
    }
}
