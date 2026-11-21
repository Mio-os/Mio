package com.mine.minechat.feature.chat.navigation

import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import com.mine.minechat.core.domain.session.SessionConfigOwner

val LocalSessionDirectoryEditor = staticCompositionLocalOf<@Composable (SessionConfigOwner, () -> Unit) -> Unit> { { _, _ -> } }
