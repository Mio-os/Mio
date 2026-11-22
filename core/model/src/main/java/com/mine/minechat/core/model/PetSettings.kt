package com.mine.minechat.core.model

data class PetBinding(val assistantId: String, val sessionId: String?)

enum class PetRenderResolution(val pixels: Int?) {
    Display(null), Low(256), Medium(384), High(512),
}

data class PetSettings(
    val binding: PetBinding? = null,
    val autoSpeak: Boolean = true,
    val modelPath: String? = null,
    val resolution: PetRenderResolution = PetRenderResolution.Display,
)
