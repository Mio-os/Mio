package com.mine.minechat.feature.voice.component

import com.mine.minechat.core.model.VoiceKind

/** 页签字号 → 方向（0 = 合成、1 = 识别）。 */
internal fun VoiceTargetForTab(tab: Int): VoiceKind =
    if (tab == 0) VoiceKind.TTS else VoiceKind.ASR
