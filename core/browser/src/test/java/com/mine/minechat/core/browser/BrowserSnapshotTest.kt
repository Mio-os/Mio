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
}
