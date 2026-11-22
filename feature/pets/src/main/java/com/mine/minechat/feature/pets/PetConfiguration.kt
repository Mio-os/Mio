package com.mine.minechat.feature.pets

import android.net.Uri
import com.mine.minechat.core.domain.repository.AssistantRepository
import com.mine.minechat.core.domain.repository.PetSettingsRepository
import com.mine.minechat.core.domain.repository.SessionRepository
import com.mine.minechat.core.model.log.MineLog
import com.mine.minechat.feature.pets.model.PetGlSession
import com.mine.minechat.feature.pets.model.PetModelEntry
import com.mine.minechat.feature.pets.model.PetModelStore
import com.mine.minechat.feature.pets.model.selectedModel
import com.mine.minechat.feature.pets.overlay.PetOverlayController
import com.mine.minechat.feature.pets.overlay.PetOverlayPhase
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

internal class PetConfiguration(
    private val preferences: PetSettingsRepository,
    assistants: AssistantRepository,
    sessions: SessionRepository,
    private val store: PetModelStore,
    private val overlay: PetOverlayController,
    private val glSession: PetGlSession,
) {
    internal val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val models = MutableStateFlow<List<PetModelEntry>?>(null)
    private val modelAccess = Mutex()

    val catalog = combine(preferences.settings, assistants.assistants, sessions.observeMainSessions(), models) {
        settings, availableAssistants, availableSessions, installed ->
        PetsCatalog(settings, availableAssistants, availableSessions, installed != null, installed.orEmpty())
    }.stateIn(scope, SharingStarted.Eagerly, PetsCatalog())

    init {
        refreshModels()
    }

    private fun refreshModels() {
        scope.launch {
            modelAccess.withLock {
                try {
                    models.value = store.installed()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    MineLog.w("Pets", "无法读取桌宠模型列表", e)
                    models.value = emptyList()
                }
            }
        }
    }

    suspend fun import(uri: Uri) = modelAccess.withLock {
        try {
            store.import(uri)
            models.value = store.installed()
        } catch (e: CancellationException) {
            refreshModels()
            throw e
        }
    }

    suspend fun use(entry: PetModelEntry) = modelAccess.withLock {
        require(entry in models.value.orEmpty()) { "模型已不可用" }
        preferences.selectModel(entry.path)
    }

    suspend fun delete(entry: PetModelEntry) = modelAccess.withLock {
        require(entry in models.value.orEmpty()) { "模型已不可用" }
        val selected = preferences.settings.first().modelPath?.substringBefore('/') == entry.id
        val attached = overlay.renderedPath?.substringBefore('/') == entry.id
        withContext(NonCancellable) {
            if (selected || attached) {
                overlay.stop()
                overlay.state.first { it.phase == PetOverlayPhase.Stopped }
            }
            if (selected || attached || overlay.state.value.active) glSession.awaitIdle()
            try {
                store.delete(entry)
                if (selected) preferences.selectModel(null)
            } finally {
                models.value = store.installed()
            }
        }
    }
}

internal val PetsCatalog.model get() = models.selectedModel(settings.modelPath)

internal fun PetsCatalog.launchKey(): String? {
    val target = binding ?: return null
    val entry = model ?: return null
    return listOf(entry.path, target.assistantId, target.sessionId.orEmpty()).joinToString("\n")
}

internal fun shouldResumePetStart(requested: String?, current: String?, foreground: Boolean, granted: Boolean): Boolean =
    requested != null && requested == current && foreground && granted
