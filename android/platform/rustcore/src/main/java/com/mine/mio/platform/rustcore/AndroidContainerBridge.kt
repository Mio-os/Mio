package com.mine.mio.platform.rustcore

import com.mine.mio.core.domain.repository.ContainerRuntimeRepository
import com.mine.mio.core.model.ContainerCapability
import com.mine.mio.core.model.ContainerRuntimeStatus
import com.mine.mio.core.model.RootfsImageInfo
import kotlinx.coroutines.flow.first
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * Android PRoot Linux 容器管理与容器真实能力 JNI 回调桥：
 * - 与 `ServerProtocol.json`（`classDiscriminator = "type"`, `encodeDefaults = true`, `explicitNulls = false`）字节级对齐；
 * - 供 Rust `mio-platform-android::AndroidContainerBridge` 经统一 `"container"` 域透传 `/api/v1/containers/` 路由。
 */
internal object AndroidContainerBridge {

    private val wireJson = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        explicitNulls = false
        classDiscriminator = "type"
    }

    private val statusMapSerializer = MapSerializer(String.serializer(), ContainerRuntimeStatus.serializer())

    fun handleCapabilityDetail(provider: () -> ContainerCapability?): JsonElement {
        val cap = provider() ?: return JsonNull
        return wireJson.encodeToJsonElement(ContainerCapability.serializer(), cap)
    }

    suspend fun handleContainerRuntime(
        op: String,
        payload: JsonObject,
        provider: () -> ContainerRuntimeRepository?,
        rootfsDirProvider: ((String) -> String?)? = null,
    ): JsonElement {
        val repo = provider()
        if (op == "available") return JsonPrimitive(repo != null)
        if (op == "rootfs_dir") {
            val dir = rootfsDirProvider?.invoke(payload.str("containerId"))?.takeIf(String::isNotBlank)
            return if (dir == null) JsonNull else JsonPrimitive(dir)
        }
        if (repo == null) error("Android ContainerRuntimeRepository 未注入")
        return when (op) {
            "snapshot" -> {
                val activeStatuses = repo.status.first()
                val failures = repo.installFailures.first()
                val containerIds = (payload["containerIds"] as? JsonArray)
                    ?.mapNotNull { (it as? JsonPrimitive)?.takeUnless { p -> p is JsonNull }?.content?.takeIf(String::isNotBlank) }
                    .orEmpty()
                val merged = LinkedHashMap<String, ContainerRuntimeStatus>(activeStatuses)
                for (id in containerIds) {
                    if (id !in merged) {
                        merged[id] = repo.statusOf(id)
                    }
                }
                buildJsonObject {
                    put("defaultContainerUrl", repo.defaultContainerUrl)
                    put("statuses", wireJson.encodeToJsonElement(statusMapSerializer, merged))
                    put(
                        "installFailures",
                        buildJsonObject {
                            failures.forEach { (k, v) -> put(k, v) }
                        },
                    )
                }
            }
            "install" -> {
                val err = repo.install(payload.str("containerId"), payload.str("url"))
                if (err == null) JsonNull else JsonPrimitive(err)
            }
            "start_install" -> {
                JsonPrimitive(repo.startInstall(payload.str("containerId"), payload.str("url")))
            }
            "reinstall" -> {
                val err = repo.reinstall(payload.str("containerId"), payload.str("url"))
                if (err == null) JsonNull else JsonPrimitive(err)
            }
            "uninstall" -> {
                val err = repo.uninstall(payload.str("containerId"))
                if (err == null) JsonNull else JsonPrimitive(err)
            }
            "image_info" -> {
                val info = repo.imageInfo(payload.str("containerId"))
                if (info == null) JsonNull else wireJson.encodeToJsonElement(RootfsImageInfo.serializer(), info)
            }
            "container_path" -> JsonPrimitive(repo.containerPath(payload.str("containerId")))
            "clear_failure" -> {
                repo.clearInstallFailure(payload.str("containerId"))
                JsonPrimitive(true)
            }
            else -> error("未知 container 操作：$op")
        }
    }
}
