package com.mine.mio.platform.rustcore

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * Rust `AndroidProotSandboxExecutor` 通过 JNI `container/proot_launch_spec` 请求 Android PRoot 启动规格的契约。
 */
data class ProotLaunchRequest(
    val containerId: String?,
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

data class PrivilegedExecRequest(
    val target: String,
    val containerId: String?,
    val sandboxRoot: String,
    val cwd: String,
    val command: String,
    val timeoutMs: Long,
)

data class PrivilegedExecResult(
    val exitCode: Int,
    val output: String,
    val timedOut: Boolean = false,
)

data class AndroidContainerEnvStatusResult(
    val privilegeTier: String = "standard",
    val prootReady: Boolean = false,
    val allFilesGranted: Boolean = false,
    val sharedStorageRoot: String? = null,
)

internal object AndroidProotSandboxBridge {
    internal const val MAX_PRIVILEGED_OUTPUT_BYTES: Int = 256 * 1024
    internal const val OUTPUT_TRUNCATION_MARKER: String =
        "\n... [truncated: output exceeded 256 KiB JNI limit]"

    fun handleProotLaunchSpec(
        payload: JsonObject,
        provider: ((ProotLaunchRequest) -> ProotLaunchSpecResult)?,
    ): JsonElement {
        val fn = provider ?: error("手机端未注入 PRoot 容器启动器，请先到「设置 → Linux 容器」安装 Linux 容器。")
        val req = ProotLaunchRequest(
            containerId = payload.optStr("containerId"),
            sandboxRoot = payload.str("sandboxRoot"),
            cwd = payload.str("cwd"),
            command = payload.str("command"),
            sandboxStrict = payload.optBool("sandboxStrict") ?: true,
            allowNetwork = payload.optBool("allowNetwork") ?: true,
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

    suspend fun handlePrivilegedExec(
        payload: JsonObject,
        provider: (suspend (PrivilegedExecRequest) -> PrivilegedExecResult)?,
    ): JsonElement {
        val fn = provider ?: error("当前节点未注入 Android 特权 Shell 执行器（ADB / Root）。")
        val req = PrivilegedExecRequest(
            target = payload.str("target"),
            containerId = payload.optStr("containerId"),
            sandboxRoot = payload.str("sandboxRoot"),
            cwd = payload.str("cwd"),
            command = payload.str("command"),
            timeoutMs = payload.optLong("timeoutMs") ?: 15_000L,
        )
        val out = fn(req)
        return buildJsonObject {
            put("exitCode", out.exitCode)
            put("output", capBridgeOutput(out.output))
            put("timedOut", out.timedOut)
        }
    }

    /**
     * 按 UTF-8 字节上限截断经 JNI 回传的 Shell 输出（默认 256 KiB），避免大输出导致 ART OOM。
     * 在完整 Unicode 码点边界截断，绝不拆裂 UTF-16 代理对或多字节 UTF-8 字符。
     */
    internal fun capBridgeOutput(
        raw: String,
        maxBytes: Int = MAX_PRIVILEGED_OUTPUT_BYTES,
    ): String {
        if (maxBytes <= 0 || raw.isEmpty()) return ""
        if (raw.length <= maxBytes / 3) return raw

        val markerBytes = OUTPUT_TRUNCATION_MARKER.toByteArray(Charsets.UTF_8).size
        val contentBudget = (maxBytes - markerBytes).coerceAtLeast(0)
        var totalBytes = 0
        var cutIndex = 0
        var i = 0
        while (i < raw.length) {
            val cp = Character.codePointAt(raw, i)
            val charCount = Character.charCount(cp)
            val cpBytes = utf8ByteLength(cp)
            if (totalBytes + cpBytes > maxBytes) {
                return if (maxBytes < markerBytes) {
                    OUTPUT_TRUNCATION_MARKER.take(maxBytes)
                } else {
                    raw.substring(0, cutIndex) + OUTPUT_TRUNCATION_MARKER
                }
            }
            totalBytes += cpBytes
            i += charCount
            if (totalBytes <= contentBudget) {
                cutIndex = i
            }
        }
        return raw
    }

    private fun utf8ByteLength(codePoint: Int): Int = when {
        codePoint <= 0x7F -> 1
        codePoint <= 0x7FF -> 2
        codePoint <= 0xFFFF -> 3
        else -> 4
    }
}
