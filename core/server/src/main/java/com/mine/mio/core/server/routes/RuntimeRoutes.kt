package com.mine.mio.core.server.routes

import com.mine.mio.core.domain.greeting.GreetingPreview
import com.mine.mio.core.domain.session.NewChat
import com.mine.mio.core.domain.session.SendChat
import com.mine.mio.core.domain.session.SendChatResult
import com.mine.mio.core.server.MioServerServices
import com.mine.mio.core.server.ServerEventBus
import com.mine.mio.core.server.SessionLiveBridge
import com.mine.mio.core.server.api.ApiErrorCodes
import com.mine.mio.core.server.api.ApprovalResolveDto
import com.mine.mio.core.server.api.BoolResponseDto
import com.mine.mio.core.server.api.ChooseModelDto
import com.mine.mio.core.server.api.DeleteMessageDto
import com.mine.mio.core.server.api.EditMessageDto
import com.mine.mio.core.server.api.InvalidateScopes
import com.mine.mio.core.server.api.NewChatDto
import com.mine.mio.core.server.api.PermissionChallengeDto
import com.mine.mio.core.server.api.PermissionChangeRequestDto
import com.mine.mio.core.server.api.QuestionAnswerDto
import com.mine.mio.core.server.api.RegenerateDto
import com.mine.mio.core.server.api.RegenerateResponseDto
import com.mine.mio.core.server.api.RunIdResponseDto
import com.mine.mio.core.server.api.SelectVersionDto
import com.mine.mio.core.server.api.SendChatDto
import com.mine.mio.core.server.api.SendChatResponseDto
import com.mine.mio.core.server.api.ServerEvent
import com.mine.mio.core.server.api.ServerEventEnvelope
import com.mine.mio.core.server.api.ServerProtocol
import com.mine.mio.core.server.api.sessionIdOrNull
import com.mine.mio.core.server.api.StopAndSendPendingDto
import com.mine.mio.core.server.api.SubmitCardDto
import com.mine.mio.core.server.api.SubmitExternalDto
import com.mine.mio.core.server.api.TakePendingResponseDto
import io.ktor.http.HttpStatusCode
import io.ktor.server.request.receive
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.delete
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.server.routing.route
import io.ktor.server.sse.sse
import io.ktor.sse.ServerSentEvent
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

internal fun Route.installRuntimeRoutes(
    services: MioServerServices,
    eventBus: ServerEventBus,
    bridge: SessionLiveBridge,
) {
    route("/sessions") {
        post("/new") {
            val send = services.sessionSend ?: return@post call.respondNotImplemented("sessionSend")
            val body = call.receive<NewChatDto>()
            val created = try {
                send.create(
                    NewChat(
                        assistantId = body.assistantId,
                        modelId = body.modelId,
                        workspace = body.workspace,
                        workspaceId = body.workspaceId,
                        draftConfig = body.draftConfig,
                    ),
                )
            } catch (err: IllegalArgumentException) {
                return@post call.respondError(
                    HttpStatusCode.BadRequest,
                    ApiErrorCodes.BAD_REQUEST,
                    err.message ?: "无效的会话初始配置",
                )
            }
            eventBus.invalidate(InvalidateScopes.SESSIONS, created.id)
            call.respond(HttpStatusCode.Created, created)
        }
        post("/send") {
            val send = services.sessionSend ?: return@post call.respondNotImplemented("sessionSend")
            val body = call.receive<SendChatDto>()
            val result = try {
                send.send(
                    SendChat(
                        sessionId = body.sessionId,
                        newChat = NewChat(
                            assistantId = body.newChat.assistantId,
                            modelId = body.newChat.modelId,
                            workspace = body.newChat.workspace,
                            workspaceId = body.newChat.workspaceId,
                            draftConfig = body.newChat.draftConfig,
                        ),
                        parts = body.parts,
                        requestId = body.requestId,
                        greeting = body.greeting?.let { GreetingPreview(it.texts, it.selectedIndex) },
                    ),
                )
            } catch (err: IllegalArgumentException) {
                return@post call.respondError(
                    HttpStatusCode.BadRequest,
                    ApiErrorCodes.BAD_REQUEST,
                    err.message ?: "无效的会话初始配置",
                )
            }
            when (result) {
                is SendChatResult.Accepted -> {
                    eventBus.invalidate(InvalidateScopes.SESSIONS, result.sessionId)
                    // 仅当未桥接 RuntimeTimelineUpdates（轻量测试桩）且未入排队时兼容发出；
                    // 生产服务端由 UserTurnPreparation 真正落库后经 RuntimeTimeline 精准推送，避免抢跑清空乐观消息（C1）。
                    if (services.runtimeTimelineUpdates == null && !result.queued) {
                        eventBus.invalidate(InvalidateScopes.MESSAGES, result.sessionId)
                    }
                    call.respond(
                        SendChatResponseDto(
                            accepted = true,
                            sessionId = result.sessionId,
                            runId = result.runId,
                            queued = result.queued,
                        ),
                    )
                }
                is SendChatResult.Rejected -> call.respond(
                    HttpStatusCode.Conflict,
                    SendChatResponseDto(accepted = false, message = result.message),
                )
            }
        }
        post("/{id}/watch") {
            val id = call.requirePathParam("id") ?: return@post
            call.respond(bridge.watch(id))
        }
        post("/{id}/unwatch") {
            val id = call.requirePathParam("id") ?: return@post
            bridge.unwatch(id)
            call.respond(BoolResponseDto(true))
        }
        get("/{id}/snapshot") {
            val id = call.requirePathParam("id") ?: return@get
            call.respond(bridge.snapshot(id))
        }
        get("/{id}/permission") {
            val id = call.requirePathParam("id") ?: return@get
            val perms = services.sessionPermissions ?: return@get call.respondNotImplemented("sessionPermissions")
            call.respond(perms.observe(id).first())
        }
        post("/{id}/permission") {
            val id = call.requirePathParam("id") ?: return@post
            val perms = services.sessionPermissions ?: return@post call.respondNotImplemented("sessionPermissions")
            val body = call.receive<PermissionChangeRequestDto>()
            // 申请切换至 FULL 需当前会话已有审批宿主；先保活观察桥，确保云端审批宿主在位。
            bridge.ensureWatched(id, incrementRef = false)
            perms.requestChange(id, body.mode)
            call.respond(perms.observe(id).first())
        }
        post("/{id}/permission/confirm") {
            val id = call.requirePathParam("id") ?: return@post
            val perms = services.sessionPermissions ?: return@post call.respondNotImplemented("sessionPermissions")
            val body = call.receive<PermissionChallengeDto>()
            perms.confirmChange(id, body.challengeId)
            call.respond(perms.observe(id).first())
        }
        post("/{id}/permission/cancel") {
            val id = call.requirePathParam("id") ?: return@post
            val perms = services.sessionPermissions ?: return@post call.respondNotImplemented("sessionPermissions")
            val body = call.receive<PermissionChallengeDto>()
            perms.cancelChange(id, body.challengeId)
            call.respond(perms.observe(id).first())
        }
        get("/{id}/pending") {
            val id = call.requirePathParam("id") ?: return@get
            val cmds = services.agentCommands ?: return@get call.respondNotImplemented("agentCommands")
            call.respond(cmds.pending(id).first().map { it.toDto() })
        }
        post("/{id}/pending/{pendingId}/promote") {
            val id = call.requirePathParam("id") ?: return@post
            val pendingId = call.requirePathParam("pendingId") ?: return@post
            val cmds = services.agentCommands ?: return@post call.respondNotImplemented("agentCommands")
            call.respond(BoolResponseDto(cmds.promote(id, pendingId)))
        }
        delete("/{id}/pending/{pendingId}") {
            val id = call.requirePathParam("id") ?: return@delete
            val pendingId = call.requirePathParam("pendingId") ?: return@delete
            val cmds = services.agentCommands ?: return@delete call.respondNotImplemented("agentCommands")
            call.respond(BoolResponseDto(cmds.removePending(id, pendingId)))
        }
        post("/{id}/pending/{pendingId}/take") {
            val id = call.requirePathParam("id") ?: return@post
            val pendingId = call.requirePathParam("pendingId") ?: return@post
            val cmds = services.agentCommands ?: return@post call.respondNotImplemented("agentCommands")
            call.respond(TakePendingResponseDto(cmds.takePending(id, pendingId)))
        }
        post("/{id}/pending/stop-and-send") {
            val id = call.requirePathParam("id") ?: return@post
            val cmds = services.agentCommands ?: return@post call.respondNotImplemented("agentCommands")
            val body = call.receive<StopAndSendPendingDto>()
            call.respond(BoolResponseDto(cmds.stopAndSendPending(id, body.expectedRunId, body.pendingId)))
        }
        get("/{id}/todos") {
            val id = call.requirePathParam("id") ?: return@get
            val todos = services.todos ?: return@get call.respondNotImplemented("todos")
            todos.preload(id)
            call.respond(todos.list(id).first())
        }
        post("/{id}/submit") {
            val id = call.requirePathParam("id") ?: return@post
            val cmds = services.agentCommands ?: return@post call.respondNotImplemented("agentCommands")
            val body = call.receive<SubmitExternalDto>()
            val runId = cmds.submitExternal(id, body.parts)
            if (services.runtimeTimelineUpdates == null) {
                eventBus.invalidate(InvalidateScopes.MESSAGES, id)
            }
            call.respond(RunIdResponseDto(runId))
        }
        post("/{id}/submit-card") {
            val id = call.requirePathParam("id") ?: return@post
            val cmds = services.agentCommands ?: return@post call.respondNotImplemented("agentCommands")
            val body = call.receive<SubmitCardDto>()
            cmds.submitCard(id, body.text)
            eventBus.invalidate(InvalidateScopes.MESSAGES, id)
            call.respond(BoolResponseDto(true))
        }
        post("/{id}/stop") {
            val id = call.requirePathParam("id") ?: return@post
            val cmds = services.agentCommands ?: return@post call.respondNotImplemented("agentCommands")
            cmds.stopSession(id)
            call.respond(BoolResponseDto(true))
        }
        post("/{id}/cancel") {
            val id = call.requirePathParam("id") ?: return@post
            val cmds = services.agentCommands ?: return@post call.respondNotImplemented("agentCommands")
            call.respond(BoolResponseDto(cmds.cancelSession(id)))
        }
        post("/{id}/regenerate") {
            val id = call.requirePathParam("id") ?: return@post
            val cmds = services.agentCommands ?: return@post call.respondNotImplemented("agentCommands")
            val body = call.receive<RegenerateDto>()
            val runId = cmds.regenerate(id, body.messageId, body.replyId)
            if (services.runtimeTimelineUpdates == null) {
                eventBus.invalidate(InvalidateScopes.MESSAGES, id)
            }
            call.respond(RegenerateResponseDto(runId))
        }
        post("/{id}/edit") {
            val id = call.requirePathParam("id") ?: return@post
            val cmds = services.agentCommands ?: return@post call.respondNotImplemented("agentCommands")
            val body = call.receive<EditMessageDto>()
            cmds.edit(id, body.messageId, body.text)
            eventBus.invalidate(InvalidateScopes.MESSAGES, id)
            call.respond(BoolResponseDto(true))
        }
        post("/{id}/delete-message") {
            val id = call.requirePathParam("id") ?: return@post
            val cmds = services.agentCommands ?: return@post call.respondNotImplemented("agentCommands")
            val body = call.receive<DeleteMessageDto>()
            cmds.deleteMessage(id, body.messageId)
            eventBus.invalidate(InvalidateScopes.MESSAGES, id)
            call.respond(BoolResponseDto(true))
        }
        post("/{id}/select-version") {
            val id = call.requirePathParam("id") ?: return@post
            val cmds = services.agentCommands ?: return@post call.respondNotImplemented("agentCommands")
            val body = call.receive<SelectVersionDto>()
            if (services.messages.hasUserMessage(id)) {
                call.respond(BoolResponseDto(false))
                return@post
            }
            cmds.selectVersion(id, body.versionId)
            eventBus.invalidate(InvalidateScopes.MESSAGES, id)
            call.respond(BoolResponseDto(true))
        }
        post("/{id}/compress") {
            val id = call.requirePathParam("id") ?: return@post
            val cmds = services.agentCommands ?: return@post call.respondNotImplemented("agentCommands")
            val outcome = cmds.compress(id)
            eventBus.invalidate(InvalidateScopes.MESSAGES, id)
            call.respond(outcome.toDto())
        }
        post("/{id}/enqueue") {
            val id = call.requirePathParam("id") ?: return@post
            val cmds = services.agentCommands ?: return@post call.respondNotImplemented("agentCommands")
            val body = call.receive<SubmitExternalDto>()
            call.respond(BoolResponseDto(cmds.enqueue(id, body.parts)))
        }
        // 兼容端点：外部脚本仍可单会话直连，底层已统一复用 SessionLiveBridge + 全局 ServerEventBus。
        sse("/{id}/stream") {
            val sessionId = call.parameters["id"]?.takeIf { it.isNotBlank() } ?: return@sse
            val sendMutex = Mutex()
            suspend fun pushEnvelope(envelope: ServerEventEnvelope) {
                sendMutex.withLock {
                    send(
                        ServerSentEvent(
                            data = ServerProtocol.json.encodeToString(envelope),
                            event = "session",
                            id = envelope.seq.toString(),
                        ),
                    )
                }
            }
            val initial = bridge.watch(sessionId)
            try {
                pushEnvelope(
                    ServerEventEnvelope(
                        seq = 0L,
                        timestampMs = System.currentTimeMillis(),
                        event = ServerEvent.SessionSnapshot(initial),
                    ),
                )
                val heartbeat = launch {
                    while (true) {
                        delay(15_000L)
                        pushEnvelope(
                            ServerEventEnvelope(
                                seq = 0L,
                                timestampMs = System.currentTimeMillis(),
                                event = ServerEvent.Heartbeat(System.currentTimeMillis()),
                            ),
                        )
                    }
                }
                try {
                    eventBus.events.collect { envelope ->
                        if (envelope.event.sessionIdOrNull() == sessionId) pushEnvelope(envelope)
                    }
                } finally {
                    heartbeat.cancel()
                }
            } finally {
                kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) {
                    bridge.unwatch(sessionId)
                }
            }
        }
    }

    post("/models/choose") {
        val cmds = services.agentCommands ?: return@post call.respondNotImplemented("agentCommands")
        val body = call.receive<ChooseModelDto>()
        cmds.chooseModel(body.sessionId, body.assistantId, body.modelId)
        eventBus.invalidate(InvalidateScopes.ASSISTANTS, body.assistantId)
        body.sessionId?.let { eventBus.invalidate(InvalidateScopes.SESSIONS, it) }
        call.respond(BoolResponseDto(true))
    }

    post("/approvals/{requestId}") {
        val requestId = call.requirePathParam("requestId") ?: return@post
        val body = call.receive<ApprovalResolveDto>()
        val ok = bridge.resolveApproval(body.sessionId, requestId, body.allow, body.rememberPattern)
        call.respond(BoolResponseDto(ok))
    }

    post("/questions/{questionId}") {
        val questionId = call.requirePathParam("questionId") ?: return@post
        val body = call.receive<QuestionAnswerDto>()
        val ok = bridge.answerQuestion(body.sessionId, questionId, body.answer)
        call.respond(BoolResponseDto(ok))
    }

    route("/runs") {
        get {
            val queries = services.agentQueries ?: return@get call.respondNotImplemented("agentQueries")
            call.respond(queries.runs().map { it.toDto() })
        }
        get("/{runId}") {
            val runId = call.requirePathParam("runId") ?: return@get
            val queries = services.agentQueries ?: return@get call.respondNotImplemented("agentQueries")
            val run = queries.run(runId) ?: return@get call.respondNotFound("Run '$runId' not found")
            call.respond(run.toDto())
        }
        post("/{runId}/cancel") {
            val runId = call.requirePathParam("runId") ?: return@post
            val cmds = services.agentCommands ?: return@post call.respondNotImplemented("agentCommands")
            call.respond(BoolResponseDto(cmds.cancelRun(runId)))
        }
    }
}
