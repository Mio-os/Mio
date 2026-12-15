package com.mine.mio.platform.rustcore

import com.mine.mio.core.domain.repository.LinuxEnvRepository
import com.mine.mio.core.model.LinuxEnvStatus
import com.mine.mio.core.model.RootfsImageInfo
import com.mine.mio.core.model.WorkEnvCapability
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
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/**
 * Android PRoot Linux 容器管理与工作环境真实能力 JNI 回调桥：
 * - 与 `ServerProtocol.json`（`classDiscriminator = "type"`, `encodeDefaults = true`, `explicitNulls = false`）字节级对齐；
 * - 供 Rust `mio-platform-android::AndroidLinuxEnvBridge` 透传 `/api/v1/linux-env*` 与 `/api/v1/workenvs/capabilities`。
 */
internal object AndroidLinuxEnvBridge {

    private val wireJson = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        explicitNulls = false
        classDiscriminator = "type"
    }

    private val statusMapSerializer = MapSerializer(String.serializer(), LinuxEnvStatus.serializer())

    fun handleCapabilityDetail(provider: () -> WorkEnvCapability?): JsonElement {
        val cap = provider() ?: return JsonNull
        return wireJson.encodeToJsonElement(WorkEnvCapability.serializer(), cap)
    }

    suspend fun handleLinuxEnv(
        op: String,
        payload: JsonObject,
        provider: () -> LinuxEnvRepository?,
        rootfsDirProvider: ((String) -> String?)? = null,
    ): JsonElement {
        val repo = provider()
        if (op == "available") return JsonPrimitive(repo != null)
        if (op == "rootfs_dir") {
            val dir = rootfsDirProvider?.invoke(payload.str("envId"))?.takeIf(String::isNotBlank)
            return if (dir == null) JsonNull else JsonPrimitive(dir)
        }
        if (repo == null) error("Android LinuxEnvRepository 未注入")
        return when (op) {
            "snapshot" -> {
                val activeStatuses = repo.status.first()
                val failures = repo.installFailures.first()
                val envIds = (payload["envIds"] as? JsonArray)
                    ?.mapNotNull { it.jsonPrimitive.contentOrNull?.takeIf(String::isNotBlank) }
                    .orEmpty()
                val merged = LinkedHashMap<String, LinuxEnvStatus>(activeStatuses)
                for (id in envIds) {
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
                val err = repo.install(payload.str("envId"), payload.str("url"))
                if (err == null) JsonNull else JsonPrimitive(err)
            }
            "start_install" -> {
                JsonPrimitive(repo.startInstall(payload.str("envId"), payload.str("url")))
            }
            "reinstall" -> {
                val err = repo.reinstall(payload.str("envId"), payload.str("url"))
                if (err == null) JsonNull else JsonPrimitive(err)
            }
            "uninstall" -> {
                val err = repo.uninstall(payload.str("envId"))
                if (err == null) JsonNull else JsonPrimitive(err)
            }
            "image_info" -> {
                val info = repo.imageInfo(payload.str("envId"))
                if (info == null) JsonNull else wireJson.encodeToJsonElement(RootfsImageInfo.serializer(), info)
            }
            "container_path" -> JsonPrimitive(repo.containerPath(payload.str("envId")))
            "clear_failure" -> {
                repo.clearInstallFailure(payload.str("envId"))
                JsonPrimitive(true)
            }
            else -> error("未知 linux_env 操作：$op")
        }
    }

    private fun JsonObject.str(key: String): String =
        this[key]?.takeIf { it !is JsonNull }?.jsonPrimitive?.contentOrNull.orEmpty()
}
