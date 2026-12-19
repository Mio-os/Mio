package com.mine.mio.core.server.routes

import com.mine.mio.core.domain.attachment.filekind.FileClassifier
import com.mine.mio.core.model.WORKENV_READ_MAX_BYTES
import com.mine.mio.core.model.WorkEnvExtension
import com.mine.mio.core.server.MioServerServices
import com.mine.mio.core.server.ServerEventBus
import com.mine.mio.core.server.api.ApiErrorCodes
import com.mine.mio.core.server.api.BoolResponseDto
import com.mine.mio.core.server.api.CreateHostWorkEnvDto
import com.mine.mio.core.server.api.CreateWorkspaceDto
import com.mine.mio.core.server.api.HostDirectoryCreateDto
import com.mine.mio.core.server.api.InvalidateScopes
import com.mine.mio.core.server.api.NameDto
import com.mine.mio.core.server.api.StringValueDto
import com.mine.mio.core.server.api.WorkspaceConfigDto
import kotlinx.serialization.json.JsonObject
import com.mine.mio.core.server.api.WorkEnvCreateEntryDto
import com.mine.mio.core.server.api.WorkEnvImportDto
import com.mine.mio.core.server.api.WorkEnvWriteTextDto
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.server.request.receive
import io.ktor.server.response.header
import io.ktor.server.response.respond
import io.ktor.server.response.respondBytes
import io.ktor.server.response.respondOutputStream
import io.ktor.server.routing.Route
import io.ktor.server.routing.delete
import io.ktor.server.routing.get
import io.ktor.server.routing.patch
import io.ktor.server.routing.post
import io.ktor.server.routing.put
import io.ktor.server.routing.route
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext

internal fun Route.installWorkEnvRoutes(services: MioServerServices, eventBus: ServerEventBus) {
    route("/workenvs") {
        get {
            val repo = services.workEnvs ?: return@get call.respondNotImplemented("workEnvs")
            call.respond(repo.workEnvs.first())
        }
        get("/capabilities") {
            val files = services.workEnvFiles ?: return@get call.respondNotImplemented("workEnvFiles")
            call.respond(files.capabilities())
        }
        get("/fs/roots") {
            val repo = services.workEnvs ?: return@get call.respondNotImplemented("workEnvs")
            val workenvId = call.request.queryParameters["workenvId"].orEmpty()
            call.respond(repo.browseRoots(workenvId))
        }
        get("/fs/dirs") {
            val repo = services.workEnvs ?: return@get call.respondNotImplemented("workEnvs")
            val workenvId = call.request.queryParameters["workenvId"].orEmpty()
            val path = call.request.queryParameters["path"].orEmpty()
            val includeFiles = call.request.queryParameters["includeFiles"] == "true"
            call.respond(repo.listDirectories(workenvId, path, includeFiles))
        }
        post("/fs/mkdir") {
            val repo = services.workEnvs ?: return@post call.respondNotImplemented("workEnvs")
            val body = call.receive<HostDirectoryCreateDto>()
            call.respond(StringValueDto(repo.createDirectory(body.workenvId, body.parentPath, body.name)))
        }
        get("/default/resolve-dir") {
            val repo = services.workEnvs ?: return@get call.respondNotImplemented("workEnvs")
            val path = call.request.queryParameters["path"].orEmpty()
            call.respond(StringValueDto(repo.resolveWorkDirectory("", path)))
        }
        post {
            val repo = services.workEnvs ?: return@post call.respondNotImplemented("workEnvs")
            val body = call.receive<NameDto>()
            val created = repo.create(body.name)
            eventBus.invalidate(InvalidateScopes.WORKENV, created.id)
            call.respond(HttpStatusCode.Created, created)
        }
        post("/host") {
            val repo = services.workEnvs ?: return@post call.respondNotImplemented("workEnvs")
            val body = call.receive<CreateHostWorkEnvDto>()
            val created = repo.createHost(body.name, body.hostPath, body.directAccess)
            eventBus.invalidate(InvalidateScopes.WORKENV, created.id)
            call.respond(HttpStatusCode.Created, created)
        }
        get("/{id}") {
            val repo = services.workEnvs ?: return@get call.respondNotImplemented("workEnvs")
            val id = call.requirePathParam("id") ?: return@get
            val env = repo.getById(id) ?: return@get call.respondNotFound("WorkEnv '$id' not found")
            call.respond(env)
        }
        patch("/{id}/name") {
            val repo = services.workEnvs ?: return@patch call.respondNotImplemented("workEnvs")
            val id = call.requirePathParam("id") ?: return@patch
            val body = call.receive<NameDto>()
            repo.rename(id, body.name)
            eventBus.invalidate(InvalidateScopes.WORKENV, id)
            call.respond(BoolResponseDto(true))
        }
        delete("/{id}") {
            val repo = services.workEnvs ?: return@delete call.respondNotImplemented("workEnvs")
            val id = call.requirePathParam("id") ?: return@delete
            repo.delete(id)
            eventBus.invalidate(InvalidateScopes.WORKENV, id)
            call.respond(BoolResponseDto(true))
        }
        get("/{id}/extension") {
            val repo = services.workEnvs ?: return@get call.respondNotImplemented("workEnvs")
            val id = call.requirePathParam("id") ?: return@get
            val ext = repo.extension(id) ?: return@get call.respondNotFound("WorkEnv '$id' not found")
            call.respond(ext)
        }
        put("/{id}/extension") {
            val repo = services.workEnvs ?: return@put call.respondNotImplemented("workEnvs")
            val id = call.requirePathParam("id") ?: return@put
            val ext = call.receive<WorkEnvExtension>()
            repo.setExtension(id, ext)
            eventBus.invalidate(InvalidateScopes.WORKENV, id)
            call.respond(BoolResponseDto(true))
        }
        get("/{id}/resolve-dir") {
            val repo = services.workEnvs ?: return@get call.respondNotImplemented("workEnvs")
            val id = call.requirePathParam("id") ?: return@get
            val path = call.request.queryParameters["path"].orEmpty()
            call.respond(StringValueDto(repo.resolveWorkDirectory(id, path)))
        }
        get("/{id}/stats") {
            val files = services.workEnvFiles ?: return@get call.respondNotImplemented("workEnvFiles")
            val id = call.requirePathParam("id") ?: return@get
            call.respond(files.stats(id))
        }
        get("/{id}/files") {
            val files = services.workEnvFiles ?: return@get call.respondNotImplemented("workEnvFiles")
            val id = call.requirePathParam("id") ?: return@get
            val relPath = call.request.queryParameters["path"].orEmpty()
            val list = files.listDir(id, relPath) ?: return@get call.respondNotFound("Directory not found: $relPath")
            call.respond(list)
        }
        get("/{id}/files/text") {
            val files = services.workEnvFiles ?: return@get call.respondNotImplemented("workEnvFiles")
            val id = call.requirePathParam("id") ?: return@get
            val relPath = call.request.queryParameters["path"].orEmpty()
            val maxBytes = (call.request.queryParameters["maxBytes"]?.toIntOrNull()?.takeIf { it > 0 } ?: WORKENV_READ_MAX_BYTES)
                .coerceAtMost(WORKENV_READ_MAX_BYTES)
            val text = files.readText(id, relPath, maxBytes) ?: return@get call.respondNotFound("File not found: $relPath")
            call.respond(text)
        }
        get("/{id}/files/raw") {
            val files = services.workEnvFiles ?: return@get call.respondNotImplemented("workEnvFiles")
            val id = call.requirePathParam("id") ?: return@get
            val relPath = call.request.queryParameters["path"]?.takeIf { it.isNotBlank() }
                ?: return@get call.respondError(HttpStatusCode.BadRequest, ApiErrorCodes.BAD_REQUEST, "Missing query param 'path'")
            val tmp = withContext(Dispatchers.IO) { File.createTempFile("mio_workenv_raw_", ".tmp") }
            try {
                val ok = files.exportTo(id, relPath, tmp)
                if (!ok || !tmp.isFile) {
                    return@get call.respondNotFound("File not found: $relPath")
                }
                val fileName = relPath.substringAfterLast('/').ifBlank { tmp.name }
                val mime = FileClassifier.classify(fileName, FileClassifier.readHead(tmp)).mime
                val safe = resolveSafeRawFileHeaders(mime, fileName)
                call.applyRawFileSecurityHeaders(safe.forceAttachment)
                call.response.header(HttpHeaders.ContentLength, tmp.length().toString())
                call.respondOutputStream(safe.contentType, HttpStatusCode.OK) {
                    withContext(Dispatchers.IO) {
                        tmp.inputStream().use { input ->
                            val buf = ByteArray(64 * 1024)
                            while (true) {
                                val read = input.read(buf)
                                if (read <= 0) break
                                write(buf, 0, read)
                            }
                            flush()
                        }
                    }
                }
            } finally {
                tmp.delete()
            }
        }
        put("/{id}/files/text") {
            val files = services.workEnvFiles ?: return@put call.respondNotImplemented("workEnvFiles")
            val id = call.requirePathParam("id") ?: return@put
            val body = call.receive<WorkEnvWriteTextDto>()
            val ok = files.writeText(id, body.relPath, body.content, body.encodingName)
            if (ok) eventBus.invalidate(InvalidateScopes.WORKENV, id)
            call.respond(BoolResponseDto(ok))
        }
        post("/{id}/files/entry") {
            val files = services.workEnvFiles ?: return@post call.respondNotImplemented("workEnvFiles")
            val id = call.requirePathParam("id") ?: return@post
            val body = call.receive<WorkEnvCreateEntryDto>()
            val ok = files.createEntry(id, body.relDir, body.name, body.isDirectory)
            if (ok) eventBus.invalidate(InvalidateScopes.WORKENV, id)
            call.respond(BoolResponseDto(ok))
        }
        post("/{id}/files/import") {
            val files = services.workEnvFiles ?: return@post call.respondNotImplemented("workEnvFiles")
            val id = call.requirePathParam("id") ?: return@post
            val body = call.receive<WorkEnvImportDto>()
            val bytes = call.decodeBase64OrBadRequest(body.base64, "base64") ?: return@post
            val savedPath = files.importFile(id, body.relDir, body.name, bytes)
            if (savedPath != null) eventBus.invalidate(InvalidateScopes.WORKENV, id)
            call.respond(StringValueDto(savedPath))
        }
        delete("/{id}/files") {
            val files = services.workEnvFiles ?: return@delete call.respondNotImplemented("workEnvFiles")
            val id = call.requirePathParam("id") ?: return@delete
            val relPath = call.request.queryParameters["path"].orEmpty()
            val ok = files.delete(id, relPath)
            if (ok) eventBus.invalidate(InvalidateScopes.WORKENV, id)
            call.respond(BoolResponseDto(ok))
        }
        get("/{id}/export-zip") {
            val files = services.workEnvFiles ?: return@get call.respondNotImplemented("workEnvFiles")
            val id = call.requirePathParam("id") ?: return@get
            val bytes = files.exportZip(id) ?: return@get call.respondNotFound("Export unavailable for WorkEnv '$id'")
            call.response.header("X-Content-Type-Options", "nosniff")
            call.response.header(HttpHeaders.ContentDisposition, "attachment")
            call.respondBytes(bytes, ContentType.Application.Zip)
        }
    }
    route("/workspaces") {
        get {
            val repo = services.workspaces ?: return@get call.respondNotImplemented("workspaces")
            call.respond(repo.workspaces.first())
        }
        post {
            val repo = services.workspaces ?: return@post call.respondNotImplemented("workspaces")
            val body = call.receive<CreateWorkspaceDto>()
            val created = repo.create(body.name, body.path)
            eventBus.invalidate(InvalidateScopes.WORKSPACE, created.id)
            call.respond(HttpStatusCode.Created, created)
        }
        get("/{id}") {
            val repo = services.workspaces ?: return@get call.respondNotImplemented("workspaces")
            val id = call.requirePathParam("id") ?: return@get
            val ws = repo.getById(id) ?: return@get call.respondNotFound("Workspace '$id' not found")
            call.respond(ws)
        }
        patch("/{id}/name") {
            val repo = services.workspaces ?: return@patch call.respondNotImplemented("workspaces")
            val id = call.requirePathParam("id") ?: return@patch
            val body = call.receive<NameDto>()
            repo.rename(id, body.name)
            eventBus.invalidate(InvalidateScopes.WORKSPACE, id)
            call.respond(BoolResponseDto(true))
        }
        patch("/{id}/avatar") {
            val repo = services.workspaces ?: return@patch call.respondNotImplemented("workspaces")
            val id = call.requirePathParam("id") ?: return@patch
            val body = call.receive<StringValueDto>()
            repo.updateAvatar(id, body.value.orEmpty())
            eventBus.invalidate(InvalidateScopes.WORKSPACE, id)
            call.respond(BoolResponseDto(true))
        }
        get("/{id}/config") {
            val repo = services.workspaces ?: return@get call.respondNotImplemented("workspaces")
            val id = call.requirePathParam("id") ?: return@get
            if (repo.getById(id) == null) return@get call.respondNotFound("Workspace '$id' not found")
            val cfg = services.config.workspaceConfig(id)
            call.respond(WorkspaceConfigDto(effective = cfg.effective, overrides = cfg.overrides))
        }
        put("/{id}/config") {
            val repo = services.workspaces ?: return@put call.respondNotImplemented("workspaces")
            val id = call.requirePathParam("id") ?: return@put
            if (repo.getById(id) == null) return@put call.respondNotFound("Workspace '$id' not found")
            val patch = call.receive<JsonObject>()
            val saved = try {
                services.config.updateWorkspaceConfig(id, patch)
            } catch (err: IllegalArgumentException) {
                return@put call.respondError(
                    HttpStatusCode.BadRequest,
                    ApiErrorCodes.BAD_REQUEST,
                    err.message ?: "无效的工作区默认配置",
                )
            }
            eventBus.invalidate(InvalidateScopes.WORKSPACE, id)
            call.respond(WorkspaceConfigDto(effective = saved.effective, overrides = saved.overrides))
        }
        post("/{id}/config/reset") {
            val repo = services.workspaces ?: return@post call.respondNotImplemented("workspaces")
            val id = call.requirePathParam("id") ?: return@post
            if (repo.getById(id) == null) return@post call.respondNotFound("Workspace '$id' not found")
            val reset = services.config.resetWorkspaceConfig(id)
            eventBus.invalidate(InvalidateScopes.WORKSPACE, id)
            call.respond(WorkspaceConfigDto(effective = reset.effective, overrides = reset.overrides))
        }
        delete("/{id}") {
            val repo = services.workspaces ?: return@delete call.respondNotImplemented("workspaces")
            val id = call.requirePathParam("id") ?: return@delete
            repo.delete(id)
            services.config.deleteWorkspaceConfig(id)
            eventBus.invalidate(InvalidateScopes.WORKSPACE, id)
            call.respond(BoolResponseDto(true))
        }
    }
}
