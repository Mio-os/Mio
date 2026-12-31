package com.mine.mio.core.comfy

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

    @Test fun malformedCanvasJsonThrowsReadableIllegalArgumentInsteadOfNpe() {
        assertFailsWith<IllegalArgumentException> { WorkflowImport.read("""[1,2,3]""") }
        assertFailsWith<IllegalArgumentException> { WorkflowImport.read("""{"nodes":[{"type":"SaveImage"}],"links":[]}""") }
        assertFailsWith<IllegalArgumentException> { WorkflowImport.read("""{"nodes":[{"id":1}],"links":[]}""") }
        assertFailsWith<IllegalArgumentException> { WorkflowImport.read("""{"nodes":[{"id":1,"type":"SaveImage"}],"links":[[1,2]]}""") }
        assertFailsWith<IllegalArgumentException> { WorkflowImport.read("""{"nodes":[{"id":1,"type":"SaveImage"}],"links":[{"id":1}]}""") }

        // LiteGraph deleted-link null holes and malformed pos/unnamed input slots must not crash import or export.
        val tolerant = WorkflowImport.read(
            """{"nodes":[{"id":1,"type":"LoadImage","pos":{"0":{},"1":"bad"},"widgets_values":["a.png"]},{"id":2,"type":"SaveImage","inputs":[{"link":3},{"name":"images","link":3}]}],"links":[null,[3,1,0,2,0,"IMAGE"]]}""",
        )
        assertEquals(NodePoint(0f, 0f), tolerant.positions["1"])
        assertEquals(connection("1", 0), tolerant.inputs("2")["images"])
        assertNotNull(tolerant.canvasJson())
    }

    @Test fun cyclicOrDeepSubgraphThrowsIllegalArgumentInsteadOfStackOverflow() {
        val selfCycle = """{"nodes":[{"id":1,"type":"sg1","inputs":[],"outputs":[]}],"links":[],"definitions":{"subgraphs":[{"id":"sg1","inputNode":{"id":-10},"outputNode":{"id":-20},"inputs":[],"nodes":[{"id":10,"type":"sg1","inputs":[],"outputs":[{"name":"OUT","type":"CLIP","links":[1]}]}],"links":[{"id":1,"origin_id":10,"origin_slot":0,"target_id":-20,"target_slot":0}]}]}}"""
        val err = assertFailsWith<IllegalArgumentException> {
            WorkflowImport.read(selfCycle).exportApi()
        }
        assertTrue(err.message.orEmpty().contains("循环引用"))
    }
}
