package com.mine.mio.core.websandbox

import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

// 沙箱隔离红线、外网策略、视口契约与主题 CSS 变量测试。
class SandboxContractTest {

    @Test
    fun `沙箱 Profile 与内置浏览器 MioBrowser 严格隔离`() {
        assertEquals("MioSandbox", SANDBOX_WEBVIEW_PROFILE)
        assertNotEquals("MioBrowser", SANDBOX_WEBVIEW_PROFILE)
    }

    @Test
    fun `外网策略支持全放行与离线及精确 HTTPS 白名单`() {
        assertTrue(SandboxNetworkPolicy.AllowAllExternal.allowsExternal("https", "cdn.jsdelivr.net"))
        assertTrue(SandboxNetworkPolicy.AllowAllExternal.allowsExternal("http", "example.com"))
        assertFalse(SandboxNetworkPolicy.AllowAllExternal.allowsExternal("file", "localhost"))
        assertFalse(SandboxNetworkPolicy.AllowAllExternal.allowsExternal("content", "media"))
        assertFalse(SandboxNetworkPolicy.AllowAllExternal.allowsExternal("https", ""))

        assertFalse(SandboxNetworkPolicy.Offline.allowsExternal("https", "example.com"))
        assertFalse(SandboxNetworkPolicy.Offline.allowsExternal("http", "example.com"))

        val csp = SandboxNetworkPolicy.AllowHttpsHosts(setOf("api.excalidraw.com"))
        assertTrue(csp.allowsExternal("https", "api.excalidraw.com"))
        assertTrue(csp.allowsExternal("HTTPS", "API.EXCALIDRAW.COM"))
        assertFalse(csp.allowsExternal("http", "api.excalidraw.com"))
        assertFalse(csp.allowsExternal("https", "evil.excalidraw.com"))
    }

    @Test
    fun `viewport meta 与 head 注入契约`() {
        val raw = "<html><head><title>x</title></head><body>hi</body></html>"
        val patched = ensureViewportMeta(raw)
        assertTrue(patched.contains("""<head><meta name="viewport" content="width=device-width, initial-scale=1"><title>"""))
        assertEquals(patched, ensureViewportMeta(patched))

        val pinned = pinBodyHeightAtSource(raw, 720)
        assertTrue(pinned.contains("body{height:720px!important}"))

        // 反例：<header> 绝不得误判为 <head> 并往 <header> 内部注入标签
        val headerOnly = "<html><header><h1>Title</h1></header><body>hi</body></html>"
        val headerInjected = injectIntoHead(headerOnly, "<style>a{}</style>")
        assertTrue(headerInjected.startsWith("<style>a{}</style><html><header>"))

        // 正例：先出现 <header> 后出现真 <head> 时，必须跳过 <header> 精确注入到真 <head>
        val headerThenHead = "<html><header>top</header><HEAD lang=\"zh\"><title>ok</title></HEAD></html>"
        val exactInjected = injectIntoHead(headerThenHead, "<meta name=\"viewport\">")
        assertTrue(exactInjected.contains("<header>top</header><HEAD lang=\"zh\"><meta name=\"viewport\"><title>ok</title>"))
    }

    @Test
    fun `AllowAllExternal 拦截回环私网链路本地与云元数据但放行公网与 TUN Fake-IP`() {
        val blockedHosts = listOf(
            "localhost",
            "LOCALHOST",
            "api.localhost",
            "printer.local",
            "127.0.0.1",
            "127.1",
            "0x7f000001",
            "2130706433",
            "0177.0.0.1",
            "0.0.0.0",
            "169.254.169.254",
            "metadata.google.internal",
            "metadata.goog",
            "instance-data",
            "10.0.0.1",
            "172.16.0.1",
            "192.168.1.1",
            "100.64.0.1",
            "::1",
            "[::1]",
            "::",
            "fe80::1",
            "fe80::1%eth0",
            "fc00::1",
            "fd12:3456::1",
            "::ffff:127.0.0.1",
            "::ffff:169.254.169.254",
            "::ffff:10.0.0.1",
        )
        for (host in blockedHosts) {
            assertFalse(
                SandboxNetworkPolicy.AllowAllExternal.allowsExternal("https", host),
                "AllowAllExternal must block SSRF host: $host",
            )
            assertFalse(
                SandboxNetworkPolicy.AllowAllExternal.allowsExternal("http", host),
                "AllowAllExternal must block HTTP SSRF host: $host",
            )
        }

        // 正例：公网域名、公网 IPv4/IPv6 与 Clash/Mihomo TUN Fake-IP (198.18.0.0/15) 均放行
        val allowedHosts = listOf(
            "cdn.jsdelivr.net",
            "example.com",
            "1.1.1.1",
            "172.32.0.1",
            "198.18.0.1",
            "198.19.255.254",
            "2606:4700:4700::1111",
        )
        for (host in allowedHosts) {
            assertTrue(
                SandboxNetworkPolicy.AllowAllExternal.allowsExternal("https", host),
                "AllowAllExternal must allow public/Fake-IP host: $host",
            )
        }
    }

    @Test
    fun `SandboxWebViewClient 拦截异常必 Fail-Closed 且外链须主帧加用户手势并禁危险协议导航`() {
        val client = SandboxWebViewClient(
            virtualHosts = setOf("plugin-demo.mio.local"),
            networkPolicy = SandboxNetworkPolicy.AllowAllExternal,
        )

        // 反例：interceptRequest 抛异常时必须返回非空空响应（Fail-Closed，绝不返回 null 放行原始网络）
        val failClosedResp = client.evaluateIntercept("https", "cdn.jsdelivr.net") {
            throw IllegalStateException("intercept boom")
        }
        assertNotNull(failClosedResp, "exception in interceptRequest must fail-closed with non-null empty response")

        // 反例：内网/回环/元数据地址（含 NAT64 64:ff9b::/96、本地 NAT64 64:ff9b:1::/48 与 6to4 2002::/16 绕过）返回非空拦截响应
        assertNotNull(client.evaluateIntercept("https", "127.0.0.1") { null })
        assertNotNull(client.evaluateIntercept("http", "169.254.169.254") { null })
        assertNotNull(client.evaluateIntercept("https", "[::1]") { null })
        assertNotNull(client.evaluateIntercept("https", "[64:ff9b::127.0.0.1]") { null })
        assertNotNull(client.evaluateIntercept("http", "[64:ff9b::169.254.169.254]") { null })
        assertNotNull(client.evaluateIntercept("https", "[64:ff9b:1::8.8.8.8]") { null })
        assertNotNull(client.evaluateIntercept("https", "[2002:7f00:1::1]") { null })
        assertNotNull(client.evaluateIntercept("http", "[2002:a9fe:a9fe::1]") { null })

        // 正例：公网 HTTPS（含公网 IPv6 与 NAT64 映射公网 IPv4）返回 null 交给网络栈放行
        assertNull(client.evaluateIntercept("https", "cdn.jsdelivr.net") { null })
        assertNull(client.evaluateIntercept("https", "[2606:4700:4700::1111]") { null })
        assertNull(client.evaluateIntercept("https", "[64:ff9b::8.8.8.8]") { null })

        // 导航门控：虚拟域同源与 about:blank 放行（返回 false）；外链仅主帧+手势才触发 openExternal
        var opened = 0
        assertFalse(
            client.evaluateNavigationOverride("https", "plugin-demo.mio.local", "https://plugin-demo.mio.local/index.html", true, false) {
                opened++
            },
        )
        assertFalse(client.evaluateNavigationOverride("about", null, "about:blank", true, false) { opened++ })

        // 反例：无手势或非主帧 iframe 跳转绝不触发 openExternal
        assertTrue(client.evaluateNavigationOverride("https", "example.com", "https://example.com", isForMainFrame = true, hasGesture = false) { opened++ })
        assertTrue(client.evaluateNavigationOverride("https", "example.com", "https://example.com", isForMainFrame = false, hasGesture = true) { opened++ })
        assertEquals(0, opened)

        // 反例：data:/javascript:/file: 主帧导航一律拦截且不调用 openExternal
        assertTrue(client.evaluateNavigationOverride("data", null, "data:text/html,<script>1</script>", true, true) { opened++ })
        assertTrue(client.evaluateNavigationOverride("javascript", null, "javascript:alert(1)", true, true) { opened++ })
        assertTrue(client.evaluateNavigationOverride("file", null, "file:///etc/passwd", true, true) { opened++ })
        assertEquals(0, opened)

        // 正例：主帧且带用户手势的 https 外链允许调用 openExternal（仍返回 true 禁止沙箱 WebView 自身跳转）
        assertTrue(client.evaluateNavigationOverride("https", "example.com", "https://example.com", isForMainFrame = true, hasGesture = true) { opened++ })
        assertEquals(1, opened)
    }

    @Test
    fun `AllowHttpsHosts 即便白名单显式列出 IMDS 或回环私网也一律阻断，仅放行公网 HTTPS`() {
        val hostileAndLegitHosts = setOf(
            "169.254.169.254",
            "fd00:ec2::254",
            "100.100.100.200",
            "127.0.0.1",
            "localhost",
            "[::1]",
            "10.0.0.1",
            "192.168.1.1",
            "metadata.google.internal",
            "api.example.com",
        )
        val policy = SandboxNetworkPolicy.AllowHttpsHosts(hostileAndLegitHosts)
        val blocked = listOf(
            "169.254.169.254",
            "fd00:ec2::254",
            "100.100.100.200",
            "127.0.0.1",
            "localhost",
            "[::1]",
            "::1",
            "10.0.0.1",
            "192.168.1.1",
            "metadata.google.internal",
        )
        for (h in blocked) {
            assertFalse(policy.allowsExternal("https", h), "AllowHttpsHosts must block SSRF host even when self-listed: $h")
        }
        assertFalse(policy.allowsExternal("http", "api.example.com"), "AllowHttpsHosts must reject cleartext http")
        assertFalse(policy.allowsExternal("https", "other.example.com"), "AllowHttpsHosts must reject unlisted public host")
        assertTrue(policy.allowsExternal("https", "api.example.com"), "AllowHttpsHosts must allow listed public HTTPS host")
        assertTrue(policy.allowsExternal("https", "API.EXAMPLE.COM."), "AllowHttpsHosts must normalize host casing and trailing dot")
    }

    @Test
    fun `主题 CSS 变量严格对齐官方 MCP Apps 标准键并生成注入脚本`() {
        val lightVars = SandboxThemeCss.variables(lightColorScheme())
        val darkVars = SandboxThemeCss.variables(darkColorScheme())
        assertTrue(lightVars.keys.none { it.startsWith("--mio-") }, "不得输出私有 --mio-* 键，须全量落在官方 McpUiStyleVariableKey 白名单内")
        assertTrue(Regex("^#[0-9A-F]{6}$").matches(lightVars.getValue("--color-background-primary")))
        assertTrue(Regex("^#[0-9A-F]{6}$").matches(darkVars.getValue("--color-text-primary")))
        assertTrue(Regex("^#[0-9A-F]{6}$").matches(lightVars.getValue("--color-ring-primary")))
        assertEquals("12px", lightVars["--border-radius-md"])
        assertNotEquals(lightVars["--color-background-primary"], darkVars["--color-background-primary"])
        assertTrue(SandboxThemeCss.styleTag(darkColorScheme(), dark = true).contains("color-scheme:dark"))
        assertTrue(SandboxThemeCss.applyScript(lightColorScheme(), dark = false).contains("setProperty('--color-background-primary'"))

        val sharpVars = SandboxThemeCss.variables(lightColorScheme(), sharpGeometry = true)
        listOf(
            "--border-radius-xs",
            "--border-radius-sm",
            "--border-radius-md",
            "--border-radius-lg",
            "--border-radius-full",
        ).forEach { key ->
            assertEquals("0px", sharpVars[key], "sharpGeometry=true must emit 0px for $key")
        }
        val sharpTag = SandboxThemeCss.styleTag(lightColorScheme(), dark = false, sharpGeometry = true)
        assertTrue(sharpTag.contains("--border-radius-full:0px"))
        assertFalse(sharpTag.contains("9999px"))
        val sharpScript = SandboxThemeCss.applyScript(darkColorScheme(), dark = true, sharpGeometry = true)
        assertTrue(sharpScript.contains("setProperty('--border-radius-md','0px')"))
        assertFalse(sharpScript.contains("12px"))
    }
}
