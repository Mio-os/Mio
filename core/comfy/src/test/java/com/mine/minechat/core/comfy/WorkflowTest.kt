package com.mine.minechat.core.comfy

import kotlinx.serialization.json.*
import org.junit.jupiter.api.Test
import kotlin.test.*

class WorkflowTest {
    @Test fun apiImportKeepsUnknownTypesAndFields() {
        val doc = WorkflowImport.read("""{"x":{"class_type":"ThirdParty","inputs":{"text":"hi"},"extra":123},"2":{"class_type":"SaveImage","inputs":{"images":["x",0]}}}""")
        assertEquals(18, ComfyNodes.catalog.size)
        assertFalse("ThirdParty" in ComfyNodes.catalog)
        assertTrue(doc.positions.getValue("2").x > doc.positions.getValue("x").x)
        assertEquals(JsonPrimitive(123), doc.node("x")["extra"])
        assertTrue(doc.remove("x").inputs("2").isEmpty())
    }

    @Test fun bothCanvasLinkFormatsMatchExecGraph() {
        for (link in listOf("[3,1,0,2,0,\"IMAGE\"]","""{"id":3,"origin_id":1,"origin_slot":0,"target_id":2,"target_slot":0,"type":"IMAGE"}""")) {
            val doc = WorkflowImport.read("""{"nodes":[{"id":1,"type":"LoadImage","pos":[15,25],"widgets_values":["a.png"]},{"id":2,"type":"SaveImage","inputs":[{"name":"images","link":3}],"widgets_values":["test"]}],"links":[$link]}""")
            assertEquals(NodePoint(15f,25f), doc.positions["1"])
            assertEquals(connection("1",0),doc.compile(JsonObject(emptyMap()))["2"]!!.jsonObject["inputs"]!!.jsonObject["images"])
        }
    }

    @Test fun missingCustomSerializerKeepsDraftUntilApiProvided() {
        val doc = WorkflowImport.read("""{"nodes":[{"id":1,"type":"ThirdParty","widgets_values":[12]}],"links":[]}""")
        assertTrue("1" in doc.issues)
        val fixed = WorkflowImport.pair(doc, """{"1":{"class_type":"ThirdParty","inputs":{"strength":12}}}""")
        assertEquals(JsonPrimitive(12),fixed.inputs("1")["strength"])
        val edited = fixed.setInput("1","strength",JsonPrimitive(17))
        assertEquals(edited.exportApi(),WorkflowImport.read(edited.canvasJson().toString()).exportApi())
    }
}
