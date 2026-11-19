package com.mine.minechat.feature.voice

import com.mine.minechat.core.domain.repository.GeminiVoice
import com.mine.minechat.core.domain.repository.GeminiVoicesRepository
import com.mine.minechat.core.model.VoiceProfile
import com.mine.minechat.core.domain.repository.VoiceCreationUnconfirmed
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

internal enum class VoicePanel { Closed, Picker, Replication }
internal data class GeminiLibraryState(
    val panel: VoicePanel = VoicePanel.Closed,
    val voices: List<GeminiVoice>? = null,
    val complete: Boolean = false,
    val busy: Boolean = false,
    val needsRefresh: Boolean = false,
    val error: String = "",
)

internal class GeminiVoiceLibrary(
    private val scope: CoroutineScope,
    private val repo: GeminiVoicesRepository,
    private val connection: VoiceProfile,
    private val select: suspend (VoiceProfile, GeminiVoice) -> Boolean,
) {
    private val state = MutableStateFlow(GeminiLibraryState())
    val ui = state.asStateFlow()
    private var operation: Job? = null
    private var creating = false

    fun dismiss(panel: VoicePanel) {
        val uncertain = creating
        operation?.cancel()
        state.value = state.value.copy(panel = panel, needsRefresh = state.value.needsRefresh || uncertain,
            complete = state.value.complete && !uncertain,
            error = if (uncertain) "已停止等待，请获取云端音色核对复刻结果" else "")
    }

    fun open(panel: VoicePanel) {
        if (state.value.busy || (panel == VoicePanel.Replication && state.value.needsRefresh)) return
        state.value = state.value.copy(panel = panel, error = "")
    }

    fun refresh() = action {
        state.value = state.value.copy(complete = false)
        val voices = repo.list(connection)
        currentCoroutineContext().ensureActive()
        state.value = state.value.copy(voices = voices, complete = true, needsRefresh = false)
    }

    fun choose(voice: GeminiVoice) = action { bind(voice) }

    fun replicate(name: String, sample: ByteArray, consent: ByteArray) = action {
        if (state.value.needsRefresh) return@action
        creating = true
        val created = try {
            repo.replicate(connection, name, sample, consent)
        } catch (unknown: VoiceCreationUnconfirmed) {
            state.value = state.value.copy(panel = VoicePanel.Picker, needsRefresh = true, complete = false)
            throw unknown
        } finally {
            creating = false
        }
        currentCoroutineContext().ensureActive()
        val voices = listOf(created) + state.value.voices.orEmpty().filterNot { it.id == created.id }
        state.value = state.value.copy(voices = voices, panel = VoicePanel.Picker)
        try {
            bind(created)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            error("已保存到云端，本地选用失败。请在我的音色中点选 " + created.displayName)
        }
    }

    private suspend fun bind(voice: GeminiVoice) {
        check(select(connection, voice)) { "配置已改变，请重新获取音色" }
        state.value = state.value.copy(panel = VoicePanel.Closed)
    }

    private fun action(block: suspend () -> Unit) {
        if (state.value.busy) return
        state.value = state.value.copy(busy = true, error = "")
        operation = scope.launch(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) {
            try {
                block()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                state.value = state.value.copy(error = failure.message ?: "音色操作失败")
            } finally {
                state.value = state.value.copy(busy = false)
            }
        }
    }
}
