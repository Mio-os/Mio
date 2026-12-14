package com.mine.mio.platform.rustcore

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/**
 * Rust `AndroidProotSandboxExecutor` 通过 JNI `workenv/proot_launch_spec` 请求 Android PRoot 启动规格的契约。
 */
data class ProotLaunchRequest(
    val workenvId: String?,
    val sandboxRoot: String,
    val cwd: String,
    val command: String,
    val sandboxStrict: Boolean,
    val allowNetwork: Boolean,
)

data class ProotLaunchSpecResult(
    val argv: List<String>,
    val env: Map<String, String>,
    val workingDirectory: String? = null,
)

internal object AndroidProotSandboxBridge {
    fun handleProotLaunchSpec(
        payload: JsonObject,
        provider: ((ProotLaunchRequest) -> ProotLaunchSpecResult)?,
    ): JsonElement {
        val fn = provider ?: error("手机端未注入 PRoot 容器启动器，请先到「设置 → 工作环境」安装 Linux 容器。")
        val req = ProotLaunchRequest(
            workenvId = payload["workenvId"]
                ?.takeIf { it !is JsonNull }
                ?.jsonPrimitive?.content
                ?.takeIf { it.isNotBlank() },
            sandboxRoot = payload["sandboxRoot"]?.jsonPrimitive?.content.orEmpty(),
            cwd = payload["cwd"]?.jsonPrimitive?.content.orEmpty(),
            command = payload["command"]?.jsonPrimitive?.content.orEmpty(),
            sandboxStrict = payload["sandboxStrict"]?.jsonPrimitive?.booleanOrNull ?: true,
            allowNetwork = payload["allowNetwork"]?.jsonPrimitive?.booleanOrNull ?: true,
        )
        val spec = fn(req)
        return buildJsonObject {
            put("argv", buildJsonArray { spec.argv.forEach { add(JsonPrimitive(it)) } })
            put("env", buildJsonObject { spec.env.forEach { (k, v) -> put(k, v) } })
            if (spec.workingDirectory != null) {
                put("workingDirectory", spec.workingDirectory)
            }
        }
    }
}
