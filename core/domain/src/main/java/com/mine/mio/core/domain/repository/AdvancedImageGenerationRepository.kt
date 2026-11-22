package com.mine.mio.core.domain.repository

import com.mine.mio.core.domain.attachment.ImageBytes

interface AdvancedImageGenerationRepository {
    suspend fun <T> consume(access: AdvancedImageAccess, prompt: String,
        aspectRatio: String, deliver: suspend (ImageBytes) -> T): T
}
