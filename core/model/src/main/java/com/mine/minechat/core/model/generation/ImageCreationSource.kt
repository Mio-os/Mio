package com.mine.minechat.core.model.generation

import kotlinx.serialization.Serializable

@Serializable
data class ImageCreationSource(val mode: ImageCreationMode, val bindingId: String, val origin: ImageCreationOrigin,
    val prompt: String, val sessionId: String? = null)

@Serializable
enum class ImageCreationMode { SIMPLE, ADVANCED }

@Serializable
enum class ImageCreationOrigin { LIBRARY, TOOLCALL }
