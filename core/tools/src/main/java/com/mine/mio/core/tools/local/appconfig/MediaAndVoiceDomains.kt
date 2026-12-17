package com.mine.mio.core.tools.local.appconfig

import com.mine.mio.core.domain.coroutines.runSuspendCatching
import com.mine.mio.core.domain.repository.AdvancedImageProfileRepository
import com.mine.mio.core.domain.repository.VideoProfileRepository
import com.mine.mio.core.domain.repository.VoiceProfilesRepository
import com.mine.mio.core.domain.tool.ToolCallContext
import com.mine.mio.core.model.ToolResultContent
import com.mine.mio.core.model.TtsPlaybackMode
import com.mine.mio.core.model.VoiceKind
import com.mine.mio.core.model.VoiceProfile
import com.mine.mio.core.model.VoiceProtocol
import com.mine.mio.core.model.generation.AdvancedImageProfile
import com.mine.mio.core.model.generation.AdvancedImageProtocol
import com.mine.mio.core.model.generation.VideoProfile
import com.mine.mio.core.model.generation.VideoProtocol
import com.mine.mio.core.model.validateOptionalHttpUrl
import java.util.UUID
import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.JsonObject

private val MEDIA_META_KEYS = setOf("domain", "id", "parent_id", "fields")

/** 语音服务配置域（TTS/ASR，api_key 只写不读，启用时同方向互斥）。 */
internal class VoiceProfileDomainHandler(private val repo: VoiceProfilesRepository) : ConfigDomainHandler {
    override val domain = "voice_profile"
    override val label = "语音服务配置"
    override val summary = "管理 TTS / ASR 语音服务配置（协议、地址、模型、音色、风格指令、分段长度与启用切换）。"
    override val supportedOps = setOf(ConfigOp.GET, ConfigOp.CREATE, ConfigOp.PATCH, ConfigOp.DELETE)
    override val fields = listOf(
        FieldSpec("name", "string", "展示名称"),
        FieldSpec("kind", "string", "语音方向（默认 TTS）", enumValues = VoiceKind.entries.map { it.name }),
        FieldSpec("protocol", "string", "语音协议族（默认 OpenAICompat）", enumValues = VoiceProtocol.entries.map { it.name }),
        FieldSpec("base_url", "string", "服务基址（空串使用协议默认）"),
        FieldSpec("path", "string", "端点路径（空串使用协议默认）"),
        FieldSpec("api_key", "string", "API Key（查询恒脱敏，patch 省略保留原密钥）", secret = true),
        FieldSpec("model", "string", "远端模型标识"),
        FieldSpec("voice", "string", "音色 ID（仅 TTS）"),
        FieldSpec("voice_display_name", "string", "音色展示名（可选）"),
        FieldSpec("instruction", "string", "风格/语气指令（仅支持的 TTS 协议）"),
        FieldSpec("format", "string", "音频格式（默认 mp3）"),
        FieldSpec("max_chars_per_segment", "integer", "单段字符上限（默认 3000）"),
        FieldSpec("enabled", "boolean", "是否设为该方向当前启用项（true 时自动取消同方向其他项）"),
        FieldSpec("tts_playback_mode", "string", "TTS 播放模式（Batch|Streaming）", enumValues = TtsPlaybackMode.entries.map { it.name }),
    )

    private val allowedKeys = fields.map { it.name }.toSet()

    override suspend fun get(args: JsonObject, call: ToolCallContext): ToolResultContent {
        val all = repo.profiles.first()
        val id = args.strOrNull("id")
        if (id != null) {
            val p = all.firstOrNull { it.id == id } ?: return errResult("语音配置不存在（$id）。")
            return okResult(renderDetail(p))
        }
        if (all.isEmpty()) return okResult("当前没有语音服务配置。")
        return okResult(
            "语音配置 ${all.size} 个：\n" + all.joinToString("\n") { p ->
                "· ${p.id}｜${p.displayName}｜${p.kind}｜${p.protocol}｜${if (p.enabled) "使用中" else "未启用"}" +
                    "｜ready=${p.ready}｜api_key=${SecretMask.maskValue(p.apiKey)}"
            },
        )
    }

    override suspend fun create(args: JsonObject, call: ToolCallContext): ToolResultContent {
        val payload = args.fieldsPayload(MEDIA_META_KEYS)
        validatePayloadKeys(payload, forCreate = true)?.let { return it }
        val base = VoiceProfile(id = UUID.randomUUID().toString())
        val (applied, _, err) = applyPatch(base, payload)
        if (err != null) return errResult(err)
        if (!applied.protocol.supports(applied.kind)) {
            return errResult("协议 ${applied.protocol} 不支持 ${applied.kind}。")
        }
        val existing = repo.profiles.first()
        val updatedList = normalizeExclusiveEnabled(existing + applied, applied)
        return runSuspendCatching { repo.save(updatedList) }.fold(
            onSuccess = { okResult("✅ 已创建语音配置 ${applied.id}（${applied.displayName}，${applied.kind}/${applied.protocol}）。") },
            onFailure = { errResult("创建失败：${it.message}") },
        )
    }

    override suspend fun patch(args: JsonObject, call: ToolCallContext): ToolResultContent {
        val id = args.strOrNull("id") ?: return errResult("缺少语音配置 id。")
        val all = repo.profiles.first()
        val old = all.firstOrNull { it.id == id } ?: return errResult("语音配置不存在（$id）。")
        val payload = args.fieldsPayload(MEDIA_META_KEYS)
        validatePayloadKeys(payload, forCreate = false)?.let { return it }
        val (next, changed, err) = applyPatch(old, payload)
        if (err != null) return errResult(err)
        if (changed.isEmpty()) return errResult("没有可应用的字段。合法字段：${allowedKeys.joinToString(", ")}")
        if (!next.protocol.supports(next.kind)) return errResult("协议 ${next.protocol} 不支持 ${next.kind}。")
        val updatedList = normalizeExclusiveEnabled(all.map { if (it.id == id) next else it }, next)
        return runSuspendCatching { repo.save(updatedList) }.fold(
            onSuccess = {
                okResult("✅ 已更新语音配置 ${next.id}（${next.displayName}）：${changed.joinToString(", ")}。")
            },
            onFailure = { errResult("写入失败：${it.message}") },
        )
    }

    override suspend fun delete(args: JsonObject, call: ToolCallContext): ToolResultContent {
        val id = args.strOrNull("id") ?: return errResult("缺少语音配置 id。")
        val all = repo.profiles.first()
        if (all.none { it.id == id }) return errResult("语音配置不存在（$id）。")
        return runSuspendCatching { repo.save(all.filterNot { it.id == id }) }.fold(
            onSuccess = { okResult("✅ 已删除语音配置 $id。") },
            onFailure = { errResult("删除失败：${it.message}") },
        )
    }

    private fun normalizeExclusiveEnabled(list: List<VoiceProfile>, target: VoiceProfile): List<VoiceProfile> =
        if (!target.enabled) list
        else list.map { if (it.kind == target.kind && it.id != target.id) it.copy(enabled = false) else it }

    private fun applyPatch(base: VoiceProfile, payload: JsonObject): Triple<VoiceProfile, List<String>, String?> {
        var next = base
        val changed = mutableListOf<String>()
        payload.rawStrOrNull("name")?.let { next = next.copy(name = it.trim()); changed += "name" }
        payload.strOrNull("kind")?.let { raw ->
            val k = VoiceKind.entries.firstOrNull { it.name.equals(raw, ignoreCase = true) }
                ?: return Triple(base, emptyList(), "kind 非法：$raw（TTS|ASR）。")
            next = next.copy(kind = k); changed += "kind"
        }
        payload.strOrNull("protocol")?.let { raw ->
            val p = VoiceProtocol.entries.firstOrNull { it.name.equals(raw, ignoreCase = true) }
                ?: return Triple(base, emptyList(), "protocol 非法：$raw（${VoiceProtocol.entries.joinToString("|")}）。")
            next = next.copy(protocol = p); changed += "protocol"
        }
        payload.rawStrOrNull("base_url")?.let { rawUrl ->
            val trimmed = rawUrl.trim()
            validateOptionalHttpUrl(trimmed, "Base URL")?.let { return Triple(base, emptyList(), it) }
            next = next.copy(baseUrl = trimmed); changed += "base_url"
        }
        payload.rawStrOrNull("path")?.let { next = next.copy(path = it.trim()); changed += "path" }
        payload.rawStrOrNull("api_key")?.let { next = next.copy(apiKey = it.trim()); changed += "api_key" }
        payload.rawStrOrNull("model")?.let { next = next.copy(model = it.trim()); changed += "model" }
        payload.rawStrOrNull("voice")?.let { next = next.copy(voice = it.trim()); changed += "voice" }
        payload.rawStrOrNull("voice_display_name")?.let { next = next.copy(voiceDisplayName = it.trim()); changed += "voice_display_name" }
        payload.rawStrOrNull("instruction")?.let { next = next.copy(instruction = it); changed += "instruction" }
        payload.strOrNull("format")?.let { next = next.copy(format = it); changed += "format" }
        payload.intOrNull("max_chars_per_segment")?.let {
            next = next.copy(maxCharsPerSegment = it.coerceIn(100, VoiceProfile.MAX_CHARS_PER_SEGMENT)); changed += "max_chars_per_segment"
        }
        payload.boolOrNull("enabled")?.let { next = next.copy(enabled = it); changed += "enabled" }
        payload.strOrNull("tts_playback_mode")?.let { raw ->
            val m = TtsPlaybackMode.entries.firstOrNull { it.name.equals(raw, ignoreCase = true) }
                ?: return Triple(base, emptyList(), "tts_playback_mode 非法：$raw（Batch|Streaming）。")
            next = next.copy(ttsPlaybackMode = m); changed += "tts_playback_mode"
        }
        return Triple(next, changed, null)
    }

    private fun renderDetail(p: VoiceProfile): String = buildString {
        appendLine("语音配置 ${p.id}｜${p.displayName}")
        appendLine("· kind: ${p.kind} · protocol: ${p.protocol} · enabled: ${p.enabled} · ready: ${p.ready}")
        appendLine("· base_url: ${p.baseUrl.ifBlank { "（默认 ${p.effectiveBaseUrl}）" }} · path: ${p.path.ifBlank { "（默认 ${p.effectivePath}）" }}")
        appendLine("· api_key: ${SecretMask.maskValue(p.apiKey)}")
        appendLine("· model: ${p.model.ifBlank { "（空）" }} · voice: ${p.voice.ifBlank { "（默认）" }} · format: ${p.format} · mode: ${p.ttsPlaybackMode}")
        appendLine("· max_chars_per_segment: ${p.maxCharsPerSegment} · instruction: ${p.instruction.ifBlank { "（空）" }}")
        p.configurationIssue?.let { appendLine("· 配置提示: $it") }
    }
}

/** 高级生图配置域（api_key 只写不读，patch 保留原 workflow 与省略的密钥）。 */
internal class AdvancedImageProfileDomainHandler(
    private val repo: AdvancedImageProfileRepository,
) : ConfigDomainHandler {
    override val domain = "advanced_image_profile"
    override val label = "高级生图配置"
    override val summary = "管理独立生图协议配置（协议、地址、路径、模型标识、宽高比与 API Key；保留 ComfyUI workflow 不覆盖）。"
    override val supportedOps = setOf(ConfigOp.GET, ConfigOp.CREATE, ConfigOp.PATCH, ConfigOp.DELETE)
    override val fields = listOf(
        FieldSpec("name", "string", "配置名称", requiredOnCreate = true),
        FieldSpec("protocol", "string", "生图协议（默认 GEMINI）", enumValues = AdvancedImageProtocol.entries.map { it.name }),
        FieldSpec("base_url", "string", "HTTP(S) 基础地址"),
        FieldSpec("path", "string", "自定义请求路径（空串用协议默认）"),
        FieldSpec("wire_id", "string", "模型标识（不含路径）", requiredOnCreate = true),
        FieldSpec("aspect_ratio", "string", "宽高比（须该协议支持，默认 1:1）"),
        FieldSpec("api_key", "string", "API Key（查询恒脱敏，patch 省略保留原密钥）", secret = true),
    )

    private val allowedKeys = fields.map { it.name }.toSet()

    override suspend fun get(args: JsonObject, call: ToolCallContext): ToolResultContent {
        val id = args.strOrNull("id")
        if (id != null) {
            val access = repo.access(id) ?: return errResult("高级生图配置不存在（$id）。")
            val p = access.profile
            return okResult(
                buildString {
                    appendLine("高级生图配置 ${p.id}｜${p.name}")
                    appendLine("· protocol: ${p.protocol} · wire_id: ${p.wireId} · aspect_ratio: ${p.aspectRatio}")
                    appendLine("· base_url: ${p.baseUrl.ifBlank { "（空）" }} · path: ${p.path.ifBlank { "（默认）" }}")
                    appendLine("· api_key: ${SecretMask.maskValue(access.apiKey)} · has_workflow: ${p.workflow != null}")
                },
            )
        }
        val all = repo.profiles.first()
        if (all.isEmpty()) return okResult("当前没有高级生图配置。")
        return okResult(
            "高级生图配置 ${all.size} 个：\n" + all.joinToString("\n") { p ->
                "· ${p.id}｜${p.name}｜${p.protocol}｜wire=${p.wireId}｜ratio=${p.aspectRatio}"
            },
        )
    }

    override suspend fun create(args: JsonObject, call: ToolCallContext): ToolResultContent {
        val payload = args.fieldsPayload(MEDIA_META_KEYS)
        validatePayloadKeys(payload, forCreate = true)?.let { return it }
        val name = payload.strOrNull("name") ?: return errResult("缺少 name。")
        val protocol = parseProtocol(payload.strOrNull("protocol"))
            ?: return errResult("protocol 非法（${AdvancedImageProtocol.entries.joinToString("|")}）。")
        val wireId = payload.rawStrOrNull("wire_id")?.trim().orEmpty()
        val ratio = payload.strOrNull("aspect_ratio") ?: "1:1"
        val profile = runCatching {
            AdvancedImageProfile(
                id = UUID.randomUUID().toString(),
                name = name,
                baseUrl = payload.rawStrOrNull("base_url")?.trim().orEmpty(),
                wireId = wireId,
                aspectRatio = ratio,
                protocol = protocol,
                path = payload.rawStrOrNull("path")?.trim().orEmpty(),
            )
        }.getOrElse { return errResult("参数校验失败：${it.message}") }
        val apiKey = payload.rawStrOrNull("api_key")?.trim().orEmpty()
        return runSuspendCatching { repo.save(profile, apiKey) }.fold(
            onSuccess = { okResult("✅ 已创建高级生图配置 ${profile.id}（${profile.name}，${profile.protocol}）。") },
            onFailure = { errResult("创建失败：${it.message}") },
        )
    }

    override suspend fun patch(args: JsonObject, call: ToolCallContext): ToolResultContent {
        val id = args.strOrNull("id") ?: return errResult("缺少高级生图配置 id。")
        val access = repo.access(id) ?: return errResult("高级生图配置不存在（$id）。")
        val old = access.profile
        val payload = args.fieldsPayload(MEDIA_META_KEYS)
        validatePayloadKeys(payload, forCreate = false)?.let { return it }
        val changed = mutableListOf<String>()
        val protocol = payload.strOrNull("protocol")?.let { raw ->
            AdvancedImageProtocol.entries.firstOrNull { it.name.equals(raw, ignoreCase = true) }
                ?: return errResult("protocol 非法：$raw。")
        }?.also { changed += "protocol" } ?: old.protocol
        val name = payload.strOrNull("name")?.also { changed += "name" } ?: old.name
        val baseUrl = payload.rawStrOrNull("base_url")?.trim()?.also { changed += "base_url" } ?: old.baseUrl
        val path = payload.rawStrOrNull("path")?.trim()?.also { changed += "path" } ?: old.path
        val wireId = payload.rawStrOrNull("wire_id")?.trim()?.also { changed += "wire_id" } ?: old.wireId
        val ratio = payload.strOrNull("aspect_ratio")?.also { changed += "aspect_ratio" } ?: old.aspectRatio
        val apiKey = payload.rawStrOrNull("api_key")?.trim()?.also { changed += "api_key" } ?: access.apiKey
        if (changed.isEmpty()) return errResult("没有可应用的字段。合法字段：${allowedKeys.joinToString(", ")}")
        val next = runCatching {
            old.copy(name = name, protocol = protocol, baseUrl = baseUrl, path = path, wireId = wireId, aspectRatio = ratio)
        }.getOrElse { return errResult("参数校验失败：${it.message}") }
        return runSuspendCatching { repo.save(next, apiKey) }.fold(
            onSuccess = {
                okResult("✅ 已更新高级生图配置 ${next.id}（${next.name}）：${changed.joinToString(", ")}。")
            },
            onFailure = { errResult("写入失败：${it.message}") },
        )
    }

    override suspend fun delete(args: JsonObject, call: ToolCallContext): ToolResultContent {
        val id = args.strOrNull("id") ?: return errResult("缺少高级生图配置 id。")
        if (repo.access(id) == null) return errResult("高级生图配置不存在（$id）。")
        return runSuspendCatching { repo.delete(id) }.fold(
            onSuccess = { okResult("✅ 已删除高级生图配置 $id。") },
            onFailure = { errResult("删除失败：${it.message}") },
        )
    }

    private fun parseProtocol(raw: String?): AdvancedImageProtocol? =
        if (raw == null) AdvancedImageProtocol.GEMINI
        else AdvancedImageProtocol.entries.firstOrNull { it.name.equals(raw, ignoreCase = true) }
}

/** 视频生成配置域（api_key 只写不读，patch 保留原 workflow 与省略的密钥）。 */
internal class VideoProfileDomainHandler(private val repo: VideoProfileRepository) : ConfigDomainHandler {
    override val domain = "video_profile"
    override val label = "视频生成配置"
    override val summary = "管理视频生成协议配置（协议、地址、路径、模型标识、宽高比、时长、分辨率与 API Key）。"
    override val supportedOps = setOf(ConfigOp.GET, ConfigOp.CREATE, ConfigOp.PATCH, ConfigOp.DELETE)
    override val fields = listOf(
        FieldSpec("name", "string", "配置名称", requiredOnCreate = true),
        FieldSpec("protocol", "string", "视频协议（默认 SEEDANCE）", enumValues = VideoProtocol.entries.map { it.name }),
        FieldSpec("base_url", "string", "HTTP(S) 基础地址"),
        FieldSpec("path", "string", "自定义请求路径（空串用协议默认）"),
        FieldSpec("wire_id", "string", "模型标识（不含路径）", requiredOnCreate = true),
        FieldSpec("aspect_ratio", "string", "宽高比（默认 16:9）"),
        FieldSpec("duration", "integer|null", "视频时长秒数（null 用协议默认）"),
        FieldSpec("resolution", "string|null", "分辨率档位（如 720p/1080P；null 用协议默认）"),
        FieldSpec("api_key", "string", "API Key（查询恒脱敏，patch 省略保留原密钥）", secret = true),
    )

    private val allowedKeys = fields.map { it.name }.toSet()

    override suspend fun get(args: JsonObject, call: ToolCallContext): ToolResultContent {
        val id = args.strOrNull("id")
        if (id != null) {
            val access = repo.access(id) ?: return errResult("视频配置不存在（$id）。")
            val p = access.profile
            return okResult(
                buildString {
                    appendLine("视频配置 ${p.id}｜${p.name}")
                    appendLine("· protocol: ${p.protocol} · wire_id: ${p.wireId} · aspect_ratio: ${p.aspectRatio}")
                    appendLine("· duration: ${p.duration ?: "默认"} · resolution: ${p.resolution ?: "默认"}")
                    appendLine("· base_url: ${p.baseUrl.ifBlank { "（空）" }} · path: ${p.path.ifBlank { "（默认）" }}")
                    appendLine("· api_key: ${SecretMask.maskValue(access.apiKey)} · has_workflow: ${p.workflow != null}")
                },
            )
        }
        val all = repo.profiles.first()
        if (all.isEmpty()) return okResult("当前没有视频生成配置。")
        return okResult(
            "视频生成配置 ${all.size} 个：\n" + all.joinToString("\n") { p ->
                "· ${p.id}｜${p.name}｜${p.protocol}｜wire=${p.wireId}｜ratio=${p.aspectRatio}"
            },
        )
    }

    override suspend fun create(args: JsonObject, call: ToolCallContext): ToolResultContent {
        val payload = args.fieldsPayload(MEDIA_META_KEYS)
        validatePayloadKeys(payload, forCreate = true)?.let { return it }
        val name = payload.strOrNull("name") ?: return errResult("缺少 name。")
        val protocol = parseProtocol(payload.strOrNull("protocol"))
            ?: return errResult("protocol 非法（${VideoProtocol.entries.joinToString("|")}）。")
        val profile = runCatching {
            VideoProfile(
                id = UUID.randomUUID().toString(),
                name = name,
                baseUrl = payload.rawStrOrNull("base_url")?.trim() ?: "https://ark.cn-beijing.volces.com/api/v3",
                wireId = payload.rawStrOrNull("wire_id")?.trim().orEmpty(),
                aspectRatio = payload.strOrNull("aspect_ratio") ?: "16:9",
                protocol = protocol,
                duration = payload.intOrNull("duration"),
                resolution = payload.strOrNull("resolution"),
                path = payload.rawStrOrNull("path")?.trim().orEmpty(),
            )
        }.getOrElse { return errResult("参数校验失败：${it.message}") }
        val apiKey = payload.rawStrOrNull("api_key")?.trim().orEmpty()
        return runSuspendCatching { repo.save(profile, apiKey) }.fold(
            onSuccess = { okResult("✅ 已创建视频配置 ${profile.id}（${profile.name}，${profile.protocol}）。") },
            onFailure = { errResult("创建失败：${it.message}") },
        )
    }

    override suspend fun patch(args: JsonObject, call: ToolCallContext): ToolResultContent {
        val id = args.strOrNull("id") ?: return errResult("缺少视频配置 id。")
        val access = repo.access(id) ?: return errResult("视频配置不存在（$id）。")
        val old = access.profile
        val payload = args.fieldsPayload(MEDIA_META_KEYS)
        validatePayloadKeys(payload, forCreate = false)?.let { return it }
        val changed = mutableListOf<String>()
        val protocol = payload.strOrNull("protocol")?.let { raw ->
            VideoProtocol.entries.firstOrNull { it.name.equals(raw, ignoreCase = true) }
                ?: return errResult("protocol 非法：$raw。")
        }?.also { changed += "protocol" } ?: old.protocol
        val name = payload.strOrNull("name")?.also { changed += "name" } ?: old.name
        val baseUrl = payload.rawStrOrNull("base_url")?.trim()?.also { changed += "base_url" } ?: old.baseUrl
        val path = payload.rawStrOrNull("path")?.trim()?.also { changed += "path" } ?: old.path
        val wireId = payload.rawStrOrNull("wire_id")?.trim()?.also { changed += "wire_id" } ?: old.wireId
        val ratio = payload.strOrNull("aspect_ratio")?.also { changed += "aspect_ratio" } ?: old.aspectRatio
        val duration = when {
            payload.isExplicitNull("duration") -> { changed += "duration"; null }
            payload.intOrNull("duration") != null -> { changed += "duration"; payload.intOrNull("duration") }
            else -> old.duration
        }
        val resolution = when {
            payload.isExplicitNull("resolution") -> { changed += "resolution"; null }
            payload.strOrNull("resolution") != null -> { changed += "resolution"; payload.strOrNull("resolution") }
            else -> old.resolution
        }
        val apiKey = payload.rawStrOrNull("api_key")?.trim()?.also { changed += "api_key" } ?: access.apiKey
        if (changed.isEmpty()) return errResult("没有可应用的字段。合法字段：${allowedKeys.joinToString(", ")}")
        val next = runCatching {
            old.copy(
                name = name, protocol = protocol, baseUrl = baseUrl, path = path,
                wireId = wireId, aspectRatio = ratio, duration = duration, resolution = resolution,
            )
        }.getOrElse { return errResult("参数校验失败：${it.message}") }
        return runSuspendCatching { repo.save(next, apiKey) }.fold(
            onSuccess = {
                okResult("✅ 已更新视频配置 ${next.id}（${next.name}）：${changed.joinToString(", ")}。")
            },
            onFailure = { errResult("写入失败：${it.message}") },
        )
    }

    override suspend fun delete(args: JsonObject, call: ToolCallContext): ToolResultContent {
        val id = args.strOrNull("id") ?: return errResult("缺少视频配置 id。")
        if (repo.access(id) == null) return errResult("视频配置不存在（$id）。")
        return runSuspendCatching { repo.delete(id) }.fold(
            onSuccess = { okResult("✅ 已删除视频配置 $id。") },
            onFailure = { errResult("删除失败：${it.message}") },
        )
    }

    private fun parseProtocol(raw: String?): VideoProtocol? =
        if (raw == null) VideoProtocol.SEEDANCE
        else VideoProtocol.entries.firstOrNull { it.name.equals(raw, ignoreCase = true) }
}
