package com.mine.minechat.core.domain.repository

import com.mine.minechat.core.domain.attachment.ImageBytes

interface AdvancedImageGenerationRepository {
    suspend fun <T> consume(access: AdvancedImageAccess, prompt: String,
        aspectRatio: String, deliver: suspend (ImageBytes) -> T): T
}
