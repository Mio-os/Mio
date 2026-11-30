package com.mine.mio.navigation

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.navigation3.runtime.EntryProviderScope
import androidx.navigation3.runtime.NavBackStack
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.ui.NavDisplay
import com.mine.mio.feature.chat.attachments.ChatFileViewerScreen
import com.mine.mio.feature.chat.attachments.DraftImagePreviewScreen
import com.mine.mio.feature.chat.attachments.DraftImagePreviewSnapshot
import com.mine.mio.feature.chat.attachments.LocalOpenChatFile
import com.mine.mio.feature.chat.attachments.LocalOpenDraftImagePreview
import com.mine.mio.feature.chat.navigation.ChatFileViewerRoute
import com.mine.mio.feature.chat.navigation.DraftImagePreviewRoute

@Composable
internal fun DraftImageSourceBridge(
    backStack: NavBackStack<NavKey>,
    source: NavKey,
    slots: DetailSnapshotSlots,
    content: @Composable () -> Unit,
) {
    val onOpen: (DraftImagePreviewSnapshot) -> Unit = remember(backStack, source, slots) {
        { snapshot: DraftImagePreviewSnapshot ->
            if (backStack.lastOrNull() == source) {
                slots.draftImage.value = snapshot
                backStack.add(snapshot.route)
            }
        }
    }
    val onOpenFile: (String, String) -> Unit = remember(backStack, source) {
        { path: String, displayName: String ->
            if (backStack.lastOrNull() == source) {
                backStack.add(ChatFileViewerRoute(path = path, displayName = displayName))
            }
        }
    }
    SharedTransitionBridge {
        CompositionLocalProvider(
            LocalOpenDraftImagePreview provides onOpen,
            LocalOpenChatFile provides onOpenFile,
            content = content,
        )
    }
}

internal fun EntryProviderScope<NavKey>.draftImagePreviewEntry(
    backStack: NavBackStack<NavKey>,
    slots: DetailSnapshotSlots,
) {
    entry<DraftImagePreviewRoute>(
        metadata = NavDisplay.transitionSpec { NavTransitions.Fade } +
            NavDisplay.popTransitionSpec { NavTransitions.Fade } +
            NavDisplay.predictivePopTransitionSpec { NavTransitions.Fade },
    ) { route ->
        val snapshot = slots.draftImage.value?.takeIf { it.route == route }
        DisposableEffect(snapshot) {
            onDispose {
                if (slots.draftImage.value === snapshot) slots.draftImage.value = null
            }
        }
        SharedTransitionBridge {
            DraftImagePreviewScreen(
                route = route,
                snapshot = snapshot,
                onBack = { if (backStack.lastOrNull() == route) backStack.removeLastOrNull() },
            )
        }
    }
    entry<ChatFileViewerRoute> { route ->
        ChatFileViewerScreen(
            path = route.path,
            displayName = route.displayName,
            onBack = { if (backStack.lastOrNull() == route) backStack.removeLastOrNull() },
        )
    }
}
