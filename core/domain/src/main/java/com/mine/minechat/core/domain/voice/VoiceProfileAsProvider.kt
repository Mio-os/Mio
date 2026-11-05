package com.mine.minechat.core.domain.voice

import com.mine.minechat.core.model.Provider
import com.mine.minechat.core.model.ProviderKind
import com.mine.minechat.core.model.ProviderType
import com.mine.minechat.core.model.VoiceProfile

// VoiceProfile → Provider 临时投影（只传给 core:network，不落库、不注册）。
// type 恒 OpenAI（语音只走 OpenAI 兼容协议）；path 用 effectivePath（按方向默认兜底）。
internal fun VoiceProfile.asProvider(): Provider = Provider(
    id = id,
    name = displayName,
    type = ProviderType.OpenAI,
    baseUrl = effectiveBaseUrl,
    apiKey = apiKey,
    path = effectivePath,
    kind = ProviderKind.VOICE,
)
