package com.mine.mio.core.server.routes

import com.mine.mio.core.model.AutomationTask
import com.mine.mio.core.model.FlowGraph
import com.mine.mio.core.model.McpServer
import com.mine.mio.core.model.RegexScript
import com.mine.mio.core.model.TavernPreset
import com.mine.mio.core.model.WorldBook
import com.mine.mio.core.server.MioServerServices
import com.mine.mio.core.server.ServerEventBus
import com.mine.mio.core.server.api.BoolResponseDto
import com.mine.mio.core.server.api.BundledSkillDto
import com.mine.mio.core.server.api.InvalidateScopes
import com.mine.mio.core.server.api.NameDto
import com.mine.mio.core.server.api.SkillListDto
import com.mine.mio.core.server.api.SkillPathDto
import com.mine.mio.core.server.api.SkillTextWriteDto
import com.mine.mio.core.server.api.StringValueDto
import com.mine.mio.core.server.api.ToolDescriptionOverrideDto
import com.mine.mio.core.server.api.ToolSettingsDto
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

internal fun Route.installAssetRoutes(services: MioServerServices, eventBus: ServerEventBus) {
    installPromptAssetRoutes(services, eventBus)
    installSkillAndMcpRoutes(services, eventBus)
    installFlowAutomationAndStatsRoutes(services, eventBus)
}

private fun Route.installPromptAssetRoutes(services: MioServerServices, eventBus: ServerEventBus) {
    route("/presets") {
        get {
            val repo = services.presets ?: return@get call.respondNotImplemented("presets")
            call.respond(repo.presets.first())
        }
        get("/{id}") {
            val repo = services.presets ?: return@get call.respondNotImplemented("presets")
            val id = call.requirePathParam("id") ?: return@get
            val item = repo.getById(id) ?: return@get call.respondNotFound("Preset '$id' not found")
            call.respond(item)
        }
        put("/{id}") {
            val repo = services.presets ?: return@put call.respondNotImplemented("presets")
            val id = call.requirePathParam("id") ?: return@put
            val preset = call.receive<TavernPreset>().copy(id = id)
            repo.upsert(preset)
            eventBus.invalidate(InvalidateScopes.PRESETS, id)
            call.respond(preset)
        }
        delete("/{id}") {
            val repo = services.presets ?: return@delete call.respondNotImplemented("presets")
            val id = call.requirePathParam("id") ?: return@delete
            repo.delete(id)
            eventBus.invalidate(InvalidateScopes.PRESETS, id)
            call.respond(BoolResponseDto(true))
        }
    }

    route("/worldbooks") {
        get {
            val repo = services.worldBooks ?: return@get call.respondNotImplemented("worldBooks")
            val assistantId = call.request.queryParameters["assistantId"]
            val list = if (assistantId.isNullOrBlank()) repo.globalWorldBooks.first() else repo.getPrivateForAssistant(assistantId)
            call.respond(list)
        }
        post("/private/{assistantId}/ensure") {
            val repo = services.worldBooks ?: return@post call.respondNotImplemented("worldBooks")
            val aid = call.requirePathParam("assistantId") ?: return@post
            val id = repo.ensurePrivateBook(aid)
            eventBus.invalidate(InvalidateScopes.WORLDBOOKS, id)
            call.respond(StringValueDto(id))
        }
        get("/{id}") {
            val repo = services.worldBooks ?: return@get call.respondNotImplemented("worldBooks")
            val id = call.requirePathParam("id") ?: return@get
            val item = repo.getById(id) ?: return@get call.respondNotFound("WorldBook '$id' not found")
            call.respond(item)
        }
        put("/{id}") {
            val repo = services.worldBooks ?: return@put call.respondNotImplemented("worldBooks")
            val id = call.requirePathParam("id") ?: return@put
            val book = call.receive<WorldBook>().copy(id = id)
            repo.upsert(book)
            eventBus.invalidate(InvalidateScopes.WORLDBOOKS, id)
            call.respond(book)
        }
        delete("/{id}") {
            val repo = services.worldBooks ?: return@delete call.respondNotImplemented("worldBooks")
            val id = call.requirePathParam("id") ?: return@delete
            repo.delete(id)
            eventBus.invalidate(InvalidateScopes.WORLDBOOKS, id)
            call.respond(BoolResponseDto(true))
        }
    }

    route("/regex") {
        get {
            val repo = services.regexes ?: return@get call.respondNotImplemented("regexes")
            val owner = call.request.queryParameters["assistantId"]
            val preset = call.request.queryParameters["presetId"]
            val group = call.request.queryParameters["groupId"]
            val list = when {
                !owner.isNullOrBlank() -> repo.getPrivateForAssistant(owner)
                !preset.isNullOrBlank() -> repo.getByPreset(preset)
                !group.isNullOrBlank() -> repo.observeByGroup(group).first()
                else -> repo.globalScripts.first()
            }
            call.respond(list)
        }
        get("/{id}") {
            val repo = services.regexes ?: return@get call.respondNotImplemented("regexes")
            val id = call.requirePathParam("id") ?: return@get
            val item = repo.getById(id) ?: return@get call.respondNotFound("Regex '$id' not found")
            call.respond(item)
        }
        put("/{id}") {
            val repo = services.regexes ?: return@put call.respondNotImplemented("regexes")
            val id = call.requirePathParam("id") ?: return@put
            val script = call.receive<RegexScript>().copy(id = id)
            repo.upsert(script)
            eventBus.invalidate(InvalidateScopes.REGEX, id)
            call.respond(script)
        }
        delete("/{id}") {
            val repo = services.regexes ?: return@delete call.respondNotImplemented("regexes")
            val id = call.requirePathParam("id") ?: return@delete
            repo.delete(id)
            eventBus.invalidate(InvalidateScopes.REGEX, id)
            call.respond(BoolResponseDto(true))
        }
    }

    route("/regex-groups") {
        get {
            val repo = services.regexGroups ?: return@get call.respondNotImplemented("regexGroups")
            call.respond(repo.groupsWithCount.first())
        }
        post {
            val repo = services.regexGroups ?: return@post call.respondNotImplemented("regexGroups")
            val id = repo.create(call.receive<NameDto>().name)
            eventBus.invalidate(InvalidateScopes.REGEX, id)
            call.respond(HttpStatusCode.Created, StringValueDto(id))
        }
        patch("/{id}/name") {
            val repo = services.regexGroups ?: return@patch call.respondNotImplemented("regexGroups")
            val id = call.requirePathParam("id") ?: return@patch
            repo.rename(id, call.receive<NameDto>().name)
            eventBus.invalidate(InvalidateScopes.REGEX, id)
            call.respond(BoolResponseDto(true))
        }
        delete("/{id}") {
            val repo = services.regexGroups ?: return@delete call.respondNotImplemented("regexGroups")
            val id = call.requirePathParam("id") ?: return@delete
            repo.delete(id)
            eventBus.invalidate(InvalidateScopes.REGEX, id)
            call.respond(BoolResponseDto(true))
        }
    }
}

private fun Route.installSkillAndMcpRoutes(services: MioServerServices, eventBus: ServerEventBus) {
    route("/skills") {
        get {
            val repo = services.skills ?: return@get call.respondNotImplemented("skills")
            val res = repo.list()
            call.respond(SkillListDto(res.summaries, res.errorMessage))
        }
        get("/bundled") {
            val repo = services.skills ?: return@get call.respondNotImplemented("skills")
            call.respond(repo.listBundled().map { BundledSkillDto(it.id, it.name, it.description, it.sourceLabel) })
        }
        get("/bundled/{id}") {
            val repo = services.skills ?: return@get call.respondNotImplemented("skills")
            val id = call.requirePathParam("id") ?: return@get
            val text = repo.readBundled(id) ?: return@get call.respondNotFound("Bundled skill '$id' not found")
            call.respond(StringValueDto(text))
        }
        post {
            val repo = services.skills ?: return@post call.respondNotImplemented("skills")
            val ok = repo.create(call.receive<NameDto>().name)
            if (ok) eventBus.invalidate(InvalidateScopes.SKILLS)
            call.respond(BoolResponseDto(ok))
        }
        delete("/{name}") {
            val repo = services.skills ?: return@delete call.respondNotImplemented("skills")
            val name = call.requirePathParam("name") ?: return@delete
            val ok = repo.delete(name)
            if (ok) eventBus.invalidate(InvalidateScopes.SKILLS, name)
            call.respond(BoolResponseDto(ok))
        }
        get("/{name}/tree") {
            val repo = services.skills ?: return@get call.respondNotImplemented("skills")
            val name = call.requirePathParam("name") ?: return@get
            val rel = call.request.queryParameters["path"].orEmpty()
            val list = repo.tree(name, rel) ?: return@get call.respondNotFound("Skill path not found")
            call.respond(list)
        }
        get("/{name}/text") {
            val repo = services.skills ?: return@get call.respondNotImplemented("skills")
            val name = call.requirePathParam("name") ?: return@get
            val rel = call.request.queryParameters["path"].orEmpty()
            val text = repo.readText(name, rel) ?: return@get call.respondNotFound("Skill file not found")
            call.respond(StringValueDto(text))
        }
        put("/{name}/text") {
            val repo = services.skills ?: return@put call.respondNotImplemented("skills")
            val name = call.requirePathParam("name") ?: return@put
            val body = call.receive<SkillTextWriteDto>()
            val ok = repo.writeText(name, body.relPath, body.content)
            if (ok) eventBus.invalidate(InvalidateScopes.SKILLS, name)
            call.respond(BoolResponseDto(ok))
        }
        post("/{name}/folder") {
            val repo = services.skills ?: return@post call.respondNotImplemented("skills")
            val name = call.requirePathParam("name") ?: return@post
            val body = call.receive<SkillPathDto>()
            val ok = repo.createFolder(name, body.relPath)
            if (ok) eventBus.invalidate(InvalidateScopes.SKILLS, name)
            call.respond(BoolResponseDto(ok))
        }
        delete("/{name}/entry") {
            val repo = services.skills ?: return@delete call.respondNotImplemented("skills")
            val name = call.requirePathParam("name") ?: return@delete
            val rel = call.request.queryParameters["path"].orEmpty()
            val ok = repo.deleteEntry(name, rel)
            if (ok) eventBus.invalidate(InvalidateScopes.SKILLS, name)
            call.respond(BoolResponseDto(ok))
        }
    }

    route("/mcp-servers") {
        get {
            val repo = services.mcpServers ?: return@get call.respondNotImplemented("mcpServers")
            call.respond(repo.servers.first())
        }
        get("/{id}") {
            val repo = services.mcpServers ?: return@get call.respondNotImplemented("mcpServers")
            val id = call.requirePathParam("id") ?: return@get
            val item = repo.getById(id) ?: return@get call.respondNotFound("MCP server '$id' not found")
            call.respond(item)
        }
        put("/{id}") {
            val repo = services.mcpServers ?: return@put call.respondNotImplemented("mcpServers")
            val id = call.requirePathParam("id") ?: return@put
            val server = call.receive<McpServer>().copy(id = id)
            repo.upsert(server)
            eventBus.invalidate(InvalidateScopes.MCP, id)
            call.respond(server)
        }
        delete("/{id}") {
            val repo = services.mcpServers ?: return@delete call.respondNotImplemented("mcpServers")
            val id = call.requirePathParam("id") ?: return@delete
            repo.delete(id)
            eventBus.invalidate(InvalidateScopes.MCP, id)
            call.respond(BoolResponseDto(true))
        }
    }

    route("/tools") {
        get("/settings") {
            val repo = services.toolSettings ?: return@get call.respondNotImplemented("toolSettings")
            call.respond(
                ToolSettingsDto(
                    vercelGatewayApiKey = repo.vercelGatewayApiKey.first(),
                    hanimeCookie = repo.hanimeCookie.first(),
                    mcpLongTaskServerIds = repo.mcpLongTaskServerIds.first(),
                    mcpOAuthTokens = repo.mcpOAuthTokens.first(),
                ),
            )
        }
        get("/descriptions") {
            val repo = services.toolDescriptions ?: return@get call.respondNotImplemented("toolDescriptions")
            call.respond(repo.overrides.first())
        }
        put("/descriptions") {
            val repo = services.toolDescriptions ?: return@put call.respondNotImplemented("toolDescriptions")
            val body = call.receive<ToolDescriptionOverrideDto>()
            repo.setOverride(body.toolName, body.description)
            eventBus.invalidate(InvalidateScopes.TOOLS, body.toolName)
            call.respond(BoolResponseDto(true))
        }
    }
}

private fun Route.installFlowAutomationAndStatsRoutes(services: MioServerServices, eventBus: ServerEventBus) {
    route("/flows") {
        get {
            val repo = services.flows ?: return@get call.respondNotImplemented("flows")
            call.respond(repo.flows.first())
        }
        get("/{id}") {
            val repo = services.flows ?: return@get call.respondNotImplemented("flows")
            val id = call.requirePathParam("id") ?: return@get
            val item = repo.getById(id) ?: return@get call.respondNotFound("Flow '$id' not found")
            call.respond(item)
        }
        put("/{id}") {
            val repo = services.flows ?: return@put call.respondNotImplemented("flows")
            val id = call.requirePathParam("id") ?: return@put
            val graph = call.receive<FlowGraph>().copy(id = id)
            repo.save(graph)
            eventBus.invalidate(InvalidateScopes.FLOWS, id)
            call.respond(graph)
        }
        delete("/{id}") {
            val repo = services.flows ?: return@delete call.respondNotImplemented("flows")
            val id = call.requirePathParam("id") ?: return@delete
            repo.delete(id)
            eventBus.invalidate(InvalidateScopes.FLOWS, id)
            call.respond(BoolResponseDto(true))
        }
        get("/executions/{sessionId}") {
            val repo = services.flowExecutions ?: return@get call.respondNotImplemented("flowExecutions")
            val sid = call.requirePathParam("sessionId") ?: return@get
            call.respond(repo.observe(sid).first())
        }
    }

    route("/automations") {
        get {
            val repo = services.automations ?: return@get call.respondNotImplemented("automations")
            call.respond(repo.tasks.first())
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
        delete("/{id}") {
            val repo = services.automations ?: return@delete call.respondNotImplemented("automations")
            val id = call.requirePathParam("id") ?: return@delete
            repo.delete(id)
            eventBus.invalidate(InvalidateScopes.AUTOMATIONS, id)
            call.respond(BoolResponseDto(true))
        }
    }

    route("/stats") {
        get("/usage") {
            val repo = services.usageStats ?: return@get call.respondNotImplemented("usageStats")
            call.respond(repo.load())
        }
        get("/storage") {
            val repo = services.storageStats ?: return@get call.respondNotImplemented("storageStats")
            call.respond(repo.computeStats())
        }
    }
}
