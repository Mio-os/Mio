package com.mine.mio.feature.chat.message

import androidx.compose.runtime.compositionLocalOf

/** Render context for standalone text adapters. Main-list identity belongs to ChatRow. */
internal data class ReadPart(val message: String, val part: Int)
internal val LocalReadPart = compositionLocalOf<ReadPart?> { null }
