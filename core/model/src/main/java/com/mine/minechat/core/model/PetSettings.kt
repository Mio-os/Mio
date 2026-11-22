package com.mine.minechat.core.model

data class PetBinding(val assistantId: String, val sessionId: String?)

enum class PetRenderResolution(val pixels: Int?) {
    Display(null), Low(256), Medium(384), High(512),
}

data class PetSettings(
    val binding: PetBinding? = null,
    val modelPath: String? = null,
    val resolution: PetRenderResolution = PetRenderResolution.Display,
    val speech: PetSpeechSettings = PetSpeechSettings(),
    val showInApp: Boolean = true,
    val showOutsideApp: Boolean = false,
) {
    val anyHostEnabled: Boolean get() = showInApp || showOutsideApp
}

data class PetSpeechSettings(val ttsProfileId: String? = null, val autoSpeak: Boolean = false) {
    fun boundProfile(profiles: List<VoiceProfile>): VoiceProfile? =
        profiles.firstOrNull { it.id == ttsProfileId && it.kind == VoiceKind.TTS && it.ready }

    fun automaticProfile(profiles: List<VoiceProfile>): VoiceProfile? = if (autoSpeak) boundProfile(profiles) else null
}
