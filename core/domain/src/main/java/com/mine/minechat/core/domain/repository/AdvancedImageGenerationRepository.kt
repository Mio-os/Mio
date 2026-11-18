package com.mine.minechat.core.domain.repository

import com.mine.minechat.core.domain.attachment.ImageBytes
import com.mine.minechat.core.model.Provider
import com.mine.minechat.core.model.generation.AdvancedImageProfile

interface AdvancedImageGenerationRepository {
    suspend fun <T> consume(provider: Provider, profile: AdvancedImageProfile, prompt: String,
        aspectRatio: String, deliver: suspend (ImageBytes) -> T): T
}
