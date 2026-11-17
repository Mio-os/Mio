package com.mine.minechat.core.browser

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import org.junit.jupiter.api.Assertions.assertEquals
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
                 "disabled":false,"manual":false,"checked":false},
                {"id":2,"kind":"toggle","name":"Subscribe","region":"","visibility":"visible",
                 "disabled":true,"manual":false,"checked":true},
                {"id":3,"kind":"toggle","name":"Select all","region":"","visibility":"visible",
                 "disabled":false,"manual":false,"indeterminate":true},
                {"id":4,"kind":"toggle","name":"Custom switch","region":"","visibility":"visible",
                 "disabled":false,"manual":false},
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
        assertEquals("true", elements[1]["disabled"]?.toString())
        assertEquals("true", elements[2]["indeterminate"]?.toString())
    }
}
