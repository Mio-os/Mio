package com.mine.mio.platform.rustcore

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.annotation.Keep
import com.mine.mio.core.browser.BrowserBackend
import com.mine.mio.core.browser.BrowserHistoryAction
import com.mine.mio.core.browser.BrowserReadRequest
import com.mine.mio.core.device.DeviceBackend
import com.mine.mio.core.device.DeviceOpResult
import com.mine.mio.core.domain.repository.LinuxEnvRepository
import com.mine.mio.core.model.WorkEnvCapability
import com.mine.mio.core.plugin.PluginJsEngine
import com.mine.mio.core.tools.local.webgrab.WebGrabTextFormat
import java.io.File
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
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
    private val linuxEnvProvider: () -> LinuxEnvRepository? = { null },
    private val rootfsDirProvider: ((String) -> String?)? = null,
    private val hostFsProvider: () -> AndroidHostFsDelegate? = { null },
    private val workenvCapabilityDetailProvider: () -> WorkEnvCapability? = { null },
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
            "browser" -> runBlocking { handleBrowser(op, payload) }
            "device" -> runBlocking { handleDevice(op, payload) }
            "sandbox" -> runBlocking { handleSandbox(op, payload) }
            "workenv" -> runBlocking { handleWorkenv(op, payload) }
            "linux_env" -> runBlocking {
                AndroidLinuxEnvBridge.handleLinuxEnv(op, payload, linuxEnvProvider, rootfsDirProvider)
            }
            "host_fs" -> runBlocking { AndroidHostFsBridge.handleHostFs(op, payload, hostFsProvider) }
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

    private suspend fun handleBrowser(op: String, payload: JsonObject): JsonElement {
        val backend = browserProvider()
        if (op == "available") return JsonPrimitive(backend != null)
        if (backend == null) error("Android WebView 浏览器后端未注入")
        val sid = "rust-ffi"
        return when (op) {
            "status" -> {
                val raw = backend.sessionStatus()
                val tabs = normalizeTabsArray(raw["tabs"] as? JsonArray)
                buildJsonObject {
                    put("running", raw["running"]?.jsonPrimitive?.booleanOrNull ?: false)
                    put("visible", raw["visible"]?.jsonPrimitive?.booleanOrNull ?: false)
                    put("desktopMode", raw["desktop"]?.jsonPrimitive?.booleanOrNull ?: false)
                    put("backend", "android-webview")
                    put("available", true)
                    put("tabs", tabs)
                }
            }
            "start" -> {
                val res = backend.sessionStart(
                    sessionId = sid,
                    rawUrl = payload.optStr("url"),
                    desktop = payload.optBool("desktop"),
                    reveal = payload.optBool("reveal") ?: false,
                )
                tabFromJson(res, payload.optStr("url").orEmpty())
            }
            "close_session" -> {
                backend.sessionClose()
                JsonPrimitive("已关闭 Android WebView 浏览器会话。")
            }
            "open" -> {
                val url = payload.str("url")
                val res = backend.open(sid, url, newTab = true, desktop = payload.optBool("desktop"), trace = null)
                tabInfoJson(
                    id = "active",
                    title = res.snapshot?.title.orEmpty(),
                    url = res.url ?: res.snapshot?.url ?: url,
                    active = true,
                )
            }
            "navigate" -> {
                val url = payload.str("url")
                val res = backend.open(sid, url, newTab = false, desktop = payload.optBool("desktop"), trace = null)
                tabInfoJson(
                    id = payload.optStr("tabId") ?: "active",
                    title = res.snapshot?.title.orEmpty(),
                    url = res.url ?: res.snapshot?.url ?: url,
                    active = true,
                )
            }
            "snapshot" -> {
                val (text, _) = backend.readPageContent(
                    sid,
                    BrowserReadRequest(
                        format = WebGrabTextFormat.MARKDOWN,
                        selector = null,
                        slice = null,
                        script = null,
                        maxChars = 16_000,
                    ),
                )
                JsonPrimitive(text)
            }
            "click" -> {
                val sel = payload.str("selector")
                val cmd = buildJsonObject {
                    put("action", "click")
                    put(
                        "locator",
                        buildJsonObject {
                            put("by", "css")
                            put("value", sel)
                        },
                    )
                }
                val res = backend.act(sid, cmd, waitText = "", trace = null)
                JsonPrimitive(ensureActSucceeded("click", sel, res.status, res.text))
            }
            "type_text" -> {
                val sel = payload.str("selector")
                val text = payload.str("text")
                val cmd = buildJsonObject {
                    put("action", "fill")
                    put(
                        "locator",
                        buildJsonObject {
                            put("by", "css")
                            put("value", sel)
                        },
                    )
                    put("value", text)
                }
                val res = backend.act(sid, cmd, waitText = "", trace = null)
                JsonPrimitive(ensureActSucceeded("fill", sel, res.status, res.text))
            }
            "scroll" -> {
                val dy = payload.optInt("deltaY") ?: 480
                val direction = when {
                    dy <= -50_000 -> "top"
                    dy >= 50_000 -> "bottom"
                    dy >= 0 -> "down"
                    else -> "up"
                }
                val cmd = buildJsonObject {
                    put("action", "scroll")
                    put("direction", direction)
                }
                val res = backend.act(sid, cmd, waitText = "", trace = null)
                JsonPrimitive(ensureActSucceeded("scroll", direction, res.status, res.text))
            }
            "eval_js" -> {
                val res = backend.evalJs(sid, payload.str("script"), timeoutMs = 15_000L)
                val status = res.optStr("status").orEmpty()
                if (status.isNotEmpty() && status != "ok") {
                    val detail = res.optStr("error")?.takeIf { it.isNotBlank() } ?: status
                    error("页面脚本执行失败（$status）：$detail")
                }
                val raw = res["value"] ?: res["result"]
                JsonPrimitive(unwrapEvalJsResult(raw))
            }
            "screenshot" -> {
                val (meta, rawPath) = backend.captureScreenshot(sid, grid = false, numbers = false, quality = 80)
                val filePath = rawPath?.let(::stripFileScheme)
                val file = filePath?.let(::File)?.takeIf { it.isFile }
                    ?: run {
                        val status = meta.optStr("status")?.takeIf { it.isNotBlank() }
                        val hint = when (status) {
                            "needs_visible_page" -> "（needs_visible_page：请先调用 browser_session(action=\"start\", reveal=true) 展开可见页面后再截图）"
                            null -> ""
                            else -> "（status=$status）"
                        }
                        error("Android WebView 截图失败$hint")
                    }
                JsonPrimitive(java.util.Base64.getEncoder().encodeToString(file.readBytes()))
            }
            "activate_tab" -> {
                val tabId = payload.str("tabId")
                if (tabId.isBlank()) error("缺少 tabId")
                backend.tabSwitch(tabId)
                JsonPrimitive("已切换并激活标签页 $tabId。")
            }
            "list_tabs" -> {
                val raw = backend.tabsList()
                normalizeTabsArray(raw["tabs"] as? JsonArray)
            }
            "back" -> {
                val res = backend.navigate(sid, BrowserHistoryAction.Back, trace = null)
                JsonPrimitive(res.text ?: res.status)
            }
            "close" -> {
                val tabId = payload.optStr("tabId").orEmpty()
                if (tabId.isNotBlank()) backend.tabClose(tabId) else backend.sessionClose()
                JsonPrimitive("已关闭标签页。")
            }
            else -> error("未知 browser 操作：$op")
        }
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
            "dump_ui" -> JsonPrimitive(backend.dumpUi(full = payload.optBool("full") ?: false).unwrap())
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

    private fun normalizeTabsArray(rawTabs: JsonArray?): JsonArray = buildJsonArray {
        rawTabs?.forEach { elem ->
            val obj = elem as? JsonObject ?: return@forEach
            val id = obj["tabId"]?.jsonPrimitive?.content
                ?: obj["tab_id"]?.jsonPrimitive?.content
                ?: obj["id"]?.jsonPrimitive?.content
                ?: return@forEach
            add(
                tabInfoJson(
                    id = id,
                    title = obj["title"]?.jsonPrimitive?.content.orEmpty(),
                    url = obj["url"]?.jsonPrimitive?.content.orEmpty(),
                    active = obj["active"]?.jsonPrimitive?.booleanOrNull ?: false,
                ),
            )
        }
    }

    private fun tabFromJson(raw: JsonObject, fallbackUrl: String): JsonObject = tabInfoJson(
        id = raw["tabId"]?.jsonPrimitive?.content
            ?: raw["tab_id"]?.jsonPrimitive?.content
            ?: "active",
        title = raw["title"]?.jsonPrimitive?.content.orEmpty(),
        url = raw["url"]?.jsonPrimitive?.content ?: fallbackUrl,
        active = true,
    )

    private fun tabInfoJson(id: String, title: String, url: String, active: Boolean) = buildJsonObject {
        put("tabId", id)
        put("title", title)
        put("url", url)
        put("active", active)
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

    private fun JsonObject.str(key: String): String = this[key]?.jsonPrimitive?.content.orEmpty()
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

/**
 * 基于 Android Keystore（TEE 硬件托管 AES-256-GCM）保护 Rust `mio-db` 主密钥。
 */
class AndroidKeystoreProtector(
    private val keyAlias: String = "mio.rust.master_key.v1",
) {
    fun protect(plain: ByteArray): ByteArray {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey())
        return cipher.iv + cipher.doFinal(plain)
    }

    fun unprotect(blob: ByteArray): ByteArray {
        require(blob.size > IV_SIZE) { "Android Keystore 密文长度非法" }
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, getOrCreateKey(), GCMParameterSpec(TAG_BITS, blob, 0, IV_SIZE))
        return cipher.doFinal(blob, IV_SIZE, blob.size - IV_SIZE)
    }

    private fun getOrCreateKey(): SecretKey {
        val ks = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        (ks.getKey(keyAlias, null) as? SecretKey)?.let { return it }
        synchronized(LOCK) {
            val again = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
            (again.getKey(keyAlias, null) as? SecretKey)?.let { return it }
            val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
            gen.init(
                KeyGenParameterSpec.Builder(
                    keyAlias,
                    KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
                )
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setKeySize(256)
                    .build(),
            )
            return gen.generateKey()
        }
    }

    private companion object {
        const val ANDROID_KEYSTORE = "AndroidKeyStore"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val IV_SIZE = 12
        const val TAG_BITS = 128
        val LOCK = Any()
    }
}

interface AndroidFieldCipher {
    fun encrypt(plain: String): String
    fun decrypt(stored: String): String
}

/**
 * 与 Android JVM `KeystoreApiKeyCipher` 100% 字节级互通的字段加解密器：
 * 共用同一把 Android Keystore 硬件密钥别名 `mio.provider.api_key.v1` 与 `enc:v1:<base64(iv12||ct||tag16)>` 格式，
 * 确保 JVM 与 Rust 双向热切时所有 Provider API Key 与 OAuth 令牌无损互通。
 */
class AndroidSharedKeystoreFieldCipher(
    private val protector: AndroidKeystoreProtector = AndroidKeystoreProtector(keyAlias = SHARED_KEY_ALIAS),
) : AndroidFieldCipher {
    override fun encrypt(plain: String): String {
        if (plain.isEmpty() || plain.startsWith(PREFIX)) return plain
        val sealed = protector.protect(plain.toByteArray(Charsets.UTF_8))
        return PREFIX + Base64.encodeToString(sealed, Base64.NO_WRAP)
    }

    override fun decrypt(stored: String): String {
        if (stored.isEmpty()) return ""
        if (!stored.startsWith(PREFIX)) return stored
        return runCatching {
            val raw = Base64.decode(stored.removePrefix(PREFIX), Base64.NO_WRAP)
            String(protector.unprotect(raw), Charsets.UTF_8)
        }.getOrDefault("")
    }

    private companion object {
        const val PREFIX = "enc:v1:"
        const val SHARED_KEY_ALIAS = "mio.provider.api_key.v1"
    }
}
