package com.mine.minechat.navigation

import androidx.compose.runtime.State
import androidx.navigation3.runtime.EntryProviderScope
import androidx.navigation3.runtime.NavKey
import com.mine.minechat.core.model.SessionConfig
import com.mine.minechat.feature.chat.SessionConfigScreen
import com.mine.minechat.feature.chat.navigation.SessionConfigRoute
import com.mine.minechat.feature.chat.InterventionStepScreen
import com.mine.minechat.feature.chat.navigation.InterventionStepRoute
import com.mine.minechat.feature.tools.TaskToolsBody

internal fun EntryProviderScope<NavKey>.sessionConfigEntries(
    stack: MutableList<NavKey>,
    fallback: State<Pair<SessionConfigRoute, SessionConfig?>?>,
    slots: DetailSnapshotSlots,
) {
    entry<SessionConfigRoute> { key ->
        SessionConfigScreen(
            route = key,
            toolsContent = rememberSessionToolsSlot(key.owner),
            onOpenStep = { route, config ->
                if (stack.lastOrNull() == key) {
                    slots.intervention.value = route to config
                    stack.add(route)
                }
            },
            resourceBindings = rememberSessionResourceBindingsSlot(key.owner),
            fallbackConfig = fallback.value?.takeIf { it.first == key }?.second,
            onBack = { if (stack.lastOrNull() == key) stack.removeLastOrNull() },
        )
    }
    entry<InterventionStepRoute> { key ->
        InterventionStepScreen(
            route = key,
            fallback = slots.intervention.value?.takeIf { it.first == key.copy(tools = false) }?.second,
            onOpenTools = { config ->
                if (stack.lastOrNull() == key) {
                    slots.intervention.value = key to config
                    stack.add(key.copy(tools = true))
                }
            },
            onBack = { if (stack.lastOrNull() == key) stack.removeLastOrNull() },
            toolsBody = { groups, toggle -> TaskToolsBody(groups, toggle) },
        )
    }
}
