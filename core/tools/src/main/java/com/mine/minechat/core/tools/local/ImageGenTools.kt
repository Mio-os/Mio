package com.mine.minechat.core.tools.local

import com.mine.minechat.core.domain.ChatSelection
import com.mine.minechat.core.domain.attachment.AttachmentPaths
import com.mine.minechat.core.domain.repository.AssistantRepository
import com.mine.minechat.core.domain.repository.ImageGenerationRepository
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
import java.util.Locale
import kotlin.random.Random

/**
 * 图片生成工具 `generate_image`（`design/功能/图片生成/方案.md` D1/D5 修订块 r1）。
 *
 * 运行时解析链 = 本次生成所属会话快照 → `SessionConfig.imageModelId` → 模型 → provider
 * （无会话才回退当前助手，KnowledgeTool 同款）。生成→落盘→回显，任一环失败 =
 * 整次调用失败（❌ 可读文本，模型可自纠重试；绝不抛，方案 D8）。
 *
 * 成功面 = **双通道并存**（方案 D5-r1/r2 策略甲）：text 内嵌**文件名 + file:// URI**（模型可在同任务
 * 下一轮自主嵌 `![](file://…)` markdown 渲染），[ToolResultContent.images] 带同一 URI（runner 确定性
 * 追加 Image part 上屏；prompt 侧零足迹——模型可见面只有 text）。
 */
class ImageGenTool(
    private val selection: ChatSelection,
    private val assistantRepo: AssistantRepository,
    private val sessionRepo: SessionRepository,
    private val modelRepo: ModelRepository,
    private val providerRepo: ProviderRepository,
    private val imageGenRepo: ImageGenerationRepository,
    /** 落盘目录：`filesDir/upload/`（附件真相目录——孤儿回收 sweepOrphans 与数据管理备份免费复用，方案 D7）。 */
    private val dir: File,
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

    override suspend fun invoke(arguments: JsonObject): ToolResultContent = withContext(Dispatchers.IO) {
        val prompt = arguments["prompt"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        if (prompt.isBlank()) return@withContext ToolResultContent("❌ 缺少参数 prompt。", isError = true)

        val runtime = resolveSessionRuntime(selection, sessionRepo, assistantRepo)
            ?: return@withContext ToolResultContent("❌ 当前未选中助手，无法生成图片。", isError = true)
        val imageModelId = runtime.config.imageModelId
        if (imageModelId.isBlank()) {
            return@withContext ToolResultContent("❌ 当前会话未绑定生图模型，请在会话工具设置中生图分区选择。", isError = true)
        }
        val model = modelRepo.getById(imageModelId)
            ?: return@withContext ToolResultContent("❌ 绑定的生图模型已删除，请重新绑定。", isError = true)
        val provider = providerRepo.getById(model.providerId)
            ?: return@withContext ToolResultContent("❌ 生图模型所属服务商已删除，请重新绑定。", isError = true)
        if (provider.type != ProviderType.OpenAI) {
            return@withContext ToolResultContent("❌ 生图仅支持 OpenAI 兼容提供商（当前：${provider.type.name}）。", isError = true)
        }

        // 生成→落盘两步各自收口：网络层本就抛可读异常，这里统一转 ❌ 文本（D8 绝不抛）
        val bytes = runCatching { imageGenRepo.generate(provider, model.wireId, prompt) }
            .getOrElse { return@withContext ToolResultContent("❌ 图片生成失败：${it.message ?: "未知错误"}", isError = true) }
        val file = runCatching { writeImageFile(dir, bytes) }
            .getOrElse { return@withContext ToolResultContent("❌ 图片落盘失败：${it.message ?: "未知错误"}", isError = true) }

        // url 形态与附件同轨（方案 D7）：文件名纯 ASCII ⇒ 本拼接与附件 `Uri.fromFile` 的百分号转义形态
        // 逐字节一致；即便未来出现非 ASCII 路径，`AttachmentPaths.localPathOf` 解码失败也会退裸剥前缀兜住。
        val uri = AttachmentPaths.FileProtocolPrefix + file.absolutePath
        ToolResultContent(
            text = "✅ 图片已生成并展示在工具调用处（${file.name}，$uri）。" +
                "如需在正文中特定位置呈现这张图，可用 Markdown 嵌入该路径；一般无需重复嵌入。",
            images = listOf(uri),
        )
    }
}

/**
 * 落盘（internal 供同模块 JVM 单测）：`gen_<millis>_<4hex>.<ext>`，扩展名按字节魔数嗅探。
 * 与 [writeImageFile] 的「第三处魔数判式」口径：feature:chat 的 ImageEncoder 同式，第三处出现再谈上提（QueryVectorCache 先例）。
 */
internal fun writeImageFile(dir: File, bytes: ByteArray): File {
    if (!dir.exists() && !dir.mkdirs() && !dir.exists()) error("无法创建目录 ${dir.absolutePath}")
    val ext = sniffImageExtension(bytes) ?: error("无法识别图片格式（魔数不匹配 PNG/JPEG/WebP/GIF）")
    val suffix = String.format(Locale.ROOT, "%04x", Random.nextInt(0x10000))
    val file = File(dir, "gen_${System.currentTimeMillis()}_${suffix}.$ext")
    file.writeBytes(bytes)
    return file
}

/** 字节魔数嗅探：PNG `89 50 4E 47` / JPEG `FF D8` / WebP `RIFF…WEBP` / GIF `47 49 46`；不认识返回 null。 */
internal fun sniffImageExtension(bytes: ByteArray): String? = when {
    bytes.size >= 4 && bytes[0] == 0x89.toByte() && bytes[1] == 0x50.toByte() &&
        bytes[2] == 0x4E.toByte() && bytes[3] == 0x47.toByte() -> "png"

    bytes.size >= 2 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xD8.toByte() -> "jpg"

    bytes.size >= 12 && bytes[0] == 'R'.code.toByte() && bytes[1] == 'I'.code.toByte() &&
        bytes[2] == 'F'.code.toByte() && bytes[3] == 'F'.code.toByte() &&
        bytes[8] == 'W'.code.toByte() && bytes[9] == 'E'.code.toByte() &&
        bytes[10] == 'B'.code.toByte() && bytes[11] == 'P'.code.toByte() -> "webp"

    bytes.size >= 3 && bytes[0] == 'G'.code.toByte() && bytes[1] == 'I'.code.toByte() &&
        bytes[2] == 'F'.code.toByte() -> "gif"

    else -> null
}

/** image 组工具清单（app DI 装配：moegirl + hanime + knowledge + workenv + image 汇合成 ToolCatalog localTools）。 */
fun imageTools(
    selection: ChatSelection,
    assistantRepo: AssistantRepository,
    sessionRepo: SessionRepository,
    modelRepo: ModelRepository,
    providerRepo: ProviderRepository,
    imageGenRepo: ImageGenerationRepository,
    dir: File,
): List<Tool> = listOf(ImageGenTool(selection, assistantRepo, sessionRepo, modelRepo, providerRepo, imageGenRepo, dir))
