package com.mine.mio.core.server.routes

import com.mine.mio.core.domain.attachment.LocalPathSecurity
import com.mine.mio.core.domain.session.IndexedSessionEvent
import com.mine.mio.core.model.WebSearchQueryResult
import com.mine.mio.core.model.validateWebSearchInstanceUrl
import com.mine.mio.core.plugin.PluginException
import com.mine.mio.core.plugin.PluginManager
import com.mine.mio.core.plugin.PluginManifest
import com.mine.mio.core.plugin.PluginRiskClassifier
import com.mine.mio.core.plugin.PluginRiskReport
import com.mine.mio.core.plugin.StagedPlugin
import com.mine.mio.core.plugin.validatePluginId
import com.mine.mio.core.server.MioServerServices
import com.mine.mio.core.server.ServerEventBus
import com.mine.mio.core.server.api.ApiError
import com.mine.mio.core.server.api.ApiErrorCodes
import com.mine.mio.core.server.api.BoolResponseDto
import com.mine.mio.core.server.api.BrokenPluginDto
import com.mine.mio.core.server.api.DevPluginDto
import com.mine.mio.core.server.api.IndexedSessionEventDto
import com.mine.mio.core.server.api.InstalledPluginDto
import com.mine.mio.core.server.api.InvalidateScopes
import com.mine.mio.core.server.api.McpLongTaskToggleDto
import com.mine.mio.core.server.api.McpOAuthTokenDto
import com.mine.mio.core.server.api.PluginConfigValueDto
import com.mine.mio.core.server.api.PluginInstallRequestDto
import com.mine.mio.core.server.api.PluginListResponseDto
import com.mine.mio.core.server.api.PluginRiskReportDto
import com.mine.mio.core.server.api.PluginRuntimeStatusDto
import com.mine.mio.core.server.api.PluginStageCleanupDto
import com.mine.mio.core.server.api.PluginToggleDto
import com.mine.mio.core.server.api.PluginUiInvokeRequestDto
import com.mine.mio.core.server.api.PluginUiInvokeResponseDto
import com.mine.mio.core.server.api.ServerProtocol
import com.mine.mio.core.server.api.SessionLogDetailRequestDto
import com.mine.mio.core.server.api.SessionLogPageRequestDto
import com.mine.mio.core.server.api.StagedPluginDto
import com.mine.mio.core.server.api.StringValueDto
import com.mine.mio.core.server.api.WebSearchExecuteDto
import com.mine.mio.core.server.api.WebSearchSaveDto
import com.mine.mio.core.server.api.WebSearchToggleDto
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.server.request.receive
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
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext

internal fun Route.installOpsAndPluginRoutes(services: MioServerServices, eventBus: ServerEventBus) {
    installToolSettingsWriteRoutes(services, eventBus)
    installWebSearchRoutes(services, eventBus)
    installLogRoutes(services, eventBus)
    installPluginRoutes(services, eventBus)
}

private fun Route.installToolSettingsWriteRoutes(services: MioServerServices, eventBus: ServerEventBus) {
    route("/tools/settings") {
        put("/vercel-key") {
            val repo = services.toolSettings ?: return@put call.respondNotImplemented("toolSettings")
            val body = call.receive<StringValueDto>()
            repo.setVercelGatewayApiKey(body.value.orEmpty())
            eventBus.invalidate(InvalidateScopes.TOOLS)
            call.respond(BoolResponseDto(true))
        }
        put("/hanime-cookie") {
            val repo = services.toolSettings ?: return@put call.respondNotImplemented("toolSettings")
            val body = call.receive<StringValueDto>()
            repo.setHanimeCookie(body.value.orEmpty())
            eventBus.invalidate(InvalidateScopes.TOOLS)
            call.respond(BoolResponseDto(true))
        }
        put("/mcp-long-task") {
            val repo = services.toolSettings ?: return@put call.respondNotImplemented("toolSettings")
            val body = call.receive<McpLongTaskToggleDto>()
            repo.setMcpLongTask(body.serverId, body.enabled)
            eventBus.invalidate(InvalidateScopes.TOOLS, body.serverId)
            call.respond(BoolResponseDto(true))
        }
        put("/mcp-oauth") {
            val repo = services.toolSettings ?: return@put call.respondNotImplemented("toolSettings")
            val body = call.receive<McpOAuthTokenDto>()
            repo.setMcpOAuthToken(body.serverId, body.tokenJson)
            eventBus.invalidate(InvalidateScopes.TOOLS, body.serverId)
            call.respond(BoolResponseDto(true))
        }
    }
}

private fun Route.installWebSearchRoutes(services: MioServerServices, eventBus: ServerEventBus) {
    route("/web-search") {
        get("/settings") {
            val repo = services.webSearchSettings ?: return@get call.respondNotImplemented("webSearchSettings")
            call.respond(repo.settings.first())
        }
        put("/services") {
            val repo = services.webSearchSettings ?: return@put call.respondNotImplemented("webSearchSettings")
            val body = call.receive<WebSearchSaveDto>()
            val urlError = validateWebSearchInstanceUrl(body.service.connection.engine, body.service.connection.instanceUrl)
            if (urlError != null) {
                return@put call.respondError(HttpStatusCode.BadRequest, ApiErrorCodes.BAD_REQUEST, urlError)
            }
            val normalizedService = body.service.copy(
                connection = body.service.connection.copy(instanceUrl = body.service.connection.instanceUrl.trim()),
            )
            try {
                repo.save(normalizedService, body.creating)
            } catch (e: IllegalArgumentException) {
                return@put call.respondError(
                    HttpStatusCode.BadRequest,
                    ApiErrorCodes.BAD_REQUEST,
                    e.message?.takeIf { it.isNotBlank() } ?: "搜索服务配置无效",
                )
            }
            eventBus.invalidate(InvalidateScopes.WEB_SEARCH, normalizedService.id)
            call.respond(BoolResponseDto(true))
        }
        patch("/services/{id}/enabled") {
            val repo = services.webSearchSettings ?: return@patch call.respondNotImplemented("webSearchSettings")
            val id = call.requirePathParam("id") ?: return@patch
            val body = call.receive<WebSearchToggleDto>()
            repo.setServiceEnabled(id, body.enabled)
            eventBus.invalidate(InvalidateScopes.WEB_SEARCH, id)
            call.respond(BoolResponseDto(true))
        }
        delete("/services/{id}") {
            val repo = services.webSearchSettings ?: return@delete call.respondNotImplemented("webSearchSettings")
            val id = call.requirePathParam("id") ?: return@delete
            repo.remove(id)
            eventBus.invalidate(InvalidateScopes.WEB_SEARCH, id)
            call.respond(BoolResponseDto(true))
        }
        post("/query") {
            val repo = services.webSearch ?: return@post call.respondNotImplemented("webSearch")
            val body = call.receive<WebSearchExecuteDto>()
            val urlError = validateWebSearchInstanceUrl(body.connection.engine, body.connection.instanceUrl)
            if (urlError != null) {
                return@post call.respond(WebSearchQueryResult(query = body.query.trim(), error = urlError))
            }
            val cleanConn = body.connection.copy(instanceUrl = body.connection.instanceUrl.trim())
            call.respond(repo.search(cleanConn, body.query, body.limit))
        }
    }
}

private fun Route.installLogRoutes(services: MioServerServices, eventBus: ServerEventBus) {
    route("/network-logs") {
        get {
            val repo = services.networkLogs ?: return@get call.respondNotImplemented("networkLogs")
            call.respond(repo.entries.first())
        }
        get("/{id}/request-body") {
            val repo = services.networkLogs ?: return@get call.respondNotImplemented("networkLogs")
            val id = call.requirePathParam("id") ?: return@get
            val stream = try {
                withContext(Dispatchers.IO) { repo.openRequestBody(id) }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Throwable) {
                return@get call.respondNotFound(e.message ?: "Request body not found")
            }
            stream.use { input ->
                call.respondOutputStream(ContentType.Application.OctetStream) {
                    withContext(Dispatchers.IO) {
                        input.copyTo(this@respondOutputStream)
                    }
                }
            }
        }
        delete {
            val repo = services.networkLogs ?: return@delete call.respondNotImplemented("networkLogs")
            repo.clear()
            eventBus.invalidate(InvalidateScopes.NET_LOG)
            call.respond(BoolResponseDto(true))
        }
    }

    route("/session-logs") {
        get("/snapshots/{hash}") {
            val repo = services.sessionLogs ?: return@get call.respondNotImplemented("sessionLogs")
            val hash = call.requirePathParam("hash") ?: return@get
            val text = repo.promptSnapshot(hash) ?: return@get call.respondNotFound("Snapshot '$hash' not found")
            call.respond(StringValueDto(text))
        }
        get("/{sessionId}") {
            val repo = services.sessionLogs ?: return@get call.respondNotImplemented("sessionLogs")
            val sid = call.requirePathParam("sessionId") ?: return@get
            call.respond(repo.read(sid))
        }
        get("/{sessionId}/indexed") {
            val repo = services.sessionLogs ?: return@get call.respondNotImplemented("sessionLogs")
            val sid = call.requirePathParam("sessionId") ?: return@get
            call.respond(repo.observe(sid).first().map { it.toDto() })
        }
        post("/{sessionId}/page-before") {
            val repo = services.sessionLogs ?: return@post call.respondNotImplemented("sessionLogs")
            val sid = call.requirePathParam("sessionId") ?: return@post
            val body = call.receive<SessionLogPageRequestDto>()
            val page = repo.pageBefore(sid, body.before?.toDomain(), body.limit)
            call.respond(page.map { it.toDto() })
        }
        post("/{sessionId}/detail") {
            val repo = services.sessionLogs ?: return@post call.respondNotImplemented("sessionLogs")
            val sid = call.requirePathParam("sessionId") ?: return@post
            val body = call.receive<SessionLogDetailRequestDto>()
            val detail = repo.detail(sid, body.entry.toDomain())
                ?: return@post call.respondNotFound("Session event detail not found")
            call.respond(detail)
        }
    }
}

private fun Route.installPluginRoutes(services: MioServerServices, eventBus: ServerEventBus) {
    // 记录经 /stage-zip 创建的暂存目录（防止任意路径删除）
    val trackedStagedDirs = ConcurrentHashMap<String, StagedPlugin>()

    route("/plugins") {
        get {
            val store = services.plugins ?: return@get call.respondNotImplemented("plugins")
            call.respond(
                PluginListResponseDto(
                    plugins = store.plugins.value.map { p ->
                        val risk = PluginRiskClassifier.classify(p.manifest)
                        InstalledPluginDto(
                            manifestJson = ServerProtocol.json.encodeToString(PluginManifest.serializer(), p.manifest),
                            script = p.script,
                            enabled = p.enabled,
                            dirPath = p.dir.absolutePath,
                            skillNames = p.skillNames,
                            uiEnabled = p.uiEnabled,
                            risk = risk.toWireDto(),
                        )
                    },
                    broken = store.brokenPlugins.value.map { b ->
                        BrokenPluginDto(id = b.id, dirPath = b.dir.absolutePath, reason = b.reason)
                    },
                ),
            )
        }
        get("/runtime-status") {
            val provider = services.pluginRuntimeStatus ?: return@get call.respondNotImplemented("pluginRuntimeStatus")
            call.respond(
                provider.statuses.value.mapValues { (_, s) ->
                    PluginRuntimeStatusDto(s.pluginId, s.state.name, s.detail, s.lastActivityAt)
                },
            )
        }
        get("/dev") {
            val store = services.plugins ?: return@get call.respondNotImplemented("plugins")
            call.respond(
                store.scanDevPlugins().map { d ->
                    DevPluginDto(
                        manifestJson = ServerProtocol.json.encodeToString(PluginManifest.serializer(), d.manifest),
                        dirPath = d.dir.absolutePath,
                        envName = d.envName,
                        skillNames = d.skillNames,
                    )
                },
            )
        }
        post("/stage-zip") {
            val store = services.plugins ?: return@post call.respondNotImplemented("plugins")
            try {
                val bytes = when (val read = call.readBoundedBytes(PluginManager.MAX_ZIP_BYTES)) {
                    is BoundedReadResult.Ok -> read.bytes
                    BoundedReadResult.TooLarge -> return@post call.respondError(
                        HttpStatusCode.PayloadTooLarge,
                        ERROR_CODE_PAYLOAD_TOO_LARGE,
                        "插件 ZIP 压缩包超过上限（最大 ${PluginManager.MAX_ZIP_BYTES / (1024 * 1024)} MiB）",
                    )
                }
                val staged = withContext(Dispatchers.IO) { store.stageFromZip(bytes) }
                val path = staged.stagingDir.absolutePath
                trackedStagedDirs[path] = staged
                call.respond(
                    StagedPluginDto(
                        manifestJson = ServerProtocol.json.encodeToString(PluginManifest.serializer(), staged.manifest),
                        stagingPath = path,
                        keepSource = staged.keepSource,
                        skillNames = staged.skillNames,
                        risk = staged.risk.toWireDto(),
                    ),
                )
            } catch (e: PluginException) {
                call.respond(HttpStatusCode.BadRequest, ApiError(code = "PLUGIN_ERROR", message = e.message ?: "插件预检失败"))
            }
        }
        post("/install") {
            val store = services.plugins ?: return@post call.respondNotImplemented("plugins")
            val body = call.receive<PluginInstallRequestDto>()
            val rawStaging = body.stagingPath.trim()
            if (rawStaging.isEmpty() ||
                LocalPathSecurity.hasUnsafeUncOrDevicePrefix(rawStaging) ||
                LocalPathSecurity.hasNtfsAdsColon(rawStaging)
            ) {
                return@post call.respond(
                    HttpStatusCode.BadRequest,
                    ApiError(code = "PLUGIN_ERROR", message = "非法的插件源目录路径"),
                )
            }
            try {
                // 优先以服务端真实 ToolCatalog 现役工具名表做撞名校验，避免跨端拿手机本地目录误判。
                val serverToolNames = services.existingToolNames?.invoke() ?: body.existingToolNames
                val tracked = trackedStagedDirs[rawStaging]
                val effectiveRemoveSource = body.removeSource && (tracked != null || store is PluginManager)
                val manifest = withContext(Dispatchers.IO) {
                    store.installFrom(
                        File(rawStaging),
                        serverToolNames,
                        effectiveRemoveSource,
                        body.confirmHighRisk == true,
                    )
                }
                trackedStagedDirs.remove(rawStaging)
                eventBus.invalidate(InvalidateScopes.PLUGINS, manifest.id)
                call.respond(StringValueDto(ServerProtocol.json.encodeToString(PluginManifest.serializer(), manifest)))
            } catch (e: PluginException) {
                call.respond(HttpStatusCode.BadRequest, ApiError(code = "PLUGIN_ERROR", message = e.message ?: "插件安装失败"))
            }
        }
        post("/stage/cancel") {
            val store = services.plugins ?: return@post call.respondNotImplemented("plugins")
            val body = call.receive<PluginStageCleanupDto>()
            val rawStaging = body.stagingPath.trim()
            if (rawStaging.isNotEmpty() &&
                !LocalPathSecurity.hasUnsafeUncOrDevicePrefix(rawStaging) &&
                !LocalPathSecurity.hasNtfsAdsColon(rawStaging)
            ) {
                trackedStagedDirs.remove(rawStaging)?.let { store.cancelStaged(it) }
            }
            call.respond(BoolResponseDto(true))
        }
        patch("/{id}/enabled") {
            val store = services.plugins ?: return@patch call.respondNotImplemented("plugins")
            val id = call.requireValidPluginId() ?: return@patch
            val body = call.receive<PluginToggleDto>()
            try {
                store.setEnabled(id, body.enabled)
                eventBus.invalidate(InvalidateScopes.PLUGINS, id)
                call.respond(BoolResponseDto(true))
            } catch (e: PluginException) {
                call.respond(HttpStatusCode.BadRequest, ApiError(code = "PLUGIN_ERROR", message = e.message ?: "非法插件 ID"))
            }
        }
        patch("/{id}/ui-enabled") {
            val store = services.plugins ?: return@patch call.respondNotImplemented("plugins")
            val id = call.requireValidPluginId() ?: return@patch
            val body = call.receive<PluginToggleDto>()
            try {
                store.setUiEnabled(id, body.enabled)
                eventBus.invalidate(InvalidateScopes.PLUGINS, id)
                call.respond(BoolResponseDto(true))
            } catch (e: PluginException) {
                call.respond(HttpStatusCode.BadRequest, ApiError(code = "PLUGIN_ERROR", message = e.message ?: "非法插件 ID"))
            }
        }
        delete("/{id}") {
            val store = services.plugins ?: return@delete call.respondNotImplemented("plugins")
            val id = call.requireValidPluginId() ?: return@delete
            try {
                store.uninstall(id)
                eventBus.invalidate(InvalidateScopes.PLUGINS, id)
                call.respond(BoolResponseDto(true))
            } catch (e: PluginException) {
                call.respond(HttpStatusCode.BadRequest, ApiError(code = "PLUGIN_ERROR", message = e.message ?: "卸载插件失败"))
            }
        }
        get("/{id}/config") {
            val store = services.plugins ?: return@get call.respondNotImplemented("plugins")
            val id = call.requireValidPluginId() ?: return@get
            try {
                call.respond(store.configValues(id))
            } catch (e: PluginException) {
                call.respond(HttpStatusCode.BadRequest, ApiError(code = "PLUGIN_ERROR", message = e.message ?: "读取插件配置失败"))
            }
        }
        put("/{id}/config/{key}") {
            val store = services.plugins ?: return@put call.respondNotImplemented("plugins")
            val id = call.requireValidPluginId() ?: return@put
            val key = call.requirePathParam("key") ?: return@put
            val body = call.receive<PluginConfigValueDto>()
            try {
                store.setConfigValue(id, key, body.value)
                eventBus.invalidate(InvalidateScopes.PLUGINS, id)
                call.respond(BoolResponseDto(true))
            } catch (e: PluginException) {
                call.respond(HttpStatusCode.BadRequest, ApiError(code = "PLUGIN_ERROR", message = e.message ?: "写入插件配置失败"))
            }
        }
        get("/{id}/ui-asset") {
            val store = services.plugins ?: return@get call.respondNotImplemented("plugins")
            val id = call.requireValidPluginId() ?: return@get
            val relPath = call.request.queryParameters["path"].orEmpty()
            val plugin = store.plugins.value.firstOrNull { it.manifest.id == id }
            if (plugin != null && (!plugin.enabled || !plugin.uiEnabled || plugin.manifest.ui == null)) {
                return@get call.respondError(
                    HttpStatusCode.Forbidden,
                    "PLUGIN_UI_DISABLED",
                    "插件 '$id' 或其 UI 面板已禁用。",
                )
            }
            val file = store.resolveUiAsset(id, relPath) ?: return@get call.respondNotFound("Plugin UI asset not found")
            val bytes = withContext(Dispatchers.IO) { readFileBytesBounded(file, MAX_UI_ASSET_BYTES) }
                ?: return@get call.respondError(
                    HttpStatusCode.PayloadTooLarge,
                    ERROR_CODE_PAYLOAD_TOO_LARGE,
                    "Plugin UI asset exceeds maximum size (${MAX_UI_ASSET_BYTES / (1024 * 1024)} MiB)",
                )
            val contentType = resolvePluginUiAssetContentType(file.name)
            call.applyPluginUiAssetSecurityHeaders()
            call.respondBytes(bytes, contentType)
        }
        post("/{id}/ui-action/{fn}") {
            val store = services.plugins ?: return@post call.respondNotImplemented("plugins")
            val id = call.requireValidPluginId() ?: return@post
            val fn = call.requirePathParam("fn") ?: return@post
            val body = call.receive<PluginUiInvokeRequestDto>()
            try {
                val res = store.invokeUiAction(id, fn, body.args)
                call.respond(PluginUiInvokeResponseDto(res))
            } catch (e: Throwable) {
                call.respond(HttpStatusCode.BadRequest, ApiError(code = "PLUGIN_UI_ERROR", message = e.message ?: "插件调用失败"))
            }
        }
    }
}

private fun IndexedSessionEvent.toDto(): IndexedSessionEventDto =
    IndexedSessionEventDto(event = event, segment = segment, offset = offset, bytes = bytes)

private fun IndexedSessionEventDto.toDomain(): IndexedSessionEvent =
    IndexedSessionEvent(event = event, segment = segment, offset = offset, bytes = bytes)

private fun PluginRiskReport.toWireDto(): PluginRiskReportDto = PluginRiskReportDto(
    tier = PluginRiskClassifier.toWireTier(tier),
    requiresSecondConfirm = requiresSecondConfirm,
    warnings = warnings,
)

private suspend fun io.ktor.server.application.ApplicationCall.requireValidPluginId(): String? {
    val raw = requirePathParam("id") ?: return null
    return try {
        validatePluginId(raw)
    } catch (e: PluginException) {
        respond(HttpStatusCode.BadRequest, ApiError(code = "PLUGIN_ERROR", message = e.message ?: "非法插件 ID"))
        null
    }
}
