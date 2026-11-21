package com.mine.minechat.core.domain.voice

import com.mine.minechat.core.model.Provider
import com.mine.minechat.core.model.ProviderKind
import com.mine.minechat.core.model.ProviderType
import com.mine.minechat.core.model.VoiceProfile

// VoiceProfile → Provider 临时投影（只传给 core:network，不落库、不注册）。
// type 为语音投影的承载值；真实适配器按 VoiceProfile.protocol 传入。path 用对应方向的有效值。
internal fun VoiceProfile.asProvider(): Provider = Provider(
    id = id,
    name = displayName,
    type = ProviderType.OpenAI,
    baseUrl = effectiveBaseUrl,
    apiKey = apiKey,
    path = effectivePath,
    kind = ProviderKind.VOICE,
)
