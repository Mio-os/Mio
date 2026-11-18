package com.mine.minechat.feature.imagegen

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mine.minechat.core.domain.repository.AdvancedImageProfileRepository
import com.mine.minechat.core.domain.repository.ProviderRepository
import com.mine.minechat.core.domain.generation.AdvancedImageGenerationService
import com.mine.minechat.core.model.ProviderKind
import com.mine.minechat.core.model.ProviderType
import com.mine.minechat.core.model.generation.AdvancedImageProfile
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch

class AdvancedImageProfilesViewModel(private val repository: AdvancedImageProfileRepository, providers: ProviderRepository,
    private val service: AdvancedImageGenerationService) : ViewModel() {
    val profiles = repository.profiles
    val connections = providers.providers.map { rows -> rows.filter { it.enabled && it.kind == ProviderKind.MODEL && it.type == ProviderType.Google } }
    private val operation = MutableStateFlow<String?>(null)
    val status = operation.asStateFlow()
    private val working = MutableStateFlow(false)
    val busy = working.asStateFlow()

    fun save(id: String, name: String, provider: String, wire: String, ratio: String, done: () -> Unit) = perform {
        repository.save(AdvancedImageProfile(id, name.trim(), provider, wire.trim(), ratio)); done(); null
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
            catch (failure: IllegalArgumentException) { operation.value = "请检查名称、连接、模型标识与宽高比" }
            catch (failure: Exception) { operation.value = "操作失败，请检查连接、模型权限和返回图片" }
            finally { working.value = false }
        }
    }
}
