package com.mine.mio.core.browser

import kotlinx.coroutines.async
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * BUG-0017 全链路防回归单测：
 * 1. Part A：WebView <121 兼容桥降级选择、token/recvSlot 轮换、bfcache 过期消息拒收、http(s) 严格源校验与 close 清理；
 * 2. Part B：Chromium 77 / ES2019 静态兼容性门禁（正例扫真 3 份 JS 资源 + 反例喂入 `?.`/`??`/`.replaceChildren(`/CSS `inset:0`/未定义 `region()` 必红灯）；
 * 3. Part C：非桥工具（readPageContent/captureScreenshot/pressKey/touch/evalJs/waitFor(url_contains)）`needsBridge=false` 解耦 + `bridge==null` 原子回滚零泄漏标签页。
 */
class BrowserCompatBridgeAndScriptTest {

    // ── Part A: Compat Bridge Mode, Token Rotation, Origin & Bfcache Guard ───

    @Test
    fun `bridge selector chooses isolated when supported, falls back on throw, and uses compat on WebView 77`() {
        var isolatedCalls = 0
        var compatCalls = 0

        val isolatedMode = BrowserSessionCoordinator.selectAndInstallBridge(
            isolatedSupported = true,
            installIsolated = { isolatedCalls++ },
            installCompat = { compatCalls++ },
        )
        assertEquals(BrowserBridge.Mode.ISOLATED_WORLD, isolatedMode)
        assertEquals(1, isolatedCalls)
        assertEquals(0, compatCalls)

        val fallbackMode = BrowserSessionCoordinator.selectAndInstallBridge(
            isolatedSupported = true,
            installIsolated = { throw UnsupportedOperationException("OEM WebView isolated world broken") },
            installCompat = { compatCalls++ },
        )
        assertEquals(BrowserBridge.Mode.COMPAT_MAIN_WORLD, fallbackMode)
        assertEquals(1, compatCalls)

        val legacyMode = BrowserSessionCoordinator.selectAndInstallBridge(
            isolatedSupported = false,
            installIsolated = { error("must not invoke isolated world on WebView 77") },
            installCompat = { compatCalls++ },
        )
        assertEquals(BrowserBridge.Mode.COMPAT_MAIN_WORLD, legacyMode)
        assertEquals(2, compatCalls)
    }

    @Test
    fun `extractHttpOrigin accepts http and https origins and rejects non-http or userinfo URLs`() {
        assertEquals("https://example.com", BrowserBridge.extractHttpOrigin("https://example.com/path?q=hello world"))
        assertEquals("http://127.0.0.1:8080", BrowserBridge.extractHttpOrigin("http://127.0.0.1:8080/a/b"))
        assertEquals("http://[::1]:9000", BrowserBridge.extractHttpOrigin("http://[::1]:9000/test"))

        for (bad in listOf(
            null,
            "",
            "   ",
            "about:blank",
            "ABOUT:BLANK",
            "file:///data/local/tmp/a.html",
            "javascript:alert(1)",
            "data:text/html,<h1>x</h1>",
            "content://com.mine.mio/file",
            "https://user:pass@example.com/",
            "http://",
        )) {
            assertNull(BrowserBridge.extractHttpOrigin(bad), "expected null origin for: $bad")
        }
    }

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    @Test
    fun `compat bridge rotates token and slot per navigation, blocks stale bfcache replay, and cleans up on close`() = runTest {
        val snapshots = mutableListOf<BrowserSnapshot>()
        val picked = mutableListOf<Pair<String, Int>>()
        val evaluatedScripts = mutableListOf<String>()
        var liveUrl: String? = "https://example.test/page1"

        val bridge = BrowserBridge(
            onSnapshot = { snapshots += it },
            onPicked = { doc, id -> picked += doc to id },
            canDispatchFrameAction = { true },
        )
        bridge.installCompatForTest(
            currentUrl = { liveUrl },
            evaluate = { evaluatedScripts += it },
        )
        assertEquals(BrowserBridge.Mode.COMPAT_MAIN_WORLD, bridge.mode)
        val token1 = bridge.compatToken
        val marker1 = bridge.compatInstallMarker
        val slot1 = bridge.compatRecvSlot
        assertTrue(token1.startsWith("t_"))
        assertTrue(marker1.startsWith("m_"))
        assertNotEquals(token1, marker1)
        assertTrue(slot1.startsWith("__mioCompatRecv_"))

        // 反例：非 http/https 地址绝不注入脚本
        assertFalse(bridge.injectCompatIfNeeded("about:blank"))
        assertFalse(bridge.injectCompatIfNeeded("file:///etc/passwd"))
        assertFalse(bridge.injectCompatIfNeeded("javascript:alert(1)"))
        assertTrue(evaluatedScripts.isEmpty())

        // 正例：合法 https 页注入兼容脚本；严格禁止把密钥 compatToken 写入 globalThis.__mioCompatInstalled，
        // 必须改为独立非敏感 marker 并经 Object.defineProperty(enumerable:false, configurable:false) 锁定槽位。
        assertTrue(bridge.injectCompatIfNeeded("https://example.test/page1"))
        assertEquals(1, evaluatedScripts.size)
        val injected = evaluatedScripts.single()
        assertFalse(injected.contains("globalThis.__mioCompatInstalled = token"), "secret compatToken must never be exposed on globalThis.__mioCompatInstalled")
        assertFalse(injected.contains("globalThis.__mioCompatInstalled === token"), "secret compatToken must never be compared against globalThis.__mioCompatInstalled")
        assertFalse(injected.contains("globalThis.__mioCompatInstalled !== token"), "secret compatToken must never be compared against globalThis.__mioCompatInstalled")
        assertTrue(injected.contains("globalThis.__mioCompatInstalled === marker"))
        assertTrue(injected.contains("Object.defineProperty(globalThis, '__mioCompatInstalled'"))
        assertTrue(injected.contains("Object.defineProperty(globalThis, recvSlot"))
        assertFalse(injected.contains("configurable: true"), "recvSlot must also be non-configurable so untrusted pages cannot delete and hijack it")
        assertFalse(injected.contains("globalThis[recvSlot] = recvFn"), "recvSlot defineProperty failure must fail closed without unprotected assignment fallback")
        assertTrue(injected.contains("enumerable: false"))
        assertTrue(injected.contains("configurable: false"))
        assertTrue(injected.contains("finally"))
        assertTrue(injected.contains("delete globalThis.mineBrowser"))
        assertTrue(injected.contains("delete globalThis.mineBrowserContent"))
        assertTrue(findEs2019WebView77Violations(injected).isEmpty(), "compat wrapper itself must be ES2019 compatible")

        // 反例：错误 token 或非 http(s) 页面 URL 绝不接收消息
        val snapMsg1 = """{"channelId":"ch-1","event":"snapshot","documentId":"doc-1","url":"https://example.test/page1","title":"Page 1","revision":1,"elements":[]}"""
        assertFalse(bridge.receiveCompatOnMainThread("wrong-token", snapMsg1, "https://example.test/page1"))
        assertFalse(bridge.receiveCompatOnMainThread(token1, snapMsg1, "about:blank"))
        assertFalse(bridge.receiveCompatOnMainThread(token1, snapMsg1, "file:///x"))
        assertTrue(snapshots.isEmpty())

        // 正例：当前 token + https 源接收 snapshot、picked 及双向 request/reply
        assertTrue(bridge.receiveCompatOnMainThread(token1, snapMsg1, "https://example.test/page1"))
        assertEquals(1, snapshots.size)
        assertEquals("doc-1", snapshots.single().documentId)

        val pickedMsg = """{"channelId":"ch-1","event":"picked","documentId":"doc-1","id":7}"""
        assertTrue(bridge.receiveCompatOnMainThread(token1, pickedMsg, "https://example.test/page1"))
        assertEquals(listOf("doc-1" to 7), picked)

        val deferred = async { bridge.request(buildJsonObject { put("op", "observe") }) }
        runCurrent()
        assertEquals(2, evaluatedScripts.size)
        assertTrue(evaluatedScripts.last().contains(slot1))
        assertTrue(evaluatedScripts.last().contains(token1))
        val replyMsg = """{"channelId":"ch-1","event":"reply","documentId":"doc-1","request":1,"result":{"text":"hello"}}"""
        assertTrue(bridge.receiveCompatOnMainThread(token1, replyMsg, "https://example.test/page1"))
        assertEquals("hello", deferred.await()?.string("text"))

        // 导航重置后：token、marker 与 recvSlot 必轮换，旧页面/bfcache 过期 token 消息必拒收
        bridge.onNavigationRequested()
        val token2 = bridge.compatToken
        val marker2 = bridge.compatInstallMarker
        val slot2 = bridge.compatRecvSlot
        assertNotEquals(token1, token2)
        assertNotEquals(marker1, marker2)
        assertNotEquals(token2, marker2)
        assertNotEquals(slot1, slot2)
        assertFalse(bridge.receiveCompatOnMainThread(token1, snapMsg1, "https://example.test/page1"))
        assertEquals(1, snapshots.size)

        // close() 清理接收槽位与标志，后续消息与注入全部拒绝
        bridge.close()
        assertTrue(evaluatedScripts.last().contains("delete globalThis"))
        assertTrue(evaluatedScripts.last().contains("__mioCompatInstalled"))
        assertFalse(bridge.injectCompatIfNeeded("https://example.test/page2"))
        assertFalse(bridge.receiveCompatOnMainThread(token2, snapMsg1, "https://example.test/page2"))
    }

    // ── Part B: Chromium 77 / ES2019 Static Compatibility Gate ───────────────

    @Test
    fun `real browser JS assets pass Chromium 77 ES2019 compatibility gate and counterexamples fail loudly`() {
        // 正例：真实 3 份脚本资源与合并包零违规
        for (resource in listOf("browser/browser-frames.js", "browser/browser-content.js", "browser/browser-use.js")) {
            val stream = BrowserScriptBundle::class.java.classLoader?.getResourceAsStream(resource)
            assertNotNull(stream, "missing JS asset: $resource")
            val source = stream!!.bufferedReader(Charsets.UTF_8).use { it.readText() }
            val violations = findEs2019WebView77Violations(source)
            assertTrue(
                violations.isEmpty(),
                "Chromium 77 / ES2019 compatibility violations in $resource:\n${violations.joinToString("\n")}",
            )
        }
        val coreViolations = findEs2019WebView77Violations(BrowserScriptBundle.loadCoreScript())
        assertTrue(coreViolations.isEmpty(), "core bundle violations: $coreViolations")

        // 反例：喂入各类 post-Chrome-77 语法/API/CSS 与未定义 region() 必须全部红灯拦截
        val counterexamples = listOf(
            "optional_chaining_prop" to "const x = foo?.bar;",
            "optional_chaining_index" to "const y = arr?.[0];",
            "optional_chaining_call" to "fn?.(1);",
            "nullish_coalescing" to "const z = a ?? 0;",
            "replace_children" to "highlight.replaceChildren(fragment);",
            "css_inset_compact" to "el.style.cssText = 'position:fixed;inset:0;z-index:1';",
            "css_inset_spaced" to "el.style.cssText = 'position:fixed; inset: 0; pointer-events:none';",
            "undefined_region_call" to "const ok = region(node).toLowerCase().includes('nav');",
        )
        for ((name, snippet) in counterexamples) {
            val hits = findEs2019WebView77Violations(snippet)
            assertTrue(hits.isNotEmpty(), "gate MUST reject counterexample '$name': $snippet")
        }
    }

    // ── Part C: Non-Bridge Decoupling & Atomic Tab Rollback ──────────────────

    @Test
    fun `unavailable decouples non-bridge tools while preserving manual_only for bridge-dependent tools`() {
        // bridge == null 时，needsBridge = false（readPageContent / captureScreenshot / pressKey / touch / evalJs / waitFor(url_contains)）应放行
        assertNull(
            evaluateUnavailableStatus(
                foreground = true,
                hasView = true,
                hasBridge = false,
                manual = false,
                picking = false,
                loadFailure = null,
                hasSnapshot = false,
                action = false,
                needsSnapshot = false,
                needsBridge = false,
            ),
        )
        assertNull(
            evaluateUnavailableStatus(
                foreground = true,
                hasView = true,
                hasBridge = false,
                manual = false,
                picking = false,
                loadFailure = null,
                hasSnapshot = false,
                action = true,
                needsSnapshot = false,
                needsBridge = false,
            ),
        )
        // 反例：needsBridge = true（observe / act / navigate / waitFor(text_appear)）在 bridge == null 时仍返回 manual_only
        assertEquals(
            "manual_only",
            evaluateUnavailableStatus(
                foreground = true,
                hasView = true,
                hasBridge = false,
                manual = false,
                picking = false,
                loadFailure = null,
                hasSnapshot = false,
                action = false,
                needsSnapshot = false,
                needsBridge = true,
            )?.status,
        )
        // 反例：即便 needsBridge = false，人工接管态对 action = true 依然返回 manual_control，不在前台返回 needs_foreground
        assertEquals(
            "manual_control",
            evaluateUnavailableStatus(
                foreground = true,
                hasView = true,
                hasBridge = false,
                manual = true,
                picking = false,
                loadFailure = null,
                hasSnapshot = false,
                action = true,
                needsSnapshot = false,
                needsBridge = false,
            )?.status,
        )
        assertEquals(
            "needs_foreground",
            evaluateUnavailableStatus(
                foreground = false,
                hasView = true,
                hasBridge = false,
                manual = false,
                picking = false,
                loadFailure = null,
                hasSnapshot = false,
                action = false,
                needsSnapshot = false,
                needsBridge = false,
            )?.status,
        )
    }

    @Test
    fun `failIfBridgeMissing atomically rolls back newly created tab without leaking tabs`() {
        val session = BrowserSession()

        // 场景 1：仅新建 1 个无桥标签页 -> 回滚后标签池彻底清零、state 置空、返回 manual_only
        val tab1 = BrowserTabRuntime(id = "tab-1", view = null, bridge = null, url = "https://a.test")
        session.core.tabs += tab1
        session.core.activeTabId = tab1.id
        session.core.publishState()
        assertEquals(1, session.core.tabs.size)

        val err1 = session.failIfBridgeMissing(tab1, "https://a.test", createdNewTab = true)
        assertEquals("manual_only", err1?.status)
        assertEquals("https://a.test", err1?.url)
        assertTrue(session.core.tabs.isEmpty(), "newly created tab must be rolled back on missing bridge")
        assertNull(session.state.value)

        // 场景 2：已有 tab-1，新建 tab-2 无桥 -> 回滚 tab-2 后保留 tab-1 并恢复活跃态
        val kept = BrowserTabRuntime(id = "tab-1", view = null, bridge = null, url = "https://existing.test")
        val newlyCreated = BrowserTabRuntime(id = "tab-2", view = null, bridge = null, url = "https://new.test")
        session.core.tabs += kept
        session.core.tabs += newlyCreated
        session.core.activeTabId = newlyCreated.id
        session.core.publishState()

        val err2 = session.failIfBridgeMissing(newlyCreated, "https://new.test", createdNewTab = true)
        assertEquals("manual_only", err2?.status)
        assertEquals(1, session.core.tabs.size)
        assertEquals("tab-1", session.core.activeTabId)

        // 场景 3：复用既有标签（createdNewTab = false）遇无桥 -> 绝不误关既有标签，但仍返回 manual_only
        val err3 = session.failIfBridgeMissing(kept, "https://other.test", createdNewTab = false)
        assertEquals("manual_only", err3?.status)
        assertEquals(1, session.core.tabs.size)

        // 正例：桥正常存在时返回 null（允许继续 loadUrl）
        val healthyBridge = BrowserBridge(onSnapshot = {}, onPicked = { _, _ -> }, canDispatchFrameAction = { true })
        val healthyTab = BrowserTabRuntime(id = "tab-3", view = null, bridge = healthyBridge, url = "https://ok.test")
        session.core.tabs += healthyTab
        assertNull(session.failIfBridgeMissing(healthyTab, "https://ok.test", createdNewTab = true))
        assertEquals(2, session.core.tabs.size)
    }

    private companion object {
        val OPTIONAL_CHAINING_RE = Regex("""(?<![?])\?\.(?=[A-Za-z_$\[(])""")
        val NULLISH_COALESCING_RE = Regex("""\?\?""")
        val REPLACE_CHILDREN_RE = Regex("""\.replaceChildren\s*\(""")
        val CSS_INSET_ZERO_RE = Regex("""\binset\s*:\s*0\b""")
        val UNDEFINED_REGION_CALL_RE = Regex("""(?<![.\w$])region\s*\(""")
        val DEFINED_REGION_FN_RE = Regex("""\bfunction\s+region\s*\(""")

        fun findEs2019WebView77Violations(script: String): List<String> {
            val violations = mutableListOf<String>()
            val hasRegionDef = DEFINED_REGION_FN_RE.containsMatchIn(script)
            script.lines().forEachIndexed { idx, line ->
                val trimmed = line.trimStart()
                if (trimmed.startsWith("//")) return@forEachIndexed
                val ln = idx + 1
                if (OPTIONAL_CHAINING_RE.containsMatchIn(line)) violations += "L$ln: optional chaining (?.)"
                if (NULLISH_COALESCING_RE.containsMatchIn(line)) violations += "L$ln: nullish coalescing (??)"
                if (REPLACE_CHILDREN_RE.containsMatchIn(line)) violations += "L$ln: .replaceChildren("
                if (CSS_INSET_ZERO_RE.containsMatchIn(line)) violations += "L$ln: CSS inset: 0"
                if (!hasRegionDef && UNDEFINED_REGION_CALL_RE.containsMatchIn(line)) {
                    violations += "L$ln: undefined region() call"
                }
            }
            return violations
        }
    }
}
