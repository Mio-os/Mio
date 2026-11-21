package com.mine.minechat.feature.chat.voice

import androidx.compose.runtime.staticCompositionLocalOf
import com.mine.minechat.core.audio.TtsPlaybackController

internal val LocalTtsPlayback = staticCompositionLocalOf<TtsPlaybackController?> { null }
