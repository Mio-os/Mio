package com.mine.mio.core.server.routes

import com.mine.mio.core.domain.repository.AutomationCreateResult
import com.mine.mio.core.domain.repository.AutomationScopeResult
import com.mine.mio.core.model.AutomationTarget
import com.mine.mio.core.model.AutomationTask
import com.mine.mio.core.server.MioServerServices
import com.mine.mio.core.server.ServerEventBus
import com.mine.mio.core.server.api.ApiErrorCodes
import com.mine.mio.core.server.api.AutomationBindingPatchDto
import com.mine.mio.core.server.api.AutomationConfigBaseResponseDto
import com.mine.mio.core.server.api.AutomationCreateDto
import com.mine.mio.core.server.api.AutomationManualRunDto
import com.mine.mio.core.server.api.AutomationScopeDto
import com.mine.mio.core.server.api.BoolResponseDto
import com.mine.mio.core.server.api.InvalidateScopes
import com.mine.mio.core.server.api.NameDto
import com.mine.mio.core.server.api.StringValueDto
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
import kotlinx.coroutines.flow.first

internal fun Route.installAutomationRoutes(services: MioServerServices, eventBus: ServerEventBus) {
    route("/automations") {
        get {
            val repo = services.automations ?: return@get call.respondNotImplemented("automations")
            call.respond(repo.tasks.first())
        }
        get("/config-base") {
            val repo = services.automations ?: return@get call.respondNotImplemented("automations")
            val rawAnchorType = call.request.queryParameters["anchorType"].orEmpty().trim()
            val anchorId = call.request.queryParameters["anchorId"].orEmpty().trim()
            val anchorType = when {
                rawAnchorType.isEmpty() || rawAnchorType.equals("GLOBAL", ignoreCase = true) -> "GLOBAL"
                rawAnchorType.equals("SESSION", ignoreCase = true) -> "SESSION"
                else -> rawAnchorType
            }
            val baseline = repo.observeConfigBase(anchorType, anchorId).first()
            call.respond(AutomationConfigBaseResponseDto(baseline))
        }
        get("/execution-error/{sessionId}") {
            val repo = services.automations ?: return@get call.respondNotImplemented("automations")
            val sid = call.requirePathParam("sessionId") ?: return@get
            call.respond(StringValueDto(repo.observeExecutionError(sid).first()))
        }
        post("/create") {
            val repo = services.automations ?: return@post call.respondNotImplemented("automations")
            val body = call.receive<AutomationCreateDto>()
            val result = repo.createWithBindings(body.task, body.overrides, body.sessionAssistantId)
            if (result == AutomationCreateResult.CREATED) {
                eventBus.invalidate(InvalidateScopes.AUTOMATIONS, body.task.id)
            }
            call.respond(StringValueDto(result.name))
        }
        get("/{id}") {
            val repo = services.automations ?: return@get call.respondNotImplemented("automations")
            val id = call.requirePathParam("id") ?: return@get
            val item = repo.getById(id) ?: return@get call.respondNotFound("Automation '$id' not found")
            call.respond(item)
        }
        put("/{id}") {
            val repo = services.automations ?: return@put call.respondNotImplemented("automations")
            val id = call.requirePathParam("id") ?: return@put
            val task = call.receive<AutomationTask>().copy(id = id)
            repo.upsert(task)
            eventBus.invalidate(InvalidateScopes.AUTOMATIONS, id)
            call.respond(task)
        }
        post("/{id}/copy") {
            val repo = services.automations ?: return@post call.respondNotImplemented("automations")
            val id = call.requirePathParam("id") ?: return@post
            val body = call.receive<NameDto>()
            repo.copyTask(id, body.name)
            eventBus.invalidate(InvalidateScopes.AUTOMATIONS)
            call.respond(BoolResponseDto(true))
        }
        patch("/{id}/scope") {
            val repo = services.automations ?: return@patch call.respondNotImplemented("automations")
            val id = call.requirePathParam("id") ?: return@patch
            val body = call.receive<AutomationScopeDto>()
            val target = when (body.anchorType) {
                "GLOBAL" -> AutomationTarget.All
                "SESSION" -> AutomationTarget.Session(body.anchorId, body.assistantId.orEmpty())
                else -> return@patch call.respondError(
                    io.ktor.http.HttpStatusCode.BadRequest,
                    com.mine.mio.core.server.api.ApiErrorCodes.BAD_REQUEST,
                    "Unknown anchorType '${body.anchorType}'",
                )
            }
            val result = repo.setScope(id, target)
            if (result == AutomationScopeResult.APPLIED) {
                eventBus.invalidate(InvalidateScopes.AUTOMATIONS, id)
            }
            call.respond(StringValueDto(result.name))
        }
        patch("/{id}/binding") {
            val repo = services.automations ?: return@patch call.respondNotImplemented("automations")
            val id = call.requirePathParam("id") ?: return@patch
            val body = call.receive<AutomationBindingPatchDto>()
            repo.patchBindingField(id, body.fieldName, body.values)
            eventBus.invalidate(InvalidateScopes.AUTOMATIONS, id)
            call.respond(BoolResponseDto(true))
        }
        post("/{id}/run") {
            val manual = services.manualAutomation ?: return@post call.respondNotImplemented("manualAutomation")
            val id = call.requirePathParam("id") ?: return@post
            val body = call.receive<AutomationManualRunDto>()
            val childSessionId = try {
                manual.start(id, body.sessionId)
            } catch (e: IllegalArgumentException) {
                return@post call.respondError(
                    HttpStatusCode.BadRequest,
                    ApiErrorCodes.BAD_REQUEST,
                    e.message ?: "Invalid automation run request",
                )
            } catch (e: IllegalStateException) {
                return@post call.respondError(
                    HttpStatusCode.Conflict,
                    ApiErrorCodes.CONFLICT,
                    e.message ?: "Automation task cannot run",
                )
            }
            eventBus.invalidate(InvalidateScopes.AUTOMATIONS, id)
            eventBus.invalidate(InvalidateScopes.SESSIONS)
            call.respond(StringValueDto(childSessionId))
        }
        delete("/{id}") {
            val repo = services.automations ?: return@delete call.respondNotImplemented("automations")
            val id = call.requirePathParam("id") ?: return@delete
            repo.delete(id)
            eventBus.invalidate(InvalidateScopes.AUTOMATIONS, id)
            call.respond(BoolResponseDto(true))
        }
    }
}
