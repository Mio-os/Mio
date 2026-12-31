package com.mine.mio.feature.videogen

import com.mine.mio.core.designsystem.component.AppSnackbarNotice
import com.mine.mio.core.designsystem.component.AppSnackbarType
import java.util.UUID
import com.mine.mio.core.comfy.ComfyWorkflow
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mine.mio.core.domain.repository.VideoProfileRepository
import com.mine.mio.core.model.generation.VideoProfile
import com.mine.mio.core.model.generation.VideoProtocol
import com.mine.mio.core.model.generation.defaultPath
import com.mine.mio.core.model.log.MineLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch

internal class VideoForm(
    val id: String,
    val name: String,
    val baseUrl: String,
    val apiKey: String,
    val wire: String,
    val ratio: String,
    val duration: Int?,
    val resolution: String?,
    val path: String = "",
)

class VideoProfilesViewModel(private val repository: VideoProfileRepository) : ViewModel() {
    private val choosing = MutableStateFlow(false)
    val choosingTemplate = choosing.asStateFlow()
    private val _events = MutableSharedFlow<AppSnackbarNotice>(extraBufferCapacity = 4)
    val events = _events.asSharedFlow()
    val profiles: StateFlow<List<VideoProfile>?> = repository.profiles
        .catch { e ->
            MineLog.w(TAG, "observe video profiles failed", e)
            val msg = e.message?.takeIf { it.isNotBlank() } ?: "加载视频配置失败"
            _events.tryEmit(AppSnackbarNotice(msg, AppSnackbarType.Error))
            emit(emptyList())
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)
    fun openTemplates() { choosing.value = true }
    fun closeTemplates() { choosing.value = false }
    fun selectTemplate(protocol: VideoProtocol, open: (String) -> Unit) {
        if (!choosing.compareAndSet(true, false)) return
        perform {
            val template = VideoProfileTemplate.forProtocol(protocol)
            val comfy = protocol == VideoProtocol.COMFYUI
            val profile = VideoProfile(
                id = UUID.randomUUID().toString(),
                name = template.initialName,
                baseUrl = template.addressExample,
                wireId = if (comfy) "workflow" else "",
                protocol = protocol,
                workflow = if (comfy) ComfyWorkflow() else null,
                path = template.requestPath,
            )
            repository.save(profile, "")
            open(profile.id)
            null
        }
    }
    suspend fun access(id: String) = repository.access(id)
    private val operation = MutableStateFlow<String?>(null)
    val status = operation.asStateFlow()
    private val working = MutableStateFlow(false)
    val busy = working.asStateFlow()

    internal fun save(protocol: VideoProtocol, form: VideoForm, done: () -> Unit) = perform(notifySuccess = true) {
        val resolvedPath = form.path.trim().ifBlank { protocol.defaultPath }
        val profile = VideoProfile(
            id = form.id,
            name = form.name.trim(),
            baseUrl = form.baseUrl.trim().trimEnd('/'),
            wireId = form.wire.trim(),
            aspectRatio = form.ratio,
            protocol = protocol,
            duration = form.duration,
            resolution = form.resolution,
            path = resolvedPath,
        )
        repository.save(profile, form.apiKey.trim())
        done()
        "已保存"
    }
    fun saveComfy(id: String, name: String, url: String, key: String, graph: ComfyWorkflow, done: () -> Unit) = perform(notifySuccess = true) {
        repository.save(
            VideoProfile(
                id = id,
                name = name.trim(),
                baseUrl = url.trim().trimEnd('/'),
                wireId = "workflow",
                protocol = VideoProtocol.COMFYUI,
                workflow = graph,
                path = VideoProtocol.COMFYUI.defaultPath,
            ),
            key.trim(),
        )
        done()
        "已保存"
    }
    fun delete(id: String, done: () -> Unit) = perform { repository.delete(id); done(); null }
    private fun perform(notifySuccess: Boolean = false, block: suspend () -> String?) {
        if (!working.compareAndSet(false, true)) return
        viewModelScope.launch {
            try {
                val msg = block()
                operation.value = msg
                if (notifySuccess && !msg.isNullOrBlank()) _events.tryEmit(AppSnackbarNotice(msg, AppSnackbarType.Success))
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (failure: IllegalArgumentException) {
                val msg = failure.message?.trim()?.ifEmpty { null } ?: "配置无效"
                operation.value = msg
                _events.tryEmit(AppSnackbarNotice(msg, AppSnackbarType.Error))
            } catch (failure: Exception) {
                MineLog.w(TAG, "video profile action failed", failure)
                val detail = failure.message?.trim().orEmpty()
                val msg = when {
                    detail.isEmpty() -> "配置操作失败，请重试"
                    detail.startsWith("配置操作失败") -> detail
                    else -> "配置操作失败：$detail"
                }
                operation.value = msg
                _events.tryEmit(AppSnackbarNotice(msg, AppSnackbarType.Error))
            } finally {
                working.value = false
            }
        }
    }

    private companion object {
        const val TAG = "VideoProfilesViewModel"
    }
}
