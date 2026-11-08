package com.mine.minechat.core.plugin

import java.net.HttpURLConnection
import java.net.URI

// 桥面：宿主能力按 manifest 权限声明注册（D6/D8 第二层）——声明过才可见，未声明一律 undefined。
object PluginBridges {
    const val PERMISSION_HTTP = "http"
    const val MAX_BODY_BYTES = 1_000_000
    private const val TIMEOUT_MS = 15_000

    // 按 manifest 权限集构建桥表；未声明 http 则 JS 侧 mc_http_* 全 undefined。
    fun forPermissions(permissions: Collection<String>): Map<String, PluginBridge> = buildMap {
        if (PERMISSION_HTTP in permissions) {
            put("mc_http_get", PluginBridge { args -> httpGet(requireUrl(args, 0, "mc_http_get")) })
            put("mc_http_post", PluginBridge { args -> httpPost(requireUrl(args, 0, "mc_http_post"), args.getOrElse(1) { "" }) })
        }
    }

    private fun requireUrl(args: List<String>, index: Int, bridge: String): String {
        val url = args.getOrNull(index).orEmpty()
        if (url.isBlank()) throw PluginException("桥 $bridge 缺少 url 参数")
        return url
    }

    // GET：只收 http/https（拒 file/ftp 等——入口一道守卫）；读满上限即断，返回原文。
    fun httpGet(url: String): String? = exchange(url, "GET", null)

    // POST：body 原样发送（JSON 串由插件自己拼）。
    fun httpPost(url: String, body: String): String? = exchange(url, "POST", body)

    private fun exchange(url: String, method: String, body: String?): String? {
        val uri = try {
            URI(url)
        } catch (e: Throwable) {
            throw PluginException("URL 非法：$url")
        }
        if (uri.scheme != "http" && uri.scheme != "https") {
            throw PluginException("桥只允许 http/https，拒绝：${uri.scheme ?: "无协议"}")
        }
        val conn = (uri.toURL().openConnection() as HttpURLConnection).apply {
            requestMethod = method
            connectTimeout = TIMEOUT_MS
            readTimeout = TIMEOUT_MS
            if (body != null) {
                doOutput = true
                setRequestProperty("Content-Type", "application/json")
            }
        }
        try {
            if (body != null) {
                conn.outputStream.use { os -> os.write(body.toByteArray()) }
            }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream ?: return "HTTP $code（无响应体）"
            val bytes = stream.use { it.readBytes() }
            val text = String(bytes, Charsets.UTF_8)
            return if (text.length > MAX_BODY_BYTES) text.take(MAX_BODY_BYTES) + "\n（超 ${MAX_BODY_BYTES / 1000}K 字符已截断）" else text
        } catch (e: PluginException) {
            throw e
        } catch (e: Throwable) {
            throw PluginException("网络请求失败：${e.message ?: e.javaClass.simpleName}")
        } finally {
            conn.disconnect()
        }
    }
}
