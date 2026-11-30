package com.mine.mio.core.server.routes

import com.mine.mio.core.domain.repository.DataBackupException
import com.mine.mio.core.domain.repository.OrphanCategory
import com.mine.mio.core.model.ChatStreamEvent
import com.mine.mio.core.model.ChatStreamRequest
import com.mine.mio.core.model.DataBackupResult
import com.mine.mio.core.model.PromptMessage
import com.mine.mio.core.server.MioServerServices
import com.mine.mio.core.server.ServerEventBus
import com.mine.mio.core.server.api.ApiError
import com.mine.mio.core.server.api.BackupHeaders
import com.mine.mio.core.server.api.BoolResponseDto
import com.mine.mio.core.server.api.InvalidateScopes
import com.mine.mio.core.server.api.LinuxEnvActionRequestDto
import com.mine.mio.core.server.api.LinuxEnvActionResponseDto
import com.mine.mio.core.server.api.LinuxEnvSnapshotDto
import com.mine.mio.core.server.api.OrphanCategoryReportDto
import com.mine.mio.core.server.api.OrphanCleanRequestDto
import com.mine.mio.core.server.api.OrphanCleanResultDto
import com.mine.mio.core.server.api.OrphanScanReportDto
import com.mine.mio.core.server.api.ProviderTestRequestDto
import com.mine.mio.core.server.api.ProviderTestResponseDto
import com.mine.mio.core.server.api.RemoteModelsRequestDto
import com.mine.mio.core.server.api.SweepOrphansRequestDto
import com.mine.mio.core.server.api.SweepOrphansResponseDto
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.server.request.header
import io.ktor.server.request.receive
import io.ktor.server.request.receiveStream
import io.ktor.server.response.respond
import io.ktor.server.response.respondOutputStream
import io.ktor.server.routing.Route
import io.ktor.server.routing.delete
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.server.routing.route
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

internal fun Route.installPlatformRoutes(services: MioServerServices, eventBus: ServerEventBus) {
    installProviderNetworkRoutes(services)
    installLinuxEnvRoutes(services, eventBus)
    installBackupAndStorageRoutes(services, eventBus)
}

private fun Route.installProviderNetworkRoutes(services: MioServerServices) {
    route("/providers") {
        post("/remote-models") {
            val repo = services.remoteModels ?: return@post call.respondNotImplemented("remoteModels")
            val body = call.receive<RemoteModelsRequestDto>()
            try {
                call.respond(repo.listModels(body.provider, body.forceRefresh))
            } catch (e: Throwable) {
                call.respond(
                    HttpStatusCode.BadGateway,
                    ApiError(code = "REMOTE_MODELS_FAILED", message = e.message ?: "拉取模型目录失败"),
                )
            }
        }
        post("/test-connection") {
            val streamRepo = services.chatStream ?: return@post call.respondNotImplemented("chatStream")
            val body = call.receive<ProviderTestRequestDto>()
            val event = runCatching {
                withTimeoutOrNull(15_000L) {
                    streamRepo.stream(
                        ChatStreamRequest(
                            messages = listOf(PromptMessage("user", listOf(body.prompt))),
                            modelId = body.modelId,
                            provider = body.provider,
                            maxTokens = body.maxTokens,
                        ),
                    ).first { it is ChatStreamEvent.TextDelta || it is ChatStreamEvent.Done || it is ChatStreamEvent.Failed }
                }
            }.getOrElse { err ->
                call.respond(ProviderTestResponseDto(ok = false, error = err.message ?: "连接失败"))
                return@post
            }
            when (event) {
                null -> call.respond(ProviderTestResponseDto(ok = false, error = "连接超时（15s）"))
                is ChatStreamEvent.Failed -> call.respond(ProviderTestResponseDto(ok = false, error = event.message))
                is ChatStreamEvent.TextDelta -> call.respond(ProviderTestResponseDto(ok = true, text = event.text))
                else -> call.respond(ProviderTestResponseDto(ok = true))
            }
        }
    }
}

private fun Route.installLinuxEnvRoutes(services: MioServerServices, eventBus: ServerEventBus) {
    route("/linux-env") {
        get {
            val repo = services.linuxEnv ?: return@get call.respondNotImplemented("linuxEnv")
            call.respond(
                LinuxEnvSnapshotDto(
                    defaultContainerUrl = repo.defaultContainerUrl,
                    statuses = repo.status.first(),
                    installFailures = repo.installFailures.first(),
                ),
            )
        }
        post("/{envId}/install") {
            val repo = services.linuxEnv ?: return@post call.respondNotImplemented("linuxEnv")
            val envId = call.requirePathParam("envId") ?: return@post
            val body = runCatching { call.receive<LinuxEnvActionRequestDto>() }.getOrDefault(LinuxEnvActionRequestDto())
            val err = repo.install(envId, body.url)
            eventBus.invalidate(InvalidateScopes.LINUX_ENV, envId)
            call.respond(LinuxEnvActionResponseDto(error = err))
        }
        post("/{envId}/start-install") {
            val repo = services.linuxEnv ?: return@post call.respondNotImplemented("linuxEnv")
            val envId = call.requirePathParam("envId") ?: return@post
            val body = runCatching { call.receive<LinuxEnvActionRequestDto>() }.getOrDefault(LinuxEnvActionRequestDto())
            val accepted = repo.startInstall(envId, body.url)
            eventBus.invalidate(InvalidateScopes.LINUX_ENV, envId)
            call.respond(LinuxEnvActionResponseDto(accepted = accepted))
        }
        post("/{envId}/reinstall") {
            val repo = services.linuxEnv ?: return@post call.respondNotImplemented("linuxEnv")
            val envId = call.requirePathParam("envId") ?: return@post
            val body = runCatching { call.receive<LinuxEnvActionRequestDto>() }.getOrDefault(LinuxEnvActionRequestDto())
            val err = repo.reinstall(envId, body.url)
            eventBus.invalidate(InvalidateScopes.LINUX_ENV, envId)
            call.respond(LinuxEnvActionResponseDto(error = err))
        }
        delete("/{envId}") {
            val repo = services.linuxEnv ?: return@delete call.respondNotImplemented("linuxEnv")
            val envId = call.requirePathParam("envId") ?: return@delete
            val err = repo.uninstall(envId)
            eventBus.invalidate(InvalidateScopes.LINUX_ENV, envId)
            call.respond(LinuxEnvActionResponseDto(error = err))
        }
        get("/{envId}/image") {
            val repo = services.linuxEnv ?: return@get call.respondNotImplemented("linuxEnv")
            val envId = call.requirePathParam("envId") ?: return@get
            call.respond(LinuxEnvActionResponseDto(imageInfo = repo.imageInfo(envId)))
        }
        get("/{envId}/path") {
            val repo = services.linuxEnv ?: return@get call.respondNotImplemented("linuxEnv")
            val envId = call.requirePathParam("envId") ?: return@get
            call.respond(LinuxEnvActionResponseDto(path = repo.containerPath(envId)))
        }
        delete("/{envId}/failure") {
            val repo = services.linuxEnv ?: return@delete call.respondNotImplemented("linuxEnv")
            val envId = call.requirePathParam("envId") ?: return@delete
            repo.clearInstallFailure(envId)
            eventBus.invalidate(InvalidateScopes.LINUX_ENV, envId)
            call.respond(BoolResponseDto(true))
        }
    }
}

private fun Route.installBackupAndStorageRoutes(services: MioServerServices, eventBus: ServerEventBus) {
    route("/backup") {
        get("/estimate") {
            val repo = services.dataBackup ?: return@get call.respondNotImplemented("dataBackup")
            call.respond(repo.estimate())
        }
        post("/peek") {
            val repo = services.dataBackup ?: return@post call.respondNotImplemented("dataBackup")
            try {
                val peek = withContext(Dispatchers.IO) {
                    call.receiveStream().use { input -> repo.peek(input) }
                }
                call.respond(peek)
            } catch (e: DataBackupException) {
                call.respond(HttpStatusCode.BadRequest, ApiError(code = "BACKUP_ERROR", message = e.message ?: "读取备份头失败"))
            }
        }
        post("/inspect") {
            val repo = services.dataBackup ?: return@post call.respondNotImplemented("dataBackup")
            val passphrase = call.request.header(BackupHeaders.PASSPHRASE)
            try {
                val inspection = withContext(Dispatchers.IO) {
                    call.receiveStream().use { input -> repo.inspect(input, passphrase) }
                }
                call.respond(inspection)
            } catch (e: DataBackupException) {
                call.respond(HttpStatusCode.BadRequest, ApiError(code = "BACKUP_ERROR", message = e.message ?: "校验备份失败"))
            }
        }
        post("/export") {
            val repo = services.dataBackup ?: return@post call.respondNotImplemented("dataBackup")
            val passphrase = call.request.header(BackupHeaders.PASSPHRASE)
            call.respondOutputStream(ContentType.Application.OctetStream) {
                repo.exportTo(this, passphrase) {}
            }
        }
        post("/import") {
            val repo = services.dataBackup ?: return@post call.respondNotImplemented("dataBackup")
            val passphrase = call.request.header(BackupHeaders.PASSPHRASE)
            try {
                val result = withContext(Dispatchers.IO) {
                    call.receiveStream().use { input -> repo.importFrom(input, passphrase) {} }
                }
                val normalized = when (result) {
                    is DataBackupResult.NeedsRestart -> DataBackupResult.NeedsRestart(
                        result.message ?: "远端节点已完成覆盖恢复，请重启远端服务端进程使新数据生效",
                    )
                    else -> result
                }
                eventBus.invalidate(InvalidateScopes.ALL)
                call.respond<DataBackupResult>(normalized)
            } catch (e: DataBackupException) {
                call.respond(HttpStatusCode.BadRequest, ApiError(code = "BACKUP_ERROR", message = e.message ?: "导入备份失败"))
            }
        }
        post("/cancel") {
            val repo = services.dataBackup ?: return@post call.respondNotImplemented("dataBackup")
            repo.cancel()
            call.respond(BoolResponseDto(true))
        }
    }

    route("/storage/cleaner") {
        get("/scan") {
            val repo = services.storageCleaner ?: return@get call.respondNotImplemented("storageCleaner")
            val report = repo.scanOrphans()
            call.respond(
                OrphanScanReportDto(
                    categories = report.categories.map { OrphanCategoryReportDto(it.category.name, it.itemCount, it.bytes) },
                    scannedAt = report.scannedAt,
                ),
            )
        }
        post("/clean") {
            val repo = services.storageCleaner ?: return@post call.respondNotImplemented("storageCleaner")
            val body = runCatching { call.receive<OrphanCleanRequestDto>() }.getOrDefault(OrphanCleanRequestDto())
            val categories = if (body.categories.isEmpty()) {
                OrphanCategory.entries.toSet()
            } else {
                body.categories.mapNotNull { name -> OrphanCategory.entries.firstOrNull { it.name == name } }.toSet()
            }
            val result = repo.cleanOrphans(categories)
            eventBus.invalidate(InvalidateScopes.MEDIA)
            call.respond(OrphanCleanResultDto(result.deletedItems, result.freedBytes))
        }
    }

    route("/attachments") {
        post("/retain") {
            val repo = services.attachments ?: return@post call.respondNotImplemented("attachments")
            repo.retainExistingImages()
            call.respond(BoolResponseDto(true))
        }
        post("/sweep") {
            val repo = services.attachments ?: return@post call.respondNotImplemented("attachments")
            val body = runCatching { call.receive<SweepOrphansRequestDto>() }.getOrDefault(SweepOrphansRequestDto())
            val deleted = repo.sweepOrphans(body.keepYoungerThanMs)
            call.respond(SweepOrphansResponseDto(deleted))
        }
        post("/documents/upload") {
            val repo = services.attachments ?: return@post call.respondNotImplemented("attachments")
            val name = call.request.queryParameters["name"]?.trim()?.takeIf { it.isNotEmpty() } ?: "file.bin"
            val stored = withContext(Dispatchers.IO) {
                call.receiveStream().use { input -> repo.storeDocument(name, input) }
            } ?: return@post call.respondError(
                HttpStatusCode.BadRequest,
                com.mine.mio.core.server.api.ApiErrorCodes.BAD_REQUEST,
                "Failed to store empty or invalid document '$name'",
            )
            call.respond(HttpStatusCode.Created, stored)
        }
        get("/documents") {
            val repo = services.attachments ?: return@get call.respondNotImplemented("attachments")
            call.respond(repo.listDocuments())
        }
    }
}
