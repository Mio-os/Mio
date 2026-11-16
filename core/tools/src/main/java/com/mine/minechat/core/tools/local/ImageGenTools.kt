package com.mine.minechat.core.tools.local

import com.mine.minechat.core.domain.ChatSelection
import com.mine.minechat.core.domain.attachment.AttachmentPaths
import com.mine.minechat.core.domain.attachment.saveGeneratedMedia
import com.mine.minechat.core.domain.repository.AssistantRepository
import com.mine.minechat.core.domain.repository.ImageGenerationRepository
import com.mine.minechat.core.domain.repository.MediaRepository
import com.mine.minechat.core.domain.repository.ModelRepository
import com.mine.minechat.core.domain.repository.ProviderRepository
import com.mine.minechat.core.domain.repository.SessionRepository
import com.mine.minechat.core.domain.session.resolveSessionRuntime
import com.mine.minechat.core.domain.tool.IMAGE_TOOL_ID
import com.mine.minechat.core.domain.tool.Tool
import com.mine.minechat.core.model.ProviderType
import com.mine.minechat.core.model.ToolDefinition
import com.mine.minechat.core.model.ToolResultContent
import com.mine.minechat.core.model.ToolSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.io.File

// 图片生成工具 generate_image：会话快照 → imageModelId → 模型 → provider 解析；生成→落盘→回显，
// 任一环失败 = ❌ 可读文本（绝不抛）。成功双通道：text 内嵌文件名 + file:// URI，images 带同一 URI。
class ImageGenTool(
    private val selection: ChatSelection,
    private val assistantRepo: AssistantRepository,
    private val sessionRepo: SessionRepository,
    private val modelRepo: ModelRepository,
    private val providerRepo: ProviderRepository,
    private val imageGenRepo: ImageGenerationRepository,
    // 落盘目录：filesDir/upload/（附件真相目录，孤儿回收与备份免费复用）。
    private val dir: File,
    private val media: MediaRepository? = null,
) : Tool {

    override val definition = ToolDefinition(
        name = "generate_image",
        description = "生成一张图片并直接展示给用户。需要视觉内容（插画/场景图/人物立绘/配图）时调用；" +
            "prompt 用自然语言具体描述画面：主体、场景、风格、构图。",
        inputSchema = buildJsonObject {
            put("type", "object")
            put(
                "properties",
                buildJsonObject {
                    put(
                        "prompt",
                        buildJsonObject {
                            put("type", "string")
                            put("description", "画面的自然语言描述：主体、场景、风格、构图")
                        },
                    )
                },
            )
            put("required", buildJsonArray { add("prompt") })
        },
        source = ToolSource.LOCAL,
        group = IMAGE_TOOL_ID,
    )

    override suspend fun invoke(arguments: JsonObject, call: com.mine.minechat.core.domain.tool.ToolCallContext): ToolResultContent = withContext(Dispatchers.IO) {
        val prompt = arguments["prompt"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        if (prompt.isBlank()) return@withContext ToolResultContent("❌ 缺少参数 prompt。", isError = true)

        val runtime = resolveSessionRuntime(call.sessionId.takeIf { it.isNotBlank() } ?: selection.selectedSessionId.value, selection, sessionRepo, assistantRepo, call.runtimeConfig)
            ?: return@withContext ToolResultContent("❌ 当前未选中助手，无法生成图片。", isError = true)
        val imageModelId = runtime.config.imageModelId
        if (imageModelId.isBlank()) {
            return@withContext ToolResultContent("❌ 当前运行未绑定生图模型，请在「绑定」页选择。", isError = true)
        }
        val model = modelRepo.getById(imageModelId)
            ?: return@withContext ToolResultContent("❌ 绑定的生图模型已删除，请重新绑定。", isError = true)
        val provider = providerRepo.getById(model.providerId)
            ?: return@withContext ToolResultContent("❌ 生图模型所属服务商已删除，请重新绑定。", isError = true)
        if (provider.type != ProviderType.OpenAI) {
            return@withContext ToolResultContent("❌ 生图仅支持 OpenAI 兼容提供商（当前：${provider.type.name}）。", isError = true)
        }

        val cloud = media?.takeIf { it.settings.value.cloudOutput }
        try {
            imageGenRepo.consume(provider, model.wireId, prompt) { image ->
                if (cloud != null) {
                    val reference = cloud.storeCloudImage(image)
                    ToolResultContent("✅ 图片已生成并保存在云端。", images = listOf(reference))
                } else {
                    val file = saveGeneratedMedia(dir, image)
                    val uri = AttachmentPaths.FileProtocolPrefix + file.absolutePath
                    ToolResultContent(
                        text = "✅ 图片已生成并展示在工具调用处（${file.name}，$uri）。" +
                            "如需在正文中特定位置呈现这张图，可用 Markdown 嵌入该路径；一般无需重复嵌入。",
                        images = listOf(uri),
                    )
                }
            }
        } catch (cancel: kotlinx.coroutines.CancellationException) {
            throw cancel
        } catch (failure: Exception) {
            val message = when {
                failure.message == "无法识别图片格式" -> "图片落盘失败：无法识别图片格式"
                else -> {
                    val status = Regex("(?<![0-9])[45][0-9]{2}(?![0-9])").find(failure.message.orEmpty())?.value
                    "图片生成失败" + (status?.let { "（HTTP $it）" } ?: "，请检查模型和媒体存储设置")
                }
            }
            ToolResultContent("❌ $message。", isError = true)
        }
    }
}

// image 组工具清单（app DI 装配：各本地工具组汇合成 ToolCatalog localTools）。
fun imageTools(
    selection: ChatSelection,
    assistantRepo: AssistantRepository,
    sessionRepo: SessionRepository,
    modelRepo: ModelRepository,
    providerRepo: ProviderRepository,
    imageGenRepo: ImageGenerationRepository,
    dir: File,
    media: MediaRepository? = null,
): List<Tool> = listOf(ImageGenTool(selection, assistantRepo, sessionRepo, modelRepo, providerRepo, imageGenRepo, dir, media))
