package com.mine.mio.core.server.routes

import com.mine.mio.core.model.KnowledgeBase
import com.mine.mio.core.model.MemoryCategory
import com.mine.mio.core.model.MemoryScope
import com.mine.mio.core.model.MemoryScopeType
import com.mine.mio.core.server.MioServerServices
import com.mine.mio.core.server.ServerEventBus
import com.mine.mio.core.server.api.BoolResponseDto
import com.mine.mio.core.server.api.IntValueDto
import com.mine.mio.core.server.api.InvalidateScopes
import com.mine.mio.core.server.api.KnowledgeDocSourceDto
import com.mine.mio.core.server.api.KnowledgeSearchQueryDto
import com.mine.mio.core.server.api.KnowledgeUploadDto
import com.mine.mio.core.server.api.MemoryAppendDto
import com.mine.mio.core.server.api.MemoryDeleteDto
import com.mine.mio.core.server.api.MemoryFieldsDto
import com.mine.mio.core.server.api.MemoryPinDto
import com.mine.mio.core.server.api.MemoryReorderDto
import com.mine.mio.core.server.api.MemoryReplaceDto
import com.mine.mio.core.server.api.MemoryWriteDto
import com.mine.mio.core.server.api.NameDto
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

internal fun Route.installKnowledgeAndMemoryRoutes(services: MioServerServices, eventBus: ServerEventBus) {
    route("/knowledge") {
        get("/bases") {
            val repo = services.knowledgeBases ?: return@get call.respondNotImplemented("knowledgeBases")
            call.respond(repo.knowledgeBases.first())
        }
        get("/bases/{id}") {
            val repo = services.knowledgeBases ?: return@get call.respondNotImplemented("knowledgeBases")
            val id = call.requirePathParam("id") ?: return@get
            val item = repo.getById(id) ?: return@get call.respondNotFound("KnowledgeBase '$id' not found")
            call.respond(item)
        }
        put("/bases/{id}") {
            val repo = services.knowledgeBases ?: return@put call.respondNotImplemented("knowledgeBases")
            val id = call.requirePathParam("id") ?: return@put
            val kb = call.receive<KnowledgeBase>().copy(id = id)
            repo.upsert(kb)
            eventBus.invalidate(InvalidateScopes.KNOWLEDGE, id)
            call.respond(kb)
        }
        delete("/bases/{id}") {
            val repo = services.knowledgeBases ?: return@delete call.respondNotImplemented("knowledgeBases")
            val id = call.requirePathParam("id") ?: return@delete
            repo.delete(id)
            eventBus.invalidate(InvalidateScopes.KNOWLEDGE, id)
            call.respond(BoolResponseDto(true))
        }
        get("/bases/{id}/documents") {
            val idx = services.knowledgeIndex ?: return@get call.respondNotImplemented("knowledgeIndex")
            val id = call.requirePathParam("id") ?: return@get
            call.respond(idx.documents(id).first())
        }
        post("/bases/{id}/documents") {
            val idx = services.knowledgeIndex ?: return@post call.respondNotImplemented("knowledgeIndex")
            val id = call.requirePathParam("id") ?: return@post
            val body = call.receive<KnowledgeUploadDto>()
            val bytes = call.decodeBase64OrBadRequest(body.base64, "base64") ?: return@post
            idx.importFile(id, body.fileName, body.mime, bytes)
            eventBus.invalidate(InvalidateScopes.KNOWLEDGE, id)
            call.respond(HttpStatusCode.Created, BoolResponseDto(true))
        }
        post("/bases/{id}/search") {
            val idx = services.knowledgeIndex ?: return@post call.respondNotImplemented("knowledgeIndex")
            val id = call.requirePathParam("id") ?: return@post
            val body = call.receive<KnowledgeSearchQueryDto>()
            call.respond(idx.search(id, body.query))
        }
        post("/bases/{id}/rebuild") {
            val idx = services.knowledgeIndex ?: return@post call.respondNotImplemented("knowledgeIndex")
            val id = call.requirePathParam("id") ?: return@post
            idx.rebuild(id)
            eventBus.invalidate(InvalidateScopes.KNOWLEDGE, id)
            call.respond(BoolResponseDto(true))
        }
        get("/bases/{id}/stale-count") {
            val idx = services.knowledgeIndex ?: return@get call.respondNotImplemented("knowledgeIndex")
            val id = call.requirePathParam("id") ?: return@get
            call.respond(IntValueDto(idx.staleCount(id)))
        }
        get("/documents/{docId}/source") {
            val idx = services.knowledgeIndex ?: return@get call.respondNotImplemented("knowledgeIndex")
            val docId = call.requirePathParam("docId") ?: return@get
            val src = idx.readDocumentSource(docId) ?: return@get call.respondNotFound("Document '$docId' not found")
            call.respond(KnowledgeDocSourceDto(src.name, src.text))
        }
        patch("/documents/{docId}/name") {
            val idx = services.knowledgeIndex ?: return@patch call.respondNotImplemented("knowledgeIndex")
            val docId = call.requirePathParam("docId") ?: return@patch
            val body = call.receive<NameDto>()
            idx.renameDocument(docId, body.name)
            eventBus.invalidate(InvalidateScopes.KNOWLEDGE)
            call.respond(BoolResponseDto(true))
        }
        post("/documents/{docId}/retry") {
            val idx = services.knowledgeIndex ?: return@post call.respondNotImplemented("knowledgeIndex")
            val docId = call.requirePathParam("docId") ?: return@post
            idx.retryDocument(docId)
            eventBus.invalidate(InvalidateScopes.KNOWLEDGE)
            call.respond(BoolResponseDto(true))
        }
        delete("/documents/{docId}") {
            val idx = services.knowledgeIndex ?: return@delete call.respondNotImplemented("knowledgeIndex")
            val docId = call.requirePathParam("docId") ?: return@delete
            idx.deleteDocument(docId)
            eventBus.invalidate(InvalidateScopes.KNOWLEDGE)
            call.respond(BoolResponseDto(true))
        }
    }

    route("/memory") {
        get("/files") {
            val mem = services.memory ?: return@get call.respondNotImplemented("memory")
            val scopeType = MemoryScopeType.entries.firstOrNull {
                it.name.equals(call.request.queryParameters["scopeType"], ignoreCase = true)
            } ?: MemoryScopeType.GLOBAL
            val scopeId = call.request.queryParameters["scopeId"].orEmpty()
            call.respond(mem.getFiles(MemoryScope(scopeType, scopeId)))
        }
        get("/file") {
            val mem = services.memory ?: return@get call.respondNotImplemented("memory")
            val scopeType = MemoryScopeType.entries.firstOrNull {
                it.name.equals(call.request.queryParameters["scopeType"], ignoreCase = true)
            } ?: MemoryScopeType.GLOBAL
            val scopeId = call.request.queryParameters["scopeId"].orEmpty()
            val category = MemoryCategory.entries.firstOrNull {
                it.name.equals(call.request.queryParameters["category"], ignoreCase = true)
            } ?: MemoryCategory.COMPREHENSIVE
            val name = call.request.queryParameters["name"].orEmpty()
            val file = mem.getFile(MemoryScope(scopeType, scopeId), category, name)
                ?: return@get call.respondNotFound("Memory file '$name' not found")
            call.respond(file)
        }
        get("/non-global-scopes") {
            val mem = services.memory ?: return@get call.respondNotImplemented("memory")
            call.respond(mem.listNonGlobalScopes())
        }
        post("/write") {
            val mem = services.memory ?: return@post call.respondNotImplemented("memory")
            val body = call.receive<MemoryWriteDto>()
            val result = mem.writeFile(body.scope, body.category, body.name, body.content, body.ifVersion)
            eventBus.invalidate(InvalidateScopes.MEMORY, body.scope.id)
            call.respond(result)
        }
        post("/replace") {
            val mem = services.memory ?: return@post call.respondNotImplemented("memory")
            val body = call.receive<MemoryReplaceDto>()
            val result = mem.replaceInFile(body.scope, body.category, body.name, body.oldStr, body.newStr, body.ifVersion)
            eventBus.invalidate(InvalidateScopes.MEMORY, body.scope.id)
            call.respond(result)
        }
        post("/append") {
            val mem = services.memory ?: return@post call.respondNotImplemented("memory")
            val body = call.receive<MemoryAppendDto>()
            val result = mem.appendToFile(body.scope, body.category, body.name, body.line, body.ifVersion)
            eventBus.invalidate(InvalidateScopes.MEMORY, body.scope.id)
            call.respond(result)
        }
        post("/fields") {
            val mem = services.memory ?: return@post call.respondNotImplemented("memory")
            val body = call.receive<MemoryFieldsDto>()
            val result = mem.updateFileFields(
                body.scope, body.category, body.name, body.newName, body.description, body.aliases, body.body,
            )
            eventBus.invalidate(InvalidateScopes.MEMORY, body.scope.id)
            call.respond(result)
        }
        post("/delete") {
            val mem = services.memory ?: return@post call.respondNotImplemented("memory")
            val body = call.receive<MemoryDeleteDto>()
            val result = mem.deleteFile(body.scope, body.category, body.name, body.ifVersion)
            eventBus.invalidate(InvalidateScopes.MEMORY, body.scope.id)
            call.respond(result)
        }
        post("/delete-scope") {
            val mem = services.memory ?: return@post call.respondNotImplemented("memory")
            val scope = call.receive<MemoryScope>()
            mem.deleteScopeFiles(scope)
            eventBus.invalidate(InvalidateScopes.MEMORY, scope.id)
            call.respond(BoolResponseDto(true))
        }
        post("/pin") {
            val mem = services.memory ?: return@post call.respondNotImplemented("memory")
            val body = call.receive<MemoryPinDto>()
            mem.setPinned(body.scope, body.category, body.name, body.pinned)
            eventBus.invalidate(InvalidateScopes.MEMORY, body.scope.id)
            call.respond(BoolResponseDto(true))
        }
        post("/reorder") {
            val mem = services.memory ?: return@post call.respondNotImplemented("memory")
            val body = call.receive<MemoryReorderDto>()
            mem.reorder(body.scope, body.category, body.orderedNames)
            eventBus.invalidate(InvalidateScopes.MEMORY, body.scope.id)
            call.respond(BoolResponseDto(true))
        }
    }
}
