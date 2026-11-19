package com.mine.minechat.feature.videogen

import java.util.UUID
import com.mine.minechat.core.comfy.ComfyWorkflow
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mine.minechat.core.domain.repository.VideoProfileRepository
import com.mine.minechat.core.model.generation.VideoProfile
import com.mine.minechat.core.model.generation.VideoProtocol
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch

internal class VideoForm(val id: String, val name: String, val baseUrl: String, val apiKey: String,
    val wire: String, val ratio: String, val duration: Int?, val resolution: String?)

class VideoProfilesViewModel(private val repository: VideoProfileRepository) : ViewModel() {
    val profiles = repository.profiles
    private val choosing = MutableStateFlow(false)
    val choosingTemplate = choosing.asStateFlow()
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

    internal fun save(protocol: VideoProtocol, form: VideoForm, done: () -> Unit) = perform {
        val profile = VideoProfile(form.id, form.name.trim(), form.baseUrl.trim().trimEnd('/'), form.wire.trim(),
            form.ratio, protocol, form.duration, form.resolution)
        repository.save(profile, form.apiKey.trim())
        done()
        null
    }
    fun saveComfy(id: String, name: String, url: String, key: String, graph: com.mine.minechat.core.comfy.ComfyWorkflow, done: () -> Unit) = perform {
        repository.save(VideoProfile(id, name.trim(), url.trim().trimEnd('/'), "workflow", protocol = VideoProtocol.COMFYUI, workflow = graph), key.trim())
        done(); null
    }
    fun delete(id: String, done: () -> Unit) = perform { repository.delete(id); done(); null }
    private fun perform(block: suspend () -> String?) {
        if (!working.compareAndSet(false, true)) return
        operation.value = null
        viewModelScope.launch {
            try { operation.value = block() } catch (cancel: CancellationException) { throw cancel }
            catch (failure: IllegalArgumentException) { operation.value = failure.message ?: "配置无效" }
            catch (failure: Exception) { operation.value = "配置操作失败，请重试" }
            finally { working.value = false }
        }
    }
}
