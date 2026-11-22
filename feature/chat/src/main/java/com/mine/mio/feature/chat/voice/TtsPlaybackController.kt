package com.mine.mio.feature.chat.voice

import androidx.compose.runtime.staticCompositionLocalOf
import com.mine.mio.core.audio.TtsPlaybackController

internal val LocalTtsPlayback = staticCompositionLocalOf<TtsPlaybackController?> { null }
