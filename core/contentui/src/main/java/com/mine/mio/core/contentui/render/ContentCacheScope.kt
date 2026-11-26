package com.mine.mio.core.contentui.render

import androidx.compose.runtime.compositionLocalOf

/** Mutable source revisions never displace immutable results in the shared LRU. */
val LocalCacheableContent = compositionLocalOf { true }

const val ContentSourceSeparator = "mio.reasoning.sourceSeparator"
