package com.mine.minechat.core.domain.generation

import com.mine.minechat.core.domain.attachment.ImageBytes
import com.mine.minechat.core.domain.repository.AdvancedImageAccess
import com.mine.minechat.core.domain.repository.AdvancedImageGenerationRepository
import com.mine.minechat.core.domain.repository.AdvancedImageProfileRepository
import com.mine.minechat.core.domain.repository.ImageGenerationRepository
import com.mine.minechat.core.domain.repository.ModelRepository
import com.mine.minechat.core.domain.repository.ProviderRepository
import com.mine.minechat.core.model.ModelType
import com.mine.minechat.core.model.ProviderKind
import com.mine.minechat.core.model.ProviderType
import com.mine.minechat.core.model.generation.formats

class ImageConfigurationError(message: String) : IllegalStateException(message)

class SimpleImageGenerationService(private val models: ModelRepository, private val providers: ProviderRepository,
    private val transport: ImageGenerationRepository) {
    suspend fun <T> generate(id: String, prompt: String, deliver: suspend (ImageBytes) -> T): T {
        if (prompt.isBlank()) throw ImageConfigurationError("缺少参数 prompt")
        if (id.isBlank()) throw ImageConfigurationError("当前运行未绑定生图模型，请在绑定页选择")
        val model = models.getById(id) ?: throw ImageConfigurationError("绑定的生图模型已删除")
        if (model.type != ModelType.IMAGE) throw ImageConfigurationError("绑定项不是简单生图模型")
        val provider = providers.getById(model.providerId) ?: throw ImageConfigurationError("生图模型所属服务商已删除")
        if (!provider.enabled || provider.kind != ProviderKind.MODEL || provider.type != ProviderType.OpenAI)
            throw ImageConfigurationError("简单生图需要已启用的 OpenAI 兼容提供商")
        return transport.consume(provider, model.wireId, prompt.trim(), deliver)
    }
}

class AdvancedImageGenerationService(private val profiles: AdvancedImageProfileRepository,
    private val transport: AdvancedImageGenerationRepository) {
    suspend fun offer(id: String) = profiles.access(id)?.profile?.let { p -> p.workflow?.let { com.mine.minechat.core.comfy.ComfyOffer(p.id,p.baseUrl,it) } }
    suspend fun workflow(id: String) = profiles.access(id)?.profile?.workflow
    suspend fun <T> generate(id: String, prompt: String, aspectRatio: String?, deliver: suspend (ImageBytes) -> T): T {
        if (prompt.isBlank()) throw ImageConfigurationError("缺少参数 prompt")
        if (id.isBlank()) throw ImageConfigurationError("当前运行未绑定高级图片配置")
        val access = profiles.access(id) ?: throw ImageConfigurationError("高级图片配置已删除，请重新绑定")
        return generate(access, prompt, aspectRatio, deliver)
    }

    suspend fun <T> generate(access: AdvancedImageAccess, prompt: String, aspectRatio: String?, deliver: suspend (ImageBytes) -> T): T {
        if (prompt.isBlank()) throw ImageConfigurationError("缺少参数 prompt")
        if (access.profile.baseUrl.isBlank()) throw ImageConfigurationError("请填写此图片配置的 API 地址")
        if (access.profile.protocol != com.mine.minechat.core.model.generation.AdvancedImageProtocol.COMFYUI) {
            if (access.apiKey.isBlank()) throw ImageConfigurationError("请填写此图片配置的 API Key")
            if (access.profile.wireId.isBlank()) throw ImageConfigurationError("请填写此图片配置的请求模型标识")
        }
        val ratio = aspectRatio ?: access.profile.aspectRatio
        if (ratio !in access.profile.protocol.formats) throw ImageConfigurationError("此图片配置不支持宽高比 $ratio")
        return transport.consume(access, prompt.trim(), ratio, deliver)
    }
}
