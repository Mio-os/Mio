package com.mine.minechat.navigation

import androidx.compose.runtime.DisposableEffect
import androidx.navigation3.runtime.EntryProviderScope
import androidx.navigation3.runtime.NavBackStack
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.ui.NavDisplay
import com.mine.minechat.feature.datadetails.GalleryImagePreviewScreen
import com.mine.minechat.feature.datadetails.ImageGalleryScreen
import com.mine.minechat.feature.datadetails.navigation.GalleryImagePreviewRoute
import com.mine.minechat.feature.datadetails.navigation.ImageGalleryRoute

@androidx.compose.runtime.Composable
internal fun CreationHomeSlot(inset: androidx.compose.ui.unit.Dp, navigate: (NavKey) -> Unit) {
    com.mine.minechat.feature.creation.CreationLibraryScreen(inset, open = { navigate(GalleryImagePreviewRoute(it)) })
}

internal fun EntryProviderScope<NavKey>.imageGalleryEntries(
    backStack: NavBackStack<NavKey>,
    slots: DetailSnapshotSlots,
) {
    entry<ImageGalleryRoute> {
        SharedTransitionBridge {
            ImageGalleryScreen(
                onBack = { backStack.removeLastOrNull() },
                onImageClick = { snapshot ->
                    if (backStack.lastOrNull() == ImageGalleryRoute) {
                        slots.galleryImage.value = snapshot
                        backStack.add(GalleryImagePreviewRoute(snapshot.reference))
                    }
                },
            )
        }
    }
    entry<GalleryImagePreviewRoute>(
        metadata = NavDisplay.transitionSpec { NavTransitions.Fade } +
            NavDisplay.popTransitionSpec { NavTransitions.Fade } +
            NavDisplay.predictivePopTransitionSpec { NavTransitions.Fade },
    ) { route ->
        val snapshot = slots.galleryImage.value?.takeIf { it.reference == route.reference }
        DisposableEffect(snapshot) {
            onDispose {
                if (slots.galleryImage.value === snapshot) slots.galleryImage.value = null
            }
        }
        SharedTransitionBridge {
            GalleryImagePreviewScreen(
                reference = route.reference,
                snapshot = snapshot,
                onBack = { if (backStack.lastOrNull() == route) backStack.removeLastOrNull() },
            )
        }
    }
}
