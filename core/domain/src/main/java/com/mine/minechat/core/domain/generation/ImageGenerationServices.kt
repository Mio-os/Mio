package com.mine.minechat.core.domain.generation

import com.mine.minechat.core.domain.attachment.ImageBytes
import com.mine.minechat.core.domain.repository.AdvancedImageGenerationRepository
import com.mine.minechat.core.domain.repository.AdvancedImageProfileRepository
import com.mine.minechat.core.domain.repository.ImageGenerationRepository
import com.mine.minechat.core.domain.repository.ModelRepository
import com.mine.minechat.core.domain.repository.ProviderRepository
import com.mine.minechat.core.model.ModelType
import com.mine.minechat.core.model.ProviderKind
import com.mine.minechat.core.model.ProviderType
import com.mine.minechat.core.model.generation.AdvancedImageProfile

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
    private val providers: ProviderRepository, private val transport: AdvancedImageGenerationRepository) {
    suspend fun <T> generate(id: String, prompt: String, aspectRatio: String?, deliver: suspend (ImageBytes) -> T): T {
        if (prompt.isBlank()) throw ImageConfigurationError("缺少参数 prompt")
        if (id.isBlank()) throw ImageConfigurationError("当前运行未绑定高级图片配置")
        val profile = profiles.getById(id) ?: throw ImageConfigurationError("高级图片配置已删除，请重新绑定")
        val provider = providers.getById(profile.providerId) ?: throw ImageConfigurationError("高级图片配置的连接已删除")
        if (!provider.enabled || provider.kind != ProviderKind.MODEL || provider.type != ProviderType.Google)
            throw ImageConfigurationError("高级图片配置需要已启用的 Gemini 连接")
        val ratio = aspectRatio ?: profile.aspectRatio
        if (ratio !in AdvancedImageProfile.ratios) throw ImageConfigurationError("不支持此宽高比")
        return transport.consume(provider, profile, prompt.trim(), ratio, deliver)
    }
}
