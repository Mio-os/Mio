package com.mine.mio.core.designsystem.component

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.mine.mio.core.designsystem.theme.style.LocalMioStyleKit

enum class AppSnackbarPlacement { Top, Bottom }

@Composable
fun AppSnackbarHost(
    state: AppSnackbarState,
    modifier: Modifier = Modifier,
    placement: AppSnackbarPlacement = AppSnackbarPlacement.Top,
) {
    LocalMioStyleKit.current.compositeRenderer.SnackbarHost(
        state = state,
        modifier = modifier,
        placement = placement,
    )
}
