package com.mine.minechat.feature.imagegen

import java.util.UUID
import com.mine.minechat.core.comfy.ComfyWorkflow
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mine.minechat.core.domain.repository.AdvancedImageProfileRepository
import com.mine.minechat.core.domain.generation.AdvancedImageGenerationService
import com.mine.minechat.core.domain.generation.ImageConfigurationError
import com.mine.minechat.core.model.generation.AdvancedImageProfile
import com.mine.minechat.core.model.generation.AdvancedImageProtocol
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch

class AdvancedImageProfilesViewModel(private val repository: AdvancedImageProfileRepository,
    private val service: AdvancedImageGenerationService) : ViewModel() {
    val profiles = repository.profiles
    private val choosing = MutableStateFlow(false)
    val choosingTemplate = choosing.asStateFlow()
    fun openTemplates() { choosing.value = true }
    fun closeTemplates() { choosing.value = false }
    fun selectTemplate(protocol: AdvancedImageProtocol, open: (String) -> Unit) {
        if (!choosing.compareAndSet(true, false)) return
        perform {
            val template = ImageProfileTemplate.forProtocol(protocol)
            val comfy = protocol == AdvancedImageProtocol.COMFYUI
            val profile = AdvancedImageProfile(
                id = UUID.randomUUID().toString(),
                name = template.initialName,
                baseUrl = if (protocol == AdvancedImageProtocol.DASHSCOPE_QWEN_IMAGE) "" else template.addressExample,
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

    fun save(protocol: AdvancedImageProtocol, id: String, name: String, baseUrl: String, apiKey: String, wire: String, ratio: String, done: () -> Unit) = perform {
        repository.save(AdvancedImageProfile(id, name.trim(), baseUrl.trim().trimEnd('/'), wire.trim(), ratio, protocol), apiKey.trim())
        done(); null
    }
    fun saveComfy(id: String, name: String, url: String, key: String, graph: com.mine.minechat.core.comfy.ComfyWorkflow, done: () -> Unit) = perform {
        repository.save(AdvancedImageProfile(id, name.trim(), url.trim().trimEnd('/'), "workflow", protocol = AdvancedImageProtocol.COMFYUI, workflow = graph), key.trim())
        done(); null
    }
    fun delete(id: String, done: () -> Unit) = perform { repository.delete(id); done(); null }
    fun test(id: String) = perform {
        service.generate(id, "绘制一枚蓝色圆点", null) { bytes ->
            val file = java.io.File.createTempFile("profile-test-", ".tmp")
            try {
                file.outputStream().use { bytes.writeTo(it) }
                val bounds = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
                android.graphics.BitmapFactory.decodeFile(file.path, bounds)
                check(bounds.outWidth > 0 && bounds.outHeight > 0)
                "测试通过：${bounds.outWidth} × ${bounds.outHeight}；未加入创作库"
            } finally { file.delete() }
        }
    }
    private fun perform(block: suspend () -> String?) {
        if (!working.compareAndSet(false, true)) return
        operation.value = null
        viewModelScope.launch {
            try { operation.value = block() } catch (cancel: CancellationException) { throw cancel }
            catch (failure: IllegalArgumentException) { operation.value = failure.message ?: "配置无效" }
            catch (failure: ImageConfigurationError) { operation.value = failure.message }
            catch (failure: Exception) { operation.value = "配置操作失败，请重试" }
            finally { working.value = false }
        }
    }
}
