package com.mine.mio.feature.pets

import com.mine.mio.core.model.ChatSession
import com.mine.mio.core.model.PetBinding
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

internal class PetProcessSessions {
    private val index = MutableStateFlow<Map<String, String>>(emptyMap())
    val sessions = index.asStateFlow()

    fun sessionFor(binding: PetBinding): String? = binding.sessionId ?: index.value[binding.assistantId]

    suspend fun resolve(binding: PetBinding, find: suspend (String) -> ChatSession?): PetBinding {
        if (binding.sessionId != null) return binding
        val cached = sessionFor(binding)?.let { find(it) }
        return binding.copy(sessionId = cached?.takeIf { it.assistantId == binding.assistantId }?.id)
    }

    fun accepted(binding: PetBinding, sessionId: String) {
        if (binding.sessionId == null) index.update { it + (binding.assistantId to sessionId) }
    }

    fun clear() {
        index.value = emptyMap()
    }
}
