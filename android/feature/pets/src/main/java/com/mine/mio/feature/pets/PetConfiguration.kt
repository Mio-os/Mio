package com.mine.mio.feature.pets

import android.graphics.Bitmap
import android.net.Uri
import com.mine.mio.core.domain.repository.AssistantRepository
import com.mine.mio.core.domain.repository.PetSettingsRepository
import com.mine.mio.core.domain.repository.SessionRepository
import com.mine.mio.core.model.PetSettings
import com.mine.mio.core.model.log.MineLog
import com.mine.mio.core.pets.engine.PetPackSession
import com.mine.mio.core.pets.pack.BuiltInPackPath
import com.mine.mio.core.pets.pack.PetPackEntry
import com.mine.mio.core.pets.pack.selectedPack
import com.mine.mio.feature.pets.overlay.PetOverlayController
import com.mine.mio.feature.pets.overlay.PetOverlayPhase
import com.mine.mio.feature.pets.pack.PetPackStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

internal class PetConfiguration(
    private val preferences: PetSettingsRepository,
    assistants: AssistantRepository,
    sessions: SessionRepository,
    private val store: PetPackStore,
    private val overlay: PetOverlayController,
    private val packSession: PetPackSession<Bitmap>,
) {
    internal val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val packs = MutableStateFlow<List<PetPackEntry>?>(null)
    private val packAccess = Mutex()

    val catalog = combine(
        preferences.settings.catch { e ->
            MineLog.w("Pets", "无法订阅桌宠设置流", e)
            emit(PetSettings())
        },
        assistants.assistants
            .catch { e ->
                MineLog.w("Pets", "无法订阅桌宠助手列表流", e)
                emit(emptyList())
            }
            .onStart { emit(emptyList()) },
        sessions.observeMainSessions()
            .catch { e ->
                MineLog.w("Pets", "无法订阅桌宠主会话列表流", e)
                emit(emptyList())
            }
            .onStart { emit(emptyList()) },
        packs,
    ) {
        settings, availableAssistants, availableSessions, installed ->
        PetsCatalog(settings, availableAssistants, availableSessions, installed != null, installed.orEmpty())
    }.catch { e ->
        MineLog.w("Pets", "桌宠目录流合并异常", e)
        emit(PetsCatalog())
    }.stateIn(scope, SharingStarted.Eagerly, PetsCatalog())

    init {
        refreshPacks()
    }

    private fun refreshPacks() {
        scope.launch {
            packAccess.withLock {
                try {
                    packs.value = store.installed()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    MineLog.w("Pets", "无法读取桌宠动画包列表", e)
                    packs.value = store.builtInEntries
                }
            }
        }
    }

    suspend fun import(uri: Uri) = packAccess.withLock {
        try {
            val installedPath = store.import(uri)
            packs.value = store.installed()
            preferences.selectModel(installedPath)
        } catch (e: CancellationException) {
            refreshPacks()
            throw e
        }
    }

    suspend fun use(entry: PetPackEntry) = packAccess.withLock {
        require(entry in packs.value.orEmpty()) { "动画包已不可用" }
        preferences.selectModel(if (entry.path == BuiltInPackPath) null else entry.path)
    }

    suspend fun delete(entry: PetPackEntry) = packAccess.withLock {
        require(!entry.builtIn) { "内置动画包不可删除" }
        require(entry in packs.value.orEmpty()) { "动画包已不可用" }
        val selected = preferences.settings.first().modelPath?.substringBefore('/') == entry.id
        val attached = overlay.renderedPath?.substringBefore('/') == entry.id
        withContext(NonCancellable) {
            if (selected || attached) {
                overlay.stop()
                overlay.state.first { it.phase == PetOverlayPhase.Stopped }
                packSession.release()
            }
            try {
                store.delete(entry)
                if (selected) preferences.selectModel(null)
            } finally {
                packs.value = store.installed()
            }
        }
    }
}

internal val PetsCatalog.model get() = models.selectedPack(settings.modelPath)

internal fun PetsCatalog.launchKey(): String? {
    val target = binding ?: return null
    val entry = model ?: return null
    return listOf(entry.path, target.assistantId, target.sessionId.orEmpty()).joinToString("\n")
}

internal fun shouldResumePetStart(requested: String?, current: String?, foreground: Boolean, granted: Boolean): Boolean =
    requested != null && requested == current && foreground && granted
