package com.mine.minechat.core.model

data class PetBinding(val assistantId: String, val sessionId: String?)

data class PetSettings(
    val binding: PetBinding? = null,
    val autoSpeak: Boolean = true,
    val modelPath: String? = null,
    val bindingCode: String? = null,
)
