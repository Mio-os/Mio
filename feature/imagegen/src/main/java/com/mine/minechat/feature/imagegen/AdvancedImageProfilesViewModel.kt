package com.mine.minechat.feature.imagegen

import com.mine.minechat.core.designsystem.component.AppSnackbarNotice
import com.mine.minechat.core.designsystem.component.AppSnackbarType
import java.util.UUID
import com.mine.minechat.core.comfy.ComfyWorkflow
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mine.minechat.core.domain.repository.AdvancedImageAccess
import com.mine.minechat.core.domain.repository.AdvancedImageProfileRepository
import com.mine.minechat.core.domain.generation.AdvancedImageGenerationService
import com.mine.minechat.core.domain.generation.ImageConfigurationError
import com.mine.minechat.core.model.generation.AdvancedImageProfile
import com.mine.minechat.core.model.generation.AdvancedImageProtocol
import com.mine.minechat.core.model.generation.defaultPath
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch

class AdvancedImageProfilesViewModel(private val repository: AdvancedImageProfileRepository,
    private val service: AdvancedImageGenerationService) : ViewModel() {
    val profiles = repository.profiles
    private val choosing = MutableStateFlow(false)
    val choosingTemplate = choosing.asStateFlow()
    private val _events = MutableSharedFlow<AppSnackbarNotice>(extraBufferCapacity = 4)
    val events = _events.asSharedFlow()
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
    private val _testing = MutableStateFlow(false)
    val testing = _testing.asStateFlow()

    fun save(
        protocol: AdvancedImageProtocol,
        id: String,
        name: String,
        baseUrl: String,
        apiKey: String,
        wire: String,
        ratio: String,
        path: String = protocol.defaultPath,
        done: () -> Unit,
    ) = perform(notifySuccess = true) {
        val resolvedPath = path.trim().ifBlank { protocol.defaultPath }
        repository.save(
            AdvancedImageProfile(
                id = id,
                name = name.trim(),
                baseUrl = baseUrl.trim().trimEnd('/'),
                wireId = wire.trim(),
                aspectRatio = ratio,
                protocol = protocol,
                path = resolvedPath,
            ),
            apiKey.trim(),
        )
        done()
        "已保存"
    }
    fun saveComfy(id: String, name: String, url: String, key: String, graph: ComfyWorkflow, done: () -> Unit) = perform(notifySuccess = true) {
        repository.save(
            AdvancedImageProfile(
                id = id,
                name = name.trim(),
                baseUrl = url.trim().trimEnd('/'),
                wireId = "workflow",
                protocol = AdvancedImageProtocol.COMFYUI,
                workflow = graph,
                path = AdvancedImageProtocol.COMFYUI.defaultPath,
            ),
            key.trim(),
        )
        done()
        "已保存"
    }
    fun delete(id: String, done: () -> Unit) = perform { repository.delete(id); done(); null }
    fun testDraft(
        protocol: AdvancedImageProtocol,
        id: String,
        name: String,
        baseUrl: String,
        path: String,
        apiKey: String,
        wire: String,
        ratio: String,
    ) = perform(notifySuccess = true, markTesting = true) {
        val profile = AdvancedImageProfile(
            id = id,
            name = name.trim().ifBlank { ImageProfileTemplate.forProtocol(protocol).initialName },
            baseUrl = baseUrl.trim().trimEnd('/'),
            wireId = wire.trim(),
            aspectRatio = ratio,
            protocol = protocol,
            path = path.trim().ifBlank { protocol.defaultPath },
        )
        service.generate(AdvancedImageAccess(profile, apiKey.trim()), "绘制一枚蓝色圆点", null) { bytes ->
            val file = java.io.File.createTempFile("profile-test-", ".tmp")
            try {
                file.outputStream().use { bytes.writeTo(it) }
                val bounds = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
                android.graphics.BitmapFactory.decodeFile(file.path, bounds)
                check(bounds.outWidth > 0 && bounds.outHeight > 0)
                "测试通过：${bounds.outWidth} × ${bounds.outHeight}"
            } finally { file.delete() }
        }
    }
    private fun perform(notifySuccess: Boolean = false, markTesting: Boolean = false, block: suspend () -> String?) {
        if (!working.compareAndSet(false, true)) return
        operation.value = null
        if (markTesting) _testing.value = true
        viewModelScope.launch {
            try {
                val msg = block()
                operation.value = msg
                if (notifySuccess && !msg.isNullOrBlank()) _events.tryEmit(AppSnackbarNotice(msg, AppSnackbarType.Success))
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (failure: IllegalArgumentException) {
                val msg = failure.message ?: "配置无效"
                operation.value = msg
                _events.tryEmit(AppSnackbarNotice(msg, AppSnackbarType.Error))
            } catch (failure: ImageConfigurationError) {
                val msg = failure.message ?: "配置无效"
                operation.value = msg
                _events.tryEmit(AppSnackbarNotice(msg, AppSnackbarType.Error))
            } catch (failure: Exception) {
                val msg = failure.message?.takeIf { it.isNotBlank() } ?: "操作失败，请重试"
                operation.value = msg
                _events.tryEmit(AppSnackbarNotice(msg, AppSnackbarType.Error))
            } finally {
                if (markTesting) _testing.value = false
                working.value = false
            }
        }
    }
}
