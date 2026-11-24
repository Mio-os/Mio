package com.mine.mio.core.tools.local

import com.mine.mio.core.model.generation.ImageCreationSource
import com.mine.mio.core.model.generation.ImageCreationMode
import com.mine.mio.core.model.generation.ImageCreationOrigin
import com.mine.mio.core.domain.ChatSelection
import com.mine.mio.core.domain.attachment.saveGeneratedMedia
import com.mine.mio.core.domain.repository.AssistantRepository
import com.mine.mio.core.domain.repository.ImageGenerationRepository
import com.mine.mio.core.domain.repository.MediaRepository
import com.mine.mio.core.domain.repository.ModelRepository
import com.mine.mio.core.domain.repository.ProviderRepository
import com.mine.mio.core.domain.repository.SessionRepository
import com.mine.mio.core.domain.session.resolveSessionRuntime
import com.mine.mio.core.domain.tool.IMAGE_TOOL_ID
import com.mine.mio.core.domain.tool.Tool
import com.mine.mio.core.model.ToolDefinition
import com.mine.mio.core.model.ToolResultContent
import com.mine.mio.core.model.ToolSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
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
    private val mediaJobs: MediaJobProvider? = null,
) : Tool {

    private val simple = com.mine.mio.core.domain.generation.SimpleImageGenerationService(modelRepo, providerRepo, imageGenRepo)

    override val definition = ToolDefinition(
        name = "generate_image",
        description = "生成一张图片并直接展示给用户。需要视觉内容（插画/场景图/人物立绘/配图）时调用；" +
            "prompt 用自然语言具体描述画面：主体、场景、风格、构图。可选 background=true 转为后台作业立即返回。",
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
                    put(
                        "background",
                        buildJsonObject {
                            put("type", "boolean")
                            put("description", "设为 true 时转入后台作业立即返 job_id；默认 false 前台等待出图")
                        },
                    )
                    put(
                        "notify",
                        buildJsonObject {
                            put("type", "boolean")
                            put("description", "仅 background=true 生效：完成后是否自动回流唤醒本会话，默认 true")
                        },
                    )
                },
            )
            put("required", buildJsonArray { add("prompt") })
        },
        source = ToolSource.LOCAL,
        group = IMAGE_TOOL_ID,
    )

    override suspend fun invoke(arguments: JsonObject, call: com.mine.mio.core.domain.tool.ToolCallContext): ToolResultContent = withContext(Dispatchers.IO) {
        val prompt = (arguments["prompt"] as? kotlinx.serialization.json.JsonPrimitive)?.takeIf { it.isString }?.content?.trim().orEmpty()
        if (prompt.isBlank()) return@withContext ToolResultContent("❌ 缺少参数 prompt。", isError = true)
        val background = (arguments["background"] as? kotlinx.serialization.json.JsonPrimitive)?.content?.equals("true", ignoreCase = true) == true
        val notify = (arguments["notify"] as? kotlinx.serialization.json.JsonPrimitive)?.content?.let {
            !it.equals("false", ignoreCase = true)
        } ?: !call.context.silentBackgroundJobs

        val runtime = resolveSessionRuntime(call.sessionId.takeIf { it.isNotBlank() } ?: selection.selectedSessionId.value, selection, sessionRepo, assistantRepo, call.runtimeConfig)
            ?: return@withContext ToolResultContent("❌ 当前未选中助手，无法生成图片。", isError = true)
        suspend fun runOnce(): ToolResultContent = try {
            simple.generate(runtime.config.imageModelId, prompt) { image ->
                val stored = media?.publishCreation(image, ImageCreationSource(ImageCreationMode.SIMPLE,
                    runtime.config.imageModelId, ImageCreationOrigin.TOOLCALL, prompt, call.sessionId.takeIf { it.isNotBlank() }))
                if (stored != null) ReadImageTool.registerGeneratedArtifact(stored.reference, stored.file)
                val file = stored?.file ?: saveGeneratedMedia(dir, image)
                val uri = "file://${file.toURI().rawPath}"
                ToolResultContent(
                    text = "✅ 图片已生成并展示在工具调用处（${file.name}，$uri）。" +
                        "如需在正文中特定位置呈现这张图，可用 Markdown 嵌入该路径；一般无需重复嵌入。",
                    images = listOf(stored?.reference ?: uri),
                )
            }
        } catch (cancel: kotlinx.coroutines.CancellationException) {
            throw cancel
        } catch (failure: Exception) {
            val message = when {
                failure is com.mine.mio.core.domain.generation.ImageConfigurationError -> failure.message.orEmpty()
                failure.message == "无法识别图片格式" -> "图片落盘失败：无法识别图片格式"
                else -> {
                    val status = Regex("(?<![0-9])[45][0-9]{2}(?![0-9])").find(failure.message.orEmpty())?.value
                    "图片生成失败" + (status?.let { "（HTTP $it）" } ?: "，请检查模型和媒体存储设置")
                }
            }
            ToolResultContent("❌ $message。", isError = true)
        }
        if (background && mediaJobs != null) {
            val jobId = mediaJobs.startImageJob(prompt, call.sessionId, call.context, notify, ::runOnce)
            val tail = if (notify) "完成后将自动回流产物引用到本会话。" else "已设为静默（不自动回流），可用 job_list / job_output 查看。"
            return@withContext ToolResultContent("已转入后台生图作业 job_id=$jobId。$tail")
        }
        runOnce()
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
    mediaJobs: MediaJobProvider? = null,
): List<Tool> = listOf(ImageGenTool(selection, assistantRepo, sessionRepo, modelRepo, providerRepo, imageGenRepo, dir, media, mediaJobs))
