package com.mine.minechat.core.comfy

import kotlinx.serialization.json.*
import kotlin.test.*
import org.junit.jupiter.api.Test

class OfficialWorkflowTest {
    // Canvas JSON uses JS numbers; API history can preserve Python float spelling (6.0).
    private fun canonical(value: JsonElement): JsonElement = when (value) {
        is JsonObject -> JsonObject(value.mapValues { canonical(it.value) })
        is JsonArray -> JsonArray(value.map(::canonical))
        is JsonPrimitive -> if (value.isString) value else value.content.toBigDecimalOrNull()
            ?.let { JsonPrimitive(it.stripTrailingZeros()) } ?: value
    }

    private fun comparePublishedExample(name: String) {
        fun resource(tag: String) = javaClass.getResource("/official/$name-$tag.json")!!.readText()
        val doc = WorkflowImport.read(resource("workflow"))
        val actual = doc.exportApi()
        val expected = Json.parseToJsonElement(resource("prompt")).jsonObject
        assertEquals(expected.keys,actual.keys)
        for ((id,entry) in expected) {
            val official = entry.jsonObject
            val local = actual.getValue(id).jsonObject
            assertEquals(official["class_type"],local["class_type"])
            val inputs = official.getValue("inputs").jsonObject
            val comparable = if (doc.type(id) == "LoadImage") inputs - "upload" - "choose file to upload" else inputs
            assertEquals(canonical(JsonObject(comparable)),canonical(local.getValue("inputs")),"$name/$id")
        }
        val again = WorkflowImport.read(doc.canvasJson().toString())
        assertEquals(actual,again.exportApi())
    }
    @Test fun defaultFrontendCanvasMatchesServerTextToImageExampleConnections() {
        // These are independent upstream examples. Their prompts and sampler defaults are user-editable.
        val canvas = WorkflowImport.read(javaClass.getResource("/official/t2i-workflow.json")!!.readText())
        val example = WorkflowImport.read(javaClass.getResource("/official/t2i-prompt.json")!!.readText())
        assertEquals(example.nodes.keys,canvas.compile(JsonObject(emptyMap())).keys)
        for (id in example.nodes.keys) {
            assertEquals(example.type(id),canvas.type(id))
            assertEquals(example.inputs(id).filterValues { it.linkSource()!=null },canvas.inputs(id).filterValues { it.linkSource()!=null })
        }
    }
    @Test fun officialRedraw() = comparePublishedExample("i2i")
    @Test fun officialWanText() = comparePublishedExample("t2v")
    @Test fun officialWanFrame() = comparePublishedExample("i2v")
    @Test fun customWidgetPairsAndSubgraphBindings() {
        val graph = """{"nodes":[{"id":1,"type":"group","properties":{"proxyWidgets":[["-1","text"]]},"widgets_values":["hello"]},{"id":2,"type":"SaveImage","inputs":[{"name":"images","link":1}]}],"links":[[1,1,0,2,0,"IMAGE"]],"definitions":{"subgraphs":[{"id":"group","inputs":[{"name":"text"}],"inputNode":{"id":-10},"outputNode":{"id":-20},"nodes":[{"id":3,"type":"Custom","inputs":[{"name":"text","link":2}]}],"links":[{"id":2,"origin_id":-10,"origin_slot":0,"target_id":3,"target_slot":0},{"id":3,"origin_id":3,"origin_slot":0,"target_id":-20,"target_slot":0}]}]}}"""
        val api = WorkflowImport.read(graph).exportApi()
        assertEquals(setOf("1:3","2"),api.keys)
        assertEquals(JsonPrimitive("hello"),api["1:3"]!!.jsonObject["inputs"]!!.jsonObject["text"])
    }
}
