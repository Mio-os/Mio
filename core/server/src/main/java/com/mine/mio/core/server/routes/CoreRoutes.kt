package com.mine.mio.core.server.routes

import com.mine.mio.core.model.Assistant
import com.mine.mio.core.model.ChatSession
import com.mine.mio.core.model.ModelInfo
import com.mine.mio.core.model.Provider
import com.mine.mio.core.model.SessionConfig
import com.mine.mio.core.model.TimelineWindowRequest
import com.mine.mio.core.model.applySparsePatch
import com.mine.mio.core.model.sanitizeSessionConfigUpdate
import com.mine.mio.core.model.validateStrictDialectPatchJson
import com.mine.mio.core.model.validateStrictModelCapabilityDialect
import com.mine.mio.core.server.MioServerServices
import com.mine.mio.core.server.ServerEventBus
import com.mine.mio.core.server.SessionLiveBridge
import com.mine.mio.core.server.api.ApiErrorCodes
import com.mine.mio.core.server.api.AppendUserDto
import com.mine.mio.core.server.api.AttachmentRefQueryDto
import com.mine.mio.core.server.api.BatchPinnedDto
import com.mine.mio.core.server.api.BoolResponseDto
import com.mine.mio.core.server.api.EditPartsDto
import com.mine.mio.core.server.api.IdListDto
import com.mine.mio.core.server.api.InvalidateScopes
import com.mine.mio.core.server.api.NameDto
import com.mine.mio.core.server.api.RenameDto
import com.mine.mio.core.server.api.SelectionDto
import com.mine.mio.core.server.api.ServerEvent
import com.mine.mio.core.server.api.ServerEventEnvelope
import com.mine.mio.core.server.api.ServerProtocol
import com.mine.mio.core.server.api.SessionBranchResponseDto
import com.mine.mio.core.server.api.SetPinnedDto
import com.mine.mio.core.server.api.SetSelectionDto
import com.mine.mio.core.server.api.UnfoldSummaryDto
import io.ktor.http.HttpStatusCode
import io.ktor.server.request.receive
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.delete
import io.ktor.server.routing.get
import io.ktor.server.routing.patch
import io.ktor.server.routing.post
import io.ktor.server.routing.put
import io.ktor.server.routing.route
import io.ktor.server.sse.sse
import io.ktor.sse.ServerSentEvent
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeout

internal fun Route.installCoreRoutes(
    services: MioServerServices,
    eventBus: ServerEventBus,
    sessionBridge: SessionLiveBridge? = null,
) {
    sse("/events") {
        // 单锁串行写帧 + 15s 写超时：杜绝心跳与业务帧并发写坏流，并快速剔除半开僵死移动 TCP 连接。
        val sendMutex = Mutex()
        suspend fun pushFrame(event: String, envelope: ServerEventEnvelope, id: String? = null) {
            sendMutex.withLock {
                withTimeout(15_000L) {
                    send(
                        ServerSentEvent(
                            data = ServerProtocol.json.encodeToString(envelope),
                            event = event,
                            id = id,
                        ),
                    )
                }
            }
        }
        val afterSeq = call.request.headers["Last-Event-ID"]?.trim()?.toLongOrNull()
            ?: call.request.queryParameters["afterSeq"]?.trim()?.toLongOrNull()
        sessionBridge?.onSseClientConnected()
        var heartbeat: kotlinx.coroutines.Job? = null
        try {
            // 建连后立即冲刷首帧，消除代理/移动网络缓冲延迟并显式通告 Last-Event-ID 续传协商结果。
            pushFrame(
                event = "heartbeat",
                envelope = ServerEventEnvelope(
                    seq = 0L,
                    timestampMs = System.currentTimeMillis(),
                    event = ServerEvent.Heartbeat(System.currentTimeMillis(), resumed = afterSeq != null && afterSeq > 0L),
                ),
            )
            heartbeat = launch {
                while (true) {
                    delay(15_000L)
                    pushFrame(
                        event = "heartbeat",
                        envelope = ServerEventEnvelope(
                            seq = 0L,
                            timestampMs = System.currentTimeMillis(),
                            event = ServerEvent.Heartbeat(System.currentTimeMillis()),
                        ),
                    )
                }
            }
            eventBus.events(afterSeq).collect { envelope ->
                pushFrame(event = "event", envelope = envelope, id = envelope.seq.toString())
            }
        } finally {
            heartbeat?.cancel()
            sessionBridge?.onSseClientDisconnected()
        }
    }

    installProviderAndModelRoutes(services, eventBus)
    installAssistantRoutes(services, eventBus)
    installSessionAndMessageRoutes(services, eventBus)
    installConfigAndSelectionRoutes(services, eventBus)
}

private fun Route.installProviderAndModelRoutes(services: MioServerServices, eventBus: ServerEventBus) {
    route("/providers") {
        get { call.respond(services.providers.providers.first()) }
        post("/reorder") {
            val body = call.receive<IdListDto>()
            services.providers.reorder(body.ids)
            eventBus.invalidate(InvalidateScopes.PROVIDERS)
            call.respond(BoolResponseDto(true))
        }
        get("/{id}") {
            val id = call.requirePathParam("id") ?: return@get
            val item = services.providers.getById(id) ?: return@get call.respondNotFound("Provider '$id' not found")
            call.respond(item)
        }
        put("/{id}") {
            val id = call.requirePathParam("id") ?: return@put
            val provider = call.receive<Provider>().copy(id = id)
            val dialectErr = validateStrictDialectPatchJson(provider.protocolConfig).exceptionOrNull()
            if (dialectErr != null) {
                return@put call.respondError(
                    HttpStatusCode.BadRequest,
                    ApiErrorCodes.BAD_REQUEST,
                    dialectErr.message ?: "无效的协议方言配置（protocolConfig）",
                )
            }
            services.providers.upsert(provider)
            eventBus.invalidate(InvalidateScopes.PROVIDERS, id)
            call.respond(provider)
        }
        delete("/{id}") {
            val id = call.requirePathParam("id") ?: return@delete
            services.providers.delete(id)
            eventBus.invalidate(InvalidateScopes.PROVIDERS, id)
            call.respond(BoolResponseDto(true))
        }
    }

    route("/models") {
        get {
            val providerId = call.request.queryParameters["providerId"]
            val list = if (providerId.isNullOrBlank()) {
                services.models.models.first()
            } else {
                services.models.getByProvider(providerId)
            }
            call.respond(list)
        }
        get("/{id}") {
            val id = call.requirePathParam("id") ?: return@get
            val item = services.models.getById(id) ?: return@get call.respondNotFound("Model '$id' not found")
            call.respond(item)
        }
        put("/{id}") {
            val id = call.requirePathParam("id") ?: return@put
            val model = call.receive<ModelInfo>().copy(id = id)
            val dialectErr = validateStrictModelCapabilityDialect(model.capabilityConfig).exceptionOrNull()
            if (dialectErr != null) {
                return@put call.respondError(
                    HttpStatusCode.BadRequest,
                    ApiErrorCodes.BAD_REQUEST,
                    dialectErr.message ?: "无效的模型方言配置（capabilityConfig.dialect）",
                )
            }
            services.models.upsert(model)
            eventBus.invalidate(InvalidateScopes.MODELS, id)
            call.respond(model)
        }
        post {
            val model = call.receive<ModelInfo>()
            val dialectErr = validateStrictModelCapabilityDialect(model.capabilityConfig).exceptionOrNull()
            if (dialectErr != null) {
                return@post call.respondError(
                    HttpStatusCode.BadRequest,
                    ApiErrorCodes.BAD_REQUEST,
                    dialectErr.message ?: "无效的模型方言配置（capabilityConfig.dialect）",
                )
            }
            services.models.upsert(model)
            eventBus.invalidate(InvalidateScopes.MODELS, model.id)
            call.respond(model)
        }
        delete("/{id}") {
            val id = call.requirePathParam("id") ?: return@delete
            services.models.delete(id)
            eventBus.invalidate(InvalidateScopes.MODELS, id)
            call.respond(BoolResponseDto(true))
        }
    }
}

private fun Route.installAssistantRoutes(services: MioServerServices, eventBus: ServerEventBus) {
    route("/assistants") {
        get { call.respond(services.assistants.assistantsNow()) }
        get("/{id}") {
            val id = call.requirePathParam("id") ?: return@get
            val item = services.assistants.getById(id) ?: return@get call.respondNotFound("Assistant '$id' not found")
            call.respond(item)
        }
        put("/{id}") {
            val id = call.requirePathParam("id") ?: return@put
            val assistant = call.receive<Assistant>().copy(id = id)
            services.assistants.upsert(assistant)
            eventBus.invalidate(InvalidateScopes.ASSISTANTS, id)
            call.respond(assistant)
        }
        delete("/{id}") {
            val id = call.requirePathParam("id") ?: return@delete
            services.assistants.delete(id)
            eventBus.invalidate(InvalidateScopes.ASSISTANTS, id)
            eventBus.invalidate(InvalidateScopes.SESSIONS)
            call.respond(BoolResponseDto(true))
        }
        post("/{id}/copy") {
            val id = call.requirePathParam("id") ?: return@post
            val copied = services.assistants.copy(id) ?: return@post call.respondNotFound("Assistant '$id' not found")
            eventBus.invalidate(InvalidateScopes.ASSISTANTS, copied.id)
            call.respond(copied)
        }
        get("/{id}/session-ids") {
            val id = call.requirePathParam("id") ?: return@get
            call.respond(IdListDto(services.sessions.sessionIdsOfAssistant(id)))
        }
    }
}

private fun Route.installSessionAndMessageRoutes(services: MioServerServices, eventBus: ServerEventBus) {
    route("/sessions") {
        get {
            val assistantId = call.request.queryParameters["assistantId"]
            val parentId = call.request.queryParameters["parentSessionId"]
            val list = when {
                !parentId.isNullOrBlank() -> services.sessions.observeChildren(parentId).first()
                !assistantId.isNullOrBlank() -> services.sessions.observeByAssistant(assistantId).first()
                else -> services.sessions.observeMainSessions().first()
            }
            call.respond(list)
        }
        post("/batch-delete") {
            val body = call.receive<IdListDto>()
            val lifecycle = services.sessionLifecycle
            if (lifecycle != null) lifecycle.deleteSessions(body.ids) else services.sessions.delete(body.ids)
            eventBus.invalidate(InvalidateScopes.SESSIONS)
            call.respond(BoolResponseDto(true))
        }
        post("/batch-pin") {
            val body = call.receive<BatchPinnedDto>()
            services.sessions.setPinned(body.ids, body.pinned)
            eventBus.invalidate(InvalidateScopes.SESSIONS)
            call.respond(BoolResponseDto(true))
        }
        get("/{id}") {
            val id = call.requirePathParam("id") ?: return@get
            val session = services.sessions.getById(id) ?: return@get call.respondNotFound("Session '$id' not found")
            call.respond(session)
        }
        put("/{id}") {
            val id = call.requirePathParam("id") ?: return@put
            val raw = call.receive<kotlinx.serialization.json.JsonObject>()
            val rawCfg = raw["config"] as? kotlinx.serialization.json.JsonObject
            if (rawCfg != null) {
                try {
                    sanitizeSessionConfigUpdate(rawCfg)
                } catch (err: IllegalArgumentException) {
                    return@put call.respondError(
                        HttpStatusCode.BadRequest,
                        ApiErrorCodes.BAD_REQUEST,
                        err.message ?: "无效的会话配置",
                    )
                }
            }
            val session = ServerProtocol.json.decodeFromJsonElement(ChatSession.serializer(), raw).copy(id = id)
            services.sessions.upsert(session)
            eventBus.invalidate(InvalidateScopes.SESSIONS, id)
            call.respond(session)
        }
        delete("/{id}") {
            val id = call.requirePathParam("id") ?: return@delete
            val lifecycle = services.sessionLifecycle
            if (lifecycle != null) lifecycle.deleteSessions(listOf(id)) else services.sessions.delete(id)
            eventBus.invalidate(InvalidateScopes.SESSIONS, id)
            call.respond(BoolResponseDto(true))
        }
        patch("/{id}/title") {
            val id = call.requirePathParam("id") ?: return@patch
            val body = call.receive<RenameDto>()
            services.sessions.rename(id, body.title)
            eventBus.invalidate(InvalidateScopes.SESSIONS, id)
            call.respond(BoolResponseDto(true))
        }
        patch("/{id}/assistant") {
            val id = call.requirePathParam("id") ?: return@patch
            val body = call.receive<NameDto>()
            services.sessions.setAssistant(id, body.name.ifBlank { null })
            eventBus.invalidate(InvalidateScopes.SESSIONS, id)
            call.respond(BoolResponseDto(true))
        }
        patch("/{id}/pinned") {
            val id = call.requirePathParam("id") ?: return@patch
            val body = call.receive<SetPinnedDto>()
            services.sessions.setPinned(id, body.pinned)
            eventBus.invalidate(InvalidateScopes.SESSIONS, id)
            call.respond(BoolResponseDto(true))
        }
        put("/{id}/config") {
            val id = call.requirePathParam("id") ?: return@put
            val raw = call.receive<kotlinx.serialization.json.JsonObject>()
            val sanitized = try {
                sanitizeSessionConfigUpdate(raw)
            } catch (err: IllegalArgumentException) {
                return@put call.respondError(
                    HttpStatusCode.BadRequest,
                    ApiErrorCodes.BAD_REQUEST,
                    err.message ?: "无效的会话配置补丁",
                )
            }
            val existing = services.sessions.getById(id)
                ?: return@put call.respondNotFound("Session '$id' not found")
            val merged = (existing.config ?: services.config.global()).applySparsePatch(sanitized)
            services.sessions.updateConfig(id) { merged }
            eventBus.invalidate(InvalidateScopes.SESSIONS, id)
            call.respond(services.sessions.getById(id)?.config ?: merged)
        }
        post("/{id}/config/reset") {
            val id = call.requirePathParam("id") ?: return@post
            if (services.sessions.getById(id) == null) {
                return@post call.respondNotFound("Session '$id' not found")
            }
            services.sessions.resetConfigToGlobal(id)
            eventBus.invalidate(InvalidateScopes.SESSIONS, id)
            call.respond(BoolResponseDto(true))
        }
        post("/{id}/touch") {
            val id = call.requirePathParam("id") ?: return@post
            services.sessions.touch(id)
            eventBus.invalidate(InvalidateScopes.SESSIONS, id)
            call.respond(BoolResponseDto(true))
        }
        post("/{id}/branch") {
            val id = call.requirePathParam("id") ?: return@post
            val fork = services.sessionFork ?: return@post call.respondNotImplemented("sessionFork")
            val newId = fork.branchSession(id)
            if (newId != null) eventBus.invalidate(InvalidateScopes.SESSIONS, newId)
            call.respond(SessionBranchResponseDto(newId))
        }
        get("/{id}/messages") {
            val id = call.requirePathParam("id") ?: return@get
            call.respond(services.messages.getTimeline(id))
        }
        post("/{id}/messages/window") {
            val id = call.requirePathParam("id") ?: return@post
            val req = call.receive<TimelineWindowRequest>()
            call.respond(services.messages.getWindow(id, req))
        }
        get("/{id}/messages/exists") {
            val id = call.requirePathParam("id") ?: return@get
            call.respond(BoolResponseDto(services.messages.hasAnyMessage(id)))
        }
        post("/{id}/messages/user") {
            val id = call.requirePathParam("id") ?: return@post
            val body = call.receive<AppendUserDto>()
            val msg = services.messages.appendUser(id, body.id, body.parts, body.source)
            eventBus.invalidate(InvalidateScopes.MESSAGES, id)
            call.respond(HttpStatusCode.Created, msg)
        }
    }

    route("/messages") {
        get("/{id}/versions") {
            val id = call.requirePathParam("id") ?: return@get
            call.respond(services.messages.versionsOf(id))
        }
        post("/{id}/select") {
            val id = call.requirePathParam("id") ?: return@post
            val sid = services.messages.sessionIdOf(id)
            if (sid != null && services.messages.hasUserMessage(sid)) {
                call.respond(BoolResponseDto(false))
                return@post
            }
            services.messages.selectVersion(id)
            eventBus.invalidate(InvalidateScopes.MESSAGES, sid)
            call.respond(BoolResponseDto(true))
        }
        put("/{id}") {
            val id = call.requirePathParam("id") ?: return@put
            val body = call.receive<EditPartsDto>()
            val sid = services.messages.sessionIdOf(id)
            val updated = services.messages.editMessage(id, body.parts)
            eventBus.invalidate(InvalidateScopes.MESSAGES, sid)
            call.respond(updated)
        }
        delete("/{id}") {
            val id = call.requirePathParam("id") ?: return@delete
            val sid = services.messages.sessionIdOf(id)
            services.messages.delete(id)
            eventBus.invalidate(InvalidateScopes.MESSAGES, sid)
            call.respond(BoolResponseDto(true))
        }
        post("/{id}/reset-after") {
            val id = call.requirePathParam("id") ?: return@post
            val sid = services.messages.sessionIdOf(id)
            services.messages.resetAfter(id)
            eventBus.invalidate(InvalidateScopes.MESSAGES, sid)
            call.respond(BoolResponseDto(true))
        }
        post("/unfold-summary") {
            val body = call.receive<UnfoldSummaryDto>()
            val sid = services.messages.sessionIdOf(body.summaryId)
            services.messages.unfoldSummary(body.summaryId)
            eventBus.invalidate(InvalidateScopes.MESSAGES, sid)
            call.respond(BoolResponseDto(true))
        }
        post("/attachment-referenced") {
            val body = call.receive<AttachmentRefQueryDto>()
            call.respond(BoolResponseDto(services.messages.isAttachmentReferenced(body.path)))
        }
    }
}

private fun Route.installConfigAndSelectionRoutes(services: MioServerServices, eventBus: ServerEventBus) {
    route("/config") {
        get { call.respond(services.config.global()) }
        put {
            val raw = call.receive<kotlinx.serialization.json.JsonObject>()
            val sanitized = try {
                sanitizeSessionConfigUpdate(raw)
            } catch (err: IllegalArgumentException) {
                return@put call.respondError(
                    HttpStatusCode.BadRequest,
                    ApiErrorCodes.BAD_REQUEST,
                    err.message ?: "无效的全局配置补丁",
                )
            }
            services.config.updateGlobal { current -> current.applySparsePatch(sanitized) }
            eventBus.invalidate(InvalidateScopes.CONFIG)
            eventBus.invalidate(InvalidateScopes.SESSIONS)
            call.respond(services.config.global())
        }
    }

    route("/selection") {
        get {
            val snap = services.selection.startupSnapshot()
            call.respond(
                SelectionDto(
                    modelId = services.selection.modelId.first().ifBlank { snap.modelId },
                    assistantId = services.selection.assistantId.first().ifBlank { snap.assistantId },
                    sessionId = services.selection.sessionId.first().ifBlank { snap.sessionId },
                    restoreLastSession = snap.restoreLastSession,
                ),
            )
        }
        put {
            val body = call.receive<SetSelectionDto>()
            val modelId = body.modelId
            val assistantId = body.assistantId
            val sessionId = body.sessionId
            if (modelId != null) services.selection.setModelId(modelId)
            when {
                assistantId != null && sessionId != null ->
                    services.selection.setAssistantAndSession(assistantId, sessionId)
                assistantId != null -> services.selection.setAssistantId(assistantId)
                sessionId != null -> services.selection.setSessionId(sessionId)
            }
            eventBus.invalidate(InvalidateScopes.SELECTION)
            call.respond(BoolResponseDto(true))
        }
    }
}
