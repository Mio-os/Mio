package com.mine.mio.feature.chat.navigation

import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import com.mine.mio.core.domain.session.SessionConfigOwner

val LocalSessionDirectoryEditor = staticCompositionLocalOf<@Composable (SessionConfigOwner, () -> Unit, (String, String) -> Unit) -> Unit> {
    { _, _, _ -> }
}
