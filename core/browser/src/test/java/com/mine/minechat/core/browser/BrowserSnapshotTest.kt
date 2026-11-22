package com.mine.minechat.core.browser

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class BrowserSnapshotTest {
    private val page = BrowserSnapshot(
        "doc-a", "https://example.com", "Form", listOf(
            BrowserElement(1, "button", "Save", "Address", "covered", disabled = false, manual = false),
            BrowserElement(2, "button", "Save", "Profile", "visible", disabled = true, manual = false),
            BrowserElement(3, "input", "Street", "Address", "offscreen", disabled = false, manual = false),
        ), 0,
    )

    @Test
    fun `visible matches precede covered controls and disabled state is retained`() {
        val matches = page.filtered("SaVE", "button").toList()
        assertEquals(listOf(2, 1), matches.map { it.id })
        assertEquals(true, matches.first().disabled)
    }

    @Test
    fun `only loaded scope includes offscreen controls`() {
        assertEquals(emptyList<BrowserElement>(), page.filtered(kind = "input").toList())
        assertEquals(3, page.filtered(kind = "input", region = "address", loaded = true).single().id)
    }

    @Test
    fun `scroll measurements accompany both successful and unmet text conditions only on their source document`() {
        val measurement = buildJsonObject {
            put("delta_y", 12.5)
            put("at_bottom", true)
        }
        val receipt = buildJsonObject {
            put("scrollDocument", page.documentId)
            put("scroll_result", measurement)
        }
        for (status in listOf("dispatched", "page_changed", "expected_text_observed", "result_unconfirmed")) {
            val result = BrowserResult(status, page).withScrollMeasurement(page, receipt)
            val payload = Json.parseToJsonElement(result.toToolResult(null).text).jsonObject
            assertEquals(status, payload.string("status"))
            assertEquals(measurement, payload["scroll_result"])
        }
        val next = page.copy(documentId = "doc-b")
        assertNull(BrowserResult("navigation_observed", next).withScrollMeasurement(page, receipt).scroll)
        assertNull(BrowserResult("dispatched", next).withScrollMeasurement(next, receipt).scroll)
    }

    @Test
    fun `observing during navigation or reindex never combines the previous body with the new controls`() {
        val panel = BrowserPanelState("session", null, page.url, snapshot = page)
        val reply = buildJsonObject { put("json_body", "old data") }
        assertEquals(reply, panel.observationResult(page.documentId, reply).content)
        for (state in listOf(panel.copy(snapshot = null), panel.copy(snapshot = page.copy(documentId = "doc-b")))) {
            val result = state.observationResult(page.documentId, reply)
            assertEquals("page_loading", result.status)
            assertNull(result.content)
        }
    }

    @Test
    fun `frame origin can disambiguate controls with matching names and frame titles`() {
        val snapshot = page.copy(elements = listOf(
            page.elements[0].copy(region = "iframe Account", frameOrigin = "https://original.test"),
            page.elements[1].copy(region = "iframe Account", frameOrigin = "https://supplier.test"),
        ))
        val result = BrowserResult("ready", snapshot).toToolResult(buildJsonObject { put("region", "supplier.test") })
        val item = Json.parseToJsonElement(result.text).jsonObject.getValue("elements").jsonArray.single().jsonObject
        assertEquals("https://supplier.test", item.string("frame_origin"))
        assertEquals("doc-a:2", item.string("target"))
    }

    @Test
    fun `observe content cursors use separate offsets from controls`() {
        val parameters = Json.parseToJsonElement(
            """{"offset":99,"table_index":1,"row_offset":12,"column_offset":24,"cell_offset":239,"json_offset":3599}""",
        ).jsonObject
        val command = observeContentCommand(parameters)
        assertEquals("observe", command.string("op"))
        assertEquals(parameters.keys - "offset", command.getValue("content").jsonObject.keys)
        assertEquals("3599", command.getValue("content").jsonObject.string("json_offset"))
        assertEquals("239", command.getValue("content").jsonObject.string("cell_offset"))
        assertTrue(observeContentCommand(buildJsonObject {}).getValue("content").jsonObject.isEmpty())
    }

    @Test
    fun `observe returns structured table and raw JSON without exposing bridge metadata`() {
        val fields = Json.parseToJsonElement(
            """{"table_count":2,"table":{"index":0,"rows":[{"cells":[{"text":"价格","header":true}]}]},
               "json_body":{"text":"123456789012345678901234","offset":0,"length":24},"waitTextPresent":true}""",
        ).jsonObject
        val result = BrowserResult("ready", page, text = "库存", content = fields).toToolResult(null)
        val payload = Json.parseToJsonElement(result.text).jsonObject
        for (key in listOf("table_count", "table", "json_body")) assertEquals(fields[key], payload[key])
        assertEquals("库存", payload.string("page_text"))
        assertNull(payload["waitTextPresent"])
        assertEquals(2, payload.getValue("elements").jsonArray.size)
    }

    @Test
    fun `same number in a new document produces a different reference`() {
        assertEquals("doc-a:2", page.reference(2))
        assertEquals("doc-b:2", page.copy(documentId = "doc-b").reference(2))
    }

    @Test
    fun `toggle query preserves checked false and distinguishes mixed or unavailable state`() {
        val snapshot = Json.decodeFromString<BrowserSnapshot>(
            """
            {
              "documentId":"doc-a","url":"https://example.com","title":"Form","revision":0,
              "elements":[
                {"id":1,"kind":"toggle","name":"Read only","region":"","visibility":"visible",
                 "disabled":false,"manual":false,"checked":false,"toggleType":"checkbox"},
                {"id":2,"kind":"toggle","name":"Subscribe","region":"","visibility":"visible",
                 "disabled":true,"manual":false,"checked":true,"toggleType":"radio"},
                {"id":3,"kind":"toggle","name":"Select all","region":"","visibility":"visible",
                 "disabled":false,"manual":false,"indeterminate":true,"toggleType":"checkbox"},
                {"id":4,"kind":"toggle","name":"Custom switch","region":"","visibility":"visible",
                 "disabled":false,"manual":false,"toggleType":"switch"},
                {"id":5,"kind":"button","name":"Search","region":"","visibility":"visible",
                 "disabled":false,"manual":false}
              ]
            }
            """.trimIndent(),
        )
        val result = BrowserResult("ready", snapshot).toToolResult(buildJsonObject { put("kind", "toggle") })
        val elements = Json.parseToJsonElement(result.text).jsonObject.getValue("elements").jsonArray.map { it.jsonObject }
        assertEquals(4, elements.size)
        assertEquals(listOf("false", "true", null, null), elements.map { it["checked"]?.toString() })
        assertEquals(listOf("checkbox", "radio", "checkbox", "switch"), elements.map { it.string("toggle_type") })
        assertEquals("true", elements[1]["disabled"]?.toString())
        assertEquals("true", elements[2]["indeterminate"]?.toString())
        assertEquals(listOf(1, 3), snapshot.filtered(kind = "checkbox").map { it.id }.toList())
        assertEquals(listOf(2), snapshot.filtered(kind = "radio").map { it.id }.toList())
        assertEquals(listOf(4), snapshot.filtered(kind = "switch").map { it.id }.toList())
    }

    @Test
    fun `fill confirmation reports verification without posting a form value as page text`() {
        val ack = Json.parseToJsonElement("""{"status":"dispatched","form":{"verified":true}}""").jsonObject
        val verification = checkNotNull(ack.formVerification())
        val result = BrowserResult(verification.status, page, form = verification).toToolResult(null)
        val payload = Json.parseToJsonElement(result.text).jsonObject
        val form = payload.getValue("form_result").jsonObject
        assertFalse(result.isError)
        assertEquals("form_value_confirmed", payload.string("status"))
        assertEquals(true, form.boolean("verified"))
        assertNull(form["selected_value"])
        assertNull(payload["page_text"])
    }

    @Test
    fun `select reports the actual option even when the page changed the selection`() {
        val ack = Json.parseToJsonElement(
            """{"status":"dispatched","form":{"verified":false,"selectedValue":"","selectedLabel":"Choose"}}""",
        ).jsonObject
        val verification = checkNotNull(ack.formVerification())
        val result = BrowserResult(verification.status, form = verification).toToolResult(null)
        val payload = Json.parseToJsonElement(result.text).jsonObject
        val form = payload.getValue("form_result").jsonObject
        assertEquals("result_unconfirmed", payload.string("status"))
        assertEquals(false, form.boolean("verified"))
        assertEquals("", form.string("selected_value"))
        assertEquals("Choose", form.string("selected_label"))
    }

    @Test
    fun `zero and multiple option matches remain distinct errors in the tool reply`() {
        for (status in listOf("option_not_found", "option_not_unique")) {
            val result = BrowserResult(status).toToolResult(null)
            assertTrue(result.isError)
            assertEquals(status, Json.parseToJsonElement(result.text).jsonObject.string("status"))
        }
    }

    @Test
    fun `pause gate pauses idle minimized view and resumes during agent tools loading or restore`() {
        val events = mutableListOf<String>()
        val gate = BrowserPauseGate<String>({ events += "pause:$it" }, { events += "resume:$it" })
        gate.setForeground(true)
        gate.attach("wv")
        assertFalse(gate.isPaused)

        // 最小化且非加载、无工具运行 → 暂停 WebView 渲染
        gate.setPanelVisible(false)
        assertTrue(gate.isPaused)
        assertEquals(listOf("pause:wv"), events)

        // Agent 发起工具调用 → 自动恢复；工具结束后仍最小化 → 重新暂停
        gate.beginTool()
        assertFalse(gate.isPaused)
        gate.endTool()
        assertTrue(gate.isPaused)

        // 加载期间不暂停，加载完重新暂停
        gate.setLoading(true)
        assertFalse(gate.isPaused)
        gate.setLoading(false)
        assertTrue(gate.isPaused)

        // 用户展开浮窗 → 立即恢复；App 切后台 → 暂停
        gate.setPanelVisible(true)
        assertFalse(gate.isPaused)
        gate.setForeground(false)
        assertTrue(gate.isPaused)
        assertEquals(
            listOf("pause:wv", "resume:wv", "pause:wv", "resume:wv", "pause:wv", "resume:wv", "pause:wv"),
            events,
        )
    }
}
