package com.mine.mio.platform.rustcore

import android.util.Base64
import androidx.annotation.Keep
import com.mine.mio.core.browser.BrowserBackend
import com.mine.mio.core.device.DeviceBackend
import com.mine.mio.core.device.DeviceOpResult
import com.mine.mio.core.domain.repository.LinuxEnvRepository
import com.mine.mio.core.model.WorkEnvCapability
import com.mine.mio.core.plugin.PluginJsEngine
import java.io.File
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put

/**
 * Android 宿主 5 大原生插头统一回调桥（供 Rust `mio-platform-android` 经 JNI 反向调用）：
 * 1. `keystore`：Android Keystore hardware-backed AES-256-GCM 密钥保护；
 * 2. `browser`：`platform/android/browser` 多标签 WebView；
 * 3. `device`：`platform/android/mobile` 无障碍 / Shizuku / VirtualDisplay；
 * 4. `sandbox`：`platform/android/plugin-android` Jetpack 独立进程 V8；
 * 5. `workenv`：PRoot / 宿主机能力探测。
 */
@Keep
class AndroidRustHostBridge(
    private val browserProvider: () -> BrowserBackend? = { null },
    private val deviceProvider: () -> DeviceBackend? = { null },
    private val sandboxProvider: () -> PluginJsEngine? = { null },
    private val workenvCapsProvider: () -> List<String> = { emptyList() },
    private val prootLaunchSpecProvider: ((ProotLaunchRequest) -> ProotLaunchSpecResult)? = null,
    private val privilegedExecProvider: (suspend (PrivilegedExecRequest) -> PrivilegedExecResult)? = null,
    private val defaultShellTrackProvider: () -> String? = { null },
    private val linuxEnvProvider: () -> LinuxEnvRepository? = { null },
    private val rootfsDirProvider: ((String) -> String?)? = null,
    private val hostFsProvider: () -> AndroidHostFsDelegate? = { null },
    private val workenvCapabilityDetailProvider: () -> WorkEnvCapability? = { null },
    private val mediaCodecProvider: () -> com.mine.mio.core.domain.media.PlatformMediaCodec? = { null },
    private val webGrabPageFetcher: (suspend (url: String, format: String) -> Result<String>)? = null,
    private val googleLensUploader: (suspend (ByteArray) -> Result<String>)? = null,
    private val wakeupScheduler: ((Long?) -> Unit)? = null,
    private val keystoreProtector: AndroidKeystoreProtector = AndroidKeystoreProtector(),
    private val fieldCipher: AndroidFieldCipher = AndroidSharedKeystoreFieldCipher(),
) {
    private val json = Json { ignoreUnknownKeys = true }

    @Keep
    fun dispatch(domain: String, op: String, payloadJson: String): String = try {
        val payload = if (payloadJson.isBlank()) {
            JsonObject(emptyMap())
        } else {
            json.parseToJsonElement(payloadJson).jsonObject
        }
        val data: JsonElement = when (domain) {
            "keystore" -> handleKeystore(op, payload)
            "browser" -> runBlocking { AndroidBrowserHostBridge.handleBrowser(op, payload, browserProvider) }
            "device" -> runBlocking { handleDevice(op, payload) }
            "sandbox" -> runBlocking { handleSandbox(op, payload) }
            "workenv" -> runBlocking { handleWorkenv(op, payload) }
            "linux_env" -> runBlocking {
                AndroidLinuxEnvBridge.handleLinuxEnv(op, payload, linuxEnvProvider, rootfsDirProvider)
            }
            "host_fs" -> runBlocking { AndroidHostFsBridge.handleHostFs(op, payload, hostFsProvider) }
            "media" -> AndroidMediaAndToolsHostBridge.handleMedia(op, payload, mediaCodecProvider)
            "webgrab" -> runBlocking {
                AndroidMediaAndToolsHostBridge.handleWebGrab(op, payload, webGrabPageFetcher, googleLensUploader)
            }
            "system" -> AndroidMediaAndToolsHostBridge.handleSystem(op, payload, wakeupScheduler)
            else -> return errJson("未知桥接域：$domain/$op")
        }
        okJson(data)
    } catch (t: Throwable) {
        errJson(t.message ?: t.javaClass.simpleName)
    }

    private fun handleKeystore(op: String, payload: JsonObject): JsonElement = when (op) {
        "protect" -> {
            val plain = Base64.decode(payload.str("plainBase64"), Base64.DEFAULT)
            val sealed = keystoreProtector.protect(plain)
            JsonPrimitive(Base64.encodeToString(sealed, Base64.NO_WRAP))
        }
        "unprotect" -> {
            val blob = Base64.decode(payload.str("blobBase64"), Base64.DEFAULT)
            val plain = keystoreProtector.unprotect(blob)
            JsonPrimitive(Base64.encodeToString(plain, Base64.NO_WRAP))
        }
        "encrypt_field" -> JsonPrimitive(fieldCipher.encrypt(payload.str("plain")))
        "decrypt_field" -> JsonPrimitive(fieldCipher.decrypt(payload.str("stored")))
        else -> error("未知 keystore 操作：$op")
    }

    private suspend fun handleDevice(op: String, payload: JsonObject): JsonElement {
        val backend = deviceProvider()
        if (op == "capabilities") {
            val caps = backend?.capabilities
            return buildJsonObject {
                put("platformName", "Android")
                put("headless", caps?.headless ?: true)
                put("supportsUiTree", caps?.supportsUiTree ?: false)
                put("supportsScreenshot", caps?.supportsScreenshot ?: false)
                put("supportsNotifications", caps?.supportsNotifications ?: false)
                put("supportsAdbShell", caps?.supportsAdbShell ?: false)
                put("supportsRightClick", false)
                put("supportsHotkeys", false)
            }
        }
        if (backend == null) error("Android 设备后端未注入")
        return when (op) {
            "dump_ui" -> JsonPrimitive(
                backend.dumpUi(
                    full = payload.optBool("full") ?: false,
                    viaAdb = payload.optBool("viaAdb") ?: false,
                ).unwrap(),
            )
            "find_elements" -> {
                val (hits, near) = backend.findElements(
                    text = payload.optStr("text"),
                    id = payload.optStr("id"),
                    desc = payload.optStr("desc"),
                    exact = payload.optBool("exact") ?: false,
                    limit = payload.optInt("limit") ?: 10,
                ).unwrap()
                buildJsonObject {
                    put("hits", buildJsonArray { hits.forEach { add(hitJson(it)) } })
                    put("near", buildJsonArray { near.forEach { add(hitJson(it)) } })
                }
            }
            "click_element" -> JsonPrimitive(
                backend.clickElement(
                    text = payload.optStr("text"),
                    id = payload.optStr("id"),
                    desc = payload.optStr("desc"),
                    exact = payload.optBool("exact") ?: false,
                ).unwrap(),
            )
            "screenshot" -> {
                val shot = backend.screenshot().unwrap()
                buildJsonObject {
                    put("fileUri", shot.fileUri)
                    put("screenWidth", shot.screenWidth)
                    put("screenHeight", shot.screenHeight)
                    put("imageWidth", shot.imageWidth)
                    put("imageHeight", shot.imageHeight)
                }
            }
            "tap" -> JsonPrimitive(
                backend.tap(
                    x = payload.optInt("x") ?: 0,
                    y = payload.optInt("y") ?: 0,
                    button = payload.optStr("button") ?: "left",
                    doubleClick = payload.optBool("doubleClick") ?: false,
                ).unwrap(),
            )
            "long_press" -> JsonPrimitive(
                backend.longPress(
                    x = payload.optInt("x") ?: 0,
                    y = payload.optInt("y") ?: 0,
                    durationMs = payload.optLong("durationMs") ?: 800L,
                ).unwrap(),
            )
            "swipe" -> JsonPrimitive(
                backend.swipe(
                    direction = payload.optStr("direction") ?: "up",
                    distance = (payload.optDouble("distance") ?: 0.5).toFloat(),
                ).unwrap(),
            )
            "system_action" -> JsonPrimitive(
                backend.systemAction(
                    action = payload.str("action"),
                    hotkey = payload.optStr("hotkey"),
                ).unwrap(),
            )
            "input_text" -> JsonPrimitive(
                backend.inputText(
                    text = payload.str("text"),
                    targetText = payload.optStr("targetText"),
                    targetId = payload.optStr("targetId"),
                    targetDesc = payload.optStr("targetDesc"),
                ).unwrap(),
            )
            "scroll_to_element" -> JsonPrimitive(
                backend.scrollToElement(
                    text = payload.str("text"),
                    id = payload.optStr("id"),
                    desc = payload.optStr("desc"),
                    direction = payload.optStr("direction") ?: "down",
                    maxSwipes = payload.optInt("maxSwipes") ?: 6,
                ).unwrap(),
            )
            "get_current_app" -> {
                val app = backend.getCurrentApp().unwrap()
                buildJsonObject {
                    put("appId", app.appId)
                    put("activityOrProcess", app.activityOrProcess)
                    put("windowTitle", app.windowTitle)
                }
            }
            "list_apps" -> {
                val list = backend.listApps(
                    filter = payload.optStr("filter"),
                    limit = payload.optInt("limit") ?: 40,
                ).unwrap()
                buildJsonArray {
                    list.forEach {
                        add(buildJsonObject {
                            put("label", it.label)
                            put("id", it.id)
                        })
                    }
                }
            }
            "get_app_info" -> JsonPrimitive(backend.getAppInfo(payload.str("appId")).unwrap())
            "launch_app" -> JsonPrimitive(backend.launchApp(payload.str("appId")).unwrap())
            "open_url" -> JsonPrimitive(backend.openUrl(payload.str("url")).unwrap())
            "clipboard_get" -> {
                val clip = backend.clipboardGet().unwrap()
                if (clip == null) JsonNull else JsonPrimitive(clip)
            }
            "clipboard_set" -> JsonPrimitive(backend.clipboardSet(payload.str("text")).unwrap())
            "wait_for" -> JsonPrimitive(
                backend.waitFor(
                    element = payload.optStr("element"),
                    appId = payload.optStr("appId"),
                    durationMs = payload.optInt("durationMs"),
                    timeoutMs = payload.optInt("timeoutMs") ?: 5_000,
                ).unwrap(),
            )
            "read_notifications" -> {
                val items = backend.readNotifications(
                    limit = payload.optInt("limit") ?: 10,
                    onlyToast = payload.optBool("onlyToast") ?: false,
                ).unwrap()
                buildJsonArray {
                    items.forEach { n ->
                        add(buildJsonObject {
                            put("timestamp", n.timestamp)
                            put("source", n.source)
                            put("text", n.text)
                        })
                    }
                }
            }
            "run_adb_shell" -> {
                val res = backend.runAdbShell(
                    command = payload.str("command"),
                    timeoutMs = payload.optLong("timeoutMs") ?: 15_000L,
                ).unwrap()
                buildJsonObject {
                    put("exitCode", res.exitCode)
                    put("output", res.output)
                }
            }
            else -> error("未知 device 操作：$op")
        }
    }

    private suspend fun handleSandbox(op: String, payload: JsonObject): JsonElement {
        if (op != "invoke") error("未知 sandbox 操作：$op")
        val engine = sandboxProvider() ?: error("Android Jetpack V8 沙箱引擎未注入")
        val pluginDir = File(payload.str("pluginDir"))
        val entryRel = payload.str("entryRel")
        val handler = payload.str("handler")
        val scriptFile = File(pluginDir, entryRel)
        if (!scriptFile.isFile) error("插件入口脚本不存在：${scriptFile.absolutePath}")
        val script = scriptFile.readText(Charsets.UTF_8)
        val argsJson = payload["args"]?.toString() ?: "{}"
        val configJson = payload["config"]?.toString() ?: "{}"
        val entryExpr = "(async () => { const fn = globalThis[${JsonPrimitive(handler)}]; " +
            "if (typeof fn !== 'function') throw new Error('missing handler ' + ${JsonPrimitive(handler)}); " +
            "const r = await fn($argsJson, { config: $configJson }); " +
            "return typeof r === 'string' ? r : JSON.stringify(r ?? ''); })()"
        val out = engine.execute(
            script = script,
            scriptName = entryRel,
            bridges = emptyMap(),
            preamble = null,
            entryExpression = entryExpr,
            timeoutMs = 30_000L,
        )
        return JsonPrimitive(out.orEmpty())
    }

    private suspend fun handleWorkenv(op: String, payload: JsonObject): JsonElement = when (op) {
        "capabilities" -> buildJsonArray { workenvCapsProvider().forEach { add(JsonPrimitive(it)) } }
        "capability_detail" -> AndroidLinuxEnvBridge.handleCapabilityDetail(workenvCapabilityDetailProvider)
        "proot_launch_spec" -> AndroidProotSandboxBridge.handleProotLaunchSpec(payload, prootLaunchSpecProvider)
        "privileged_exec" -> AndroidProotSandboxBridge.handlePrivilegedExec(payload, privilegedExecProvider)
        "default_shell_track" -> defaultShellTrackProvider()?.takeIf(String::isNotBlank)?.let(::JsonPrimitive) ?: JsonNull
        else -> error("未知 workenv 操作：$op")
    }

    private fun <T> DeviceOpResult<T>.unwrap(): T = when (this) {
        is DeviceOpResult.Ok -> value
        is DeviceOpResult.Err -> error(message)
    }

    private fun hitJson(h: com.mine.mio.core.device.DeviceElementHit): JsonObject = buildJsonObject {
        put("index", h.index)
        put("text", h.text)
        put("desc", h.desc)
        put("id", h.id)
        val b = h.bounds
        put("bounds", buildJsonArray {
            add(JsonPrimitive(b.getOrElse(0) { 0 }))
            add(JsonPrimitive(b.getOrElse(1) { 0 }))
            add(JsonPrimitive(b.getOrElse(2) { 0 }))
            add(JsonPrimitive(b.getOrElse(3) { 0 }))
        })
        put("clickable", h.clickable)
        put("editable", h.editable)
        put("scrollable", h.scrollable)
    }

    private fun okJson(data: JsonElement): String =
        buildJsonObject {
            put("ok", true)
            put("data", data)
        }.toString()

    private fun errJson(msg: String): String =
        buildJsonObject {
            put("ok", false)
            put("error", msg)
        }.toString()

    private fun JsonObject.str(key: String): String =
        (this[key] as? JsonPrimitive)?.takeUnless { it is JsonNull }?.content.orEmpty()
    private fun JsonObject.optStr(key: String): String? =
        this[key]?.takeIf { it !is JsonNull }?.jsonPrimitive?.content?.takeIf { it.isNotBlank() }
    private fun JsonObject.optBool(key: String): Boolean? =
        this[key]?.takeIf { it !is JsonNull }?.jsonPrimitive?.booleanOrNull
    private fun JsonObject.optInt(key: String): Int? =
        this[key]?.takeIf { it !is JsonNull }?.jsonPrimitive?.intOrNull
    private fun JsonObject.optLong(key: String): Long? =
        this[key]?.takeIf { it !is JsonNull }?.jsonPrimitive?.longOrNull
    private fun JsonObject.optDouble(key: String): Double? =
        this[key]?.takeIf { it !is JsonNull }?.jsonPrimitive?.doubleOrNull
}
