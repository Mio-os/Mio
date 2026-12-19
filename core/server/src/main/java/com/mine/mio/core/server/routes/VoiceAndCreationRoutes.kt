package com.mine.mio.core.server.routes

import com.mine.mio.core.domain.generation.ImageJob
import com.mine.mio.core.domain.generation.VideoTask
import com.mine.mio.core.domain.repository.AdvancedImageAccess
import com.mine.mio.core.domain.repository.VoiceCreationUnconfirmed
import com.mine.mio.core.model.VoiceProfile
import com.mine.mio.core.server.MioServerServices
import com.mine.mio.core.server.ServerEventBus
import com.mine.mio.core.server.api.AdvancedImageAccessDto
import com.mine.mio.core.server.api.AdvancedImageGenRequestDto
import com.mine.mio.core.server.api.ApiError
import com.mine.mio.core.server.api.AsrTranscribeRequestDto
import com.mine.mio.core.server.api.BoolResponseDto
import com.mine.mio.core.server.api.ComfyDefinitionsRequestDto
import com.mine.mio.core.server.api.ComfyImageJobDto
import com.mine.mio.core.server.api.ComfyImageJobSubmitDto
import com.mine.mio.core.server.api.ComfyProfileTestRequestDto
import com.mine.mio.core.server.api.GeminiVoiceDto
import com.mine.mio.core.server.api.GeminiVoiceReplicateRequestDto
import com.mine.mio.core.server.api.GeminiVoicesListRequestDto
import com.mine.mio.core.server.api.InvalidateScopes
import com.mine.mio.core.server.api.SimpleImageGenRequestDto
import com.mine.mio.core.server.api.StringValueDto
import com.mine.mio.core.server.api.TtsSynthesizeRequestDto
import com.mine.mio.core.server.api.VideoAccessDto
import com.mine.mio.core.server.api.VideoSubmitDto
import com.mine.mio.core.server.api.VideoTaskDto
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.server.request.receive
import io.ktor.server.response.header
import io.ktor.server.response.respond
import io.ktor.server.response.respondBytes
import io.ktor.server.response.respondOutputStream
import io.ktor.server.routing.Route
import io.ktor.server.routing.delete
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.server.routing.put
import io.ktor.server.routing.route
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext

internal fun Route.installVoiceAndCreationRoutes(services: MioServerServices, eventBus: ServerEventBus) {
    installVoiceRoutes(services, eventBus)
    installImageCreationRoutes(services, eventBus)
    installVideoCreationRoutes(services, eventBus)
}

private fun Route.installVoiceRoutes(services: MioServerServices, eventBus: ServerEventBus) {
    route("/voice") {
        get("/profiles") {
            val repo = services.voiceProfiles ?: return@get call.respondNotImplemented("voiceProfiles")
            call.respond(repo.profiles.first())
        }
        put("/profiles") {
            val repo = services.voiceProfiles ?: return@put call.respondNotImplemented("voiceProfiles")
            val list = call.receive<List<VoiceProfile>>()
            repo.save(list)
            eventBus.invalidate(InvalidateScopes.VOICE)
            call.respond(BoolResponseDto(true))
        }
        post("/asr/transcribe") {
            val repo = services.asr ?: return@post call.respondNotImplemented("asr")
            val body = call.receive<AsrTranscribeRequestDto>()
            val audio = call.decodeBase64OrBadRequest(body.audioBase64, "audioBase64") ?: return@post
            try {
                val text = repo.transcribe(
                    provider = body.provider,
                    modelName = body.modelName,
                    audio = audio,
                    fileName = body.fileName,
                    language = body.language,
                    prompt = body.prompt,
                    protocol = body.protocol,
                )
                call.respond(StringValueDto(text))
            } catch (e: Throwable) {
                call.respond(HttpStatusCode.BadGateway, ApiError("ASR_FAILED", e.message ?: "语音识别失败"))
            }
        }
        post("/tts/synthesize") {
            val repo = services.tts ?: return@post call.respondNotImplemented("tts")
            val body = call.receive<TtsSynthesizeRequestDto>()
            try {
                val bytes = repo.synthesize(
                    provider = body.provider,
                    modelName = body.modelName,
                    voice = body.voice,
                    text = body.text,
                    responseFormat = body.responseFormat,
                    protocol = body.protocol,
                    instruction = body.instruction,
                )
                call.respondBytes(bytes, ContentType.Application.OctetStream)
            } catch (e: Throwable) {
                call.respond(HttpStatusCode.BadGateway, ApiError("TTS_FAILED", e.message ?: "语音合成失败"))
            }
        }
        post("/tts/stream-pcm") {
            val repo = services.tts ?: return@post call.respondNotImplemented("tts")
            val body = call.receive<TtsSynthesizeRequestDto>()
            call.respondOutputStream(ContentType.Application.OctetStream) {
                repo.streamPcm(
                    provider = body.provider,
                    modelName = body.modelName,
                    voice = body.voice,
                    text = body.text,
                    protocol = body.protocol,
                    instruction = body.instruction,
                ).collect { chunk ->
                    if (chunk.isNotEmpty()) {
                        write(chunk)
                        flush()
                    }
                }
            }
        }
        post("/gemini/list") {
            val repo = services.geminiVoices ?: return@post call.respondNotImplemented("geminiVoices")
            val body = call.receive<GeminiVoicesListRequestDto>()
            try {
                call.respond(repo.list(body.profile).map { GeminiVoiceDto(it.id, it.displayName, it.type) })
            } catch (e: Throwable) {
                call.respond(HttpStatusCode.BadGateway, ApiError("GEMINI_VOICES_FAILED", e.message ?: "拉取音色列表失败"))
            }
        }
        post("/gemini/replicate") {
            val repo = services.geminiVoices ?: return@post call.respondNotImplemented("geminiVoices")
            val body = call.receive<GeminiVoiceReplicateRequestDto>()
            val sampleBytes = call.decodeBase64OrBadRequest(body.sampleBase64, "sampleBase64") ?: return@post
            val consentBytes = call.decodeBase64OrBadRequest(body.consentBase64, "consentBase64") ?: return@post
            try {
                val created = repo.replicate(body.profile, body.name, sampleBytes, consentBytes)
                call.respond(GeminiVoiceDto(created.id, created.displayName, created.type))
            } catch (_: VoiceCreationUnconfirmed) {
                call.respond(HttpStatusCode.Accepted, ApiError("VOICE_UNCONFIRMED", "复刻结果未知，请先获取云端音色并核对"))
            } catch (e: Throwable) {
                call.respond(HttpStatusCode.BadGateway, ApiError("GEMINI_REPLICATE_FAILED", e.message ?: "音色复刻失败"))
            }
        }
    }
}

private fun Route.installImageCreationRoutes(services: MioServerServices, eventBus: ServerEventBus) {
    route("/creation") {
        route("/image-profiles") {
            get {
                val repo = services.advancedImageProfiles ?: return@get call.respondNotImplemented("advancedImageProfiles")
                call.respond(repo.profiles.first())
            }
            get("/{id}/access") {
                val repo = services.advancedImageProfiles ?: return@get call.respondNotImplemented("advancedImageProfiles")
                val id = call.requirePathParam("id") ?: return@get
                val access = repo.access(id) ?: return@get call.respondNotFound("Image profile '$id' not found")
                call.respond(AdvancedImageAccessDto(access.profile, access.apiKey))
            }
            put {
                val repo = services.advancedImageProfiles ?: return@put call.respondNotImplemented("advancedImageProfiles")
                val body = call.receive<AdvancedImageAccessDto>()
                repo.save(body.profile, body.apiKey)
                eventBus.invalidate(InvalidateScopes.IMAGE_GEN, body.profile.id)
                call.respond(BoolResponseDto(true))
            }
            delete("/{id}") {
                val repo = services.advancedImageProfiles ?: return@delete call.respondNotImplemented("advancedImageProfiles")
                val id = call.requirePathParam("id") ?: return@delete
                repo.delete(id)
                eventBus.invalidate(InvalidateScopes.IMAGE_GEN, id)
                call.respond(BoolResponseDto(true))
            }
        }

        post("/image/simple") {
            val repo = services.imageGeneration ?: return@post call.respondNotImplemented("imageGeneration")
            val body = call.receive<SimpleImageGenRequestDto>()
            try {
                val bytes = repo.generate(body.provider, body.modelName, body.prompt)
                call.respondBytes(bytes, ContentType.Application.OctetStream)
            } catch (e: Throwable) {
                call.respond(HttpStatusCode.BadGateway, ApiError("IMAGE_GEN_FAILED", e.message ?: "生成图片失败"))
            }
        }

        post("/image/advanced") {
            val repo = services.advancedImageGeneration ?: return@post call.respondNotImplemented("advancedImageGeneration")
            val body = call.receive<AdvancedImageGenRequestDto>()
            try {
                val out = java.io.ByteArrayOutputStream()
                repo.consume(AdvancedImageAccess(body.profile, body.apiKey), body.prompt, body.aspectRatio) { img ->
                    img.writeTo(out)
                }
                call.respondBytes(out.toByteArray(), ContentType.Application.OctetStream)
            } catch (e: Throwable) {
                call.respond(HttpStatusCode.BadGateway, ApiError("ADV_IMAGE_GEN_FAILED", e.message ?: "高级生图失败"))
            }
        }

        post("/comfy/definitions") {
            val defs = services.comfyDefinitions ?: return@post call.respondNotImplemented("comfyDefinitions")
            val body = call.receive<ComfyDefinitionsRequestDto>()
            try {
                call.respond(defs.read(body.base, body.key))
            } catch (e: Throwable) {
                call.respond(HttpStatusCode.BadGateway, ApiError("COMFY_DEFS_FAILED", e.message ?: "拉取 ComfyUI 节点定义失败"))
            }
        }

        post("/comfy/verify") {
            val tester = services.comfyProfileTest ?: return@post call.respondNotImplemented("comfyProfileTest")
            val body = call.receive<ComfyProfileTestRequestDto>()
            try {
                val result = tester.verify(body.base, body.key, body.graph, body.args, body.video)
                call.respond(StringValueDto(result))
            } catch (e: Throwable) {
                call.respond(HttpStatusCode.BadRequest, ApiError("COMFY_VERIFY_FAILED", e.message ?: "校验工作流失败"))
            }
        }

        route("/comfy/jobs") {
            get {
                val jobs = services.comfyImageJobs ?: return@get call.respondNotImplemented("comfyImageJobs")
                call.respond(jobs.jobs.first().map { it.toDto() })
            }
            post("/submit") {
                val jobs = services.comfyImageJobs ?: return@post call.respondNotImplemented("comfyImageJobs")
                val body = call.receive<ComfyImageJobSubmitDto>()
                try {
                    val created = jobs.submit(body.source, body.args, body.owner, body.operation, body.offer)
                    eventBus.invalidate(InvalidateScopes.IMAGE_GEN, created.id)
                    call.respond(created.toDto())
                } catch (e: Throwable) {
                    call.respond(HttpStatusCode.BadRequest, ApiError("COMFY_JOB_FAILED", e.message ?: "提交图片任务失败"))
                }
            }
            get("/{id}") {
                val jobs = services.comfyImageJobs ?: return@get call.respondNotImplemented("comfyImageJobs")
                val id = call.requirePathParam("id") ?: return@get
                val owner = call.request.queryParameters["owner"].orEmpty()
                val found = try {
                    jobs.get(id, owner)
                } catch (_: IllegalArgumentException) {
                    null
                } ?: return@get call.respondNotFound("Image job '$id' not found")
                call.respond(found.toDto())
            }
            post("/{id}/resume") {
                val jobs = services.comfyImageJobs ?: return@post call.respondNotImplemented("comfyImageJobs")
                val id = call.requirePathParam("id") ?: return@post
                val owner = call.request.queryParameters["owner"].orEmpty()
                jobs.resume(id, owner)
                eventBus.invalidate(InvalidateScopes.IMAGE_GEN, id)
                call.respond(BoolResponseDto(true))
            }
        }
    }
}

private fun Route.installVideoCreationRoutes(services: MioServerServices, eventBus: ServerEventBus) {
    route("/creation") {
        route("/video-profiles") {
            get {
                val repo = services.videoProfiles ?: return@get call.respondNotImplemented("videoProfiles")
                call.respond(repo.profiles.first())
            }
            get("/{id}/access") {
                val repo = services.videoProfiles ?: return@get call.respondNotImplemented("videoProfiles")
                val id = call.requirePathParam("id") ?: return@get
                val access = repo.access(id) ?: return@get call.respondNotFound("Video profile '$id' not found")
                call.respond(VideoAccessDto(access.profile, access.apiKey))
            }
            put {
                val repo = services.videoProfiles ?: return@put call.respondNotImplemented("videoProfiles")
                val body = call.receive<VideoAccessDto>()
                repo.save(body.profile, body.apiKey)
                eventBus.invalidate(InvalidateScopes.VIDEO_GEN, body.profile.id)
                call.respond(BoolResponseDto(true))
            }
            delete("/{id}") {
                val repo = services.videoProfiles ?: return@delete call.respondNotImplemented("videoProfiles")
                val id = call.requirePathParam("id") ?: return@delete
                repo.delete(id)
                eventBus.invalidate(InvalidateScopes.VIDEO_GEN, id)
                call.respond(BoolResponseDto(true))
            }
        }

        route("/videos") {
            get {
                val svc = services.videoGeneration ?: return@get call.respondNotImplemented("videoGeneration")
                call.respond(svc.tasks.first().map { it.toDto() })
            }
            get("/profiles/{profileId}/offer") {
                val svc = services.videoGeneration ?: return@get call.respondNotImplemented("videoGeneration")
                val pid = call.requirePathParam("profileId") ?: return@get
                val offer = svc.offer(pid) ?: return@get call.respondNotFound("Offer not found")
                call.respond(offer)
            }
            get("/profiles/{profileId}/workflow") {
                val svc = services.videoGeneration ?: return@get call.respondNotImplemented("videoGeneration")
                val pid = call.requirePathParam("profileId") ?: return@get
                val wf = svc.workflow(pid) ?: return@get call.respondNotFound("Workflow not found")
                call.respond(wf)
            }
            post("/submit") {
                val svc = services.videoGeneration ?: return@post call.respondNotImplemented("videoGeneration")
                val body = call.receive<VideoSubmitDto>()
                try {
                    val args = body.arguments
                    val created = if (args != null) {
                        svc.submitBound(body.profileId, body.prompt, body.owner, body.operation, args, body.offer)
                    } else {
                        svc.submit(body.profileId, body.prompt, body.owner, body.operation)
                    }
                    eventBus.invalidate(InvalidateScopes.VIDEO_GEN, created.id)
                    call.respond(created.toDto())
                } catch (e: Throwable) {
                    call.respond(HttpStatusCode.BadRequest, ApiError("VIDEO_SUBMIT_FAILED", e.message ?: "提交视频任务失败"))
                }
            }
            get("/{id}") {
                val svc = services.videoGeneration ?: return@get call.respondNotImplemented("videoGeneration")
                val id = call.requirePathParam("id") ?: return@get
                val task = svc.observe(id).first() ?: return@get call.respondNotFound("Video task '$id' not found")
                call.respond(task.toDto())
            }
            get("/{id}/find") {
                val svc = services.videoGeneration ?: return@get call.respondNotImplemented("videoGeneration")
                val id = call.requirePathParam("id") ?: return@get
                val owner = call.request.queryParameters["owner"].orEmpty()
                val task = svc.find(id, owner) ?: return@get call.respondNotFound("Video task '$id' not found")
                call.respond(task.toDto())
            }
            post("/{id}/stop") {
                val svc = services.videoGeneration ?: return@post call.respondNotImplemented("videoGeneration")
                val id = call.requirePathParam("id") ?: return@post
                svc.stopTracking(id)
                eventBus.invalidate(InvalidateScopes.VIDEO_GEN, id)
                call.respond(BoolResponseDto(true))
            }
            post("/{id}/resume") {
                val svc = services.videoGeneration ?: return@post call.respondNotImplemented("videoGeneration")
                val id = call.requirePathParam("id") ?: return@post
                svc.resume(id)
                eventBus.invalidate(InvalidateScopes.VIDEO_GEN, id)
                call.respond(BoolResponseDto(true))
            }
            delete("/{id}") {
                val svc = services.videoGeneration ?: return@delete call.respondNotImplemented("videoGeneration")
                val id = call.requirePathParam("id") ?: return@delete
                svc.removeWork(id)
                eventBus.invalidate(InvalidateScopes.VIDEO_GEN, id)
                call.respond(BoolResponseDto(true))
            }
            get("/{id}/file") {
                val svc = services.videoGeneration ?: return@get call.respondNotImplemented("videoGeneration")
                val id = call.requirePathParam("id") ?: return@get
                val task = svc.observe(id).first() ?: return@get call.respondNotFound("Video task '$id' not found")
                val file = svc.file(task)?.takeIf { it.isFile } ?: return@get call.respondNotFound("Video file not ready")
                call.response.header("X-Content-Type-Options", "nosniff")
                call.response.header("Content-Security-Policy", FILE_RAW_CSP_HEADER)
                call.respondOutputStream(ContentType.Video.MP4) {
                    withContext(Dispatchers.IO) {
                        file.inputStream().use { it.copyTo(this@respondOutputStream) }
                    }
                }
            }
        }
    }
}

private fun ImageJob.toDto() = ComfyImageJobDto(id = id, owner = owner, state = state, detail = detail, image = image)

private fun VideoTask.toDto() = VideoTaskDto(
    id = id,
    owner = owner,
    prompt = prompt,
    profileName = profileName,
    phase = phase.name,
    detail = detail,
    updated = updated,
    durationMs = durationMs,
    width = width,
    height = height,
)
