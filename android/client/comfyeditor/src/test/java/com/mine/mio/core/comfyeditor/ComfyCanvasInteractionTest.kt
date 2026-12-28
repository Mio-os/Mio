package com.mine.mio.core.comfyeditor

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import com.mine.mio.core.comfy.*
import kotlinx.serialization.json.*
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class ComfyCanvasInteractionTest {
    private val empty = JsonObject(emptyMap())
    private val graph = ComfyGraphLayout.importDocument("""{
        "1":{"class_type":"WanImageToVideo","inputs":{}},
        "2":{"class_type":"KSampler","inputs":{"positive":["1",0],"negative":["1",1],"latent_image":["1",2]}},
        "3":{"class_type":"SaveImage","inputs":{}},
        "4":{"class_type":"LoadImage","inputs":{"image":"a.png"}}
    }""",empty)
    private val layout = ComfyGraphLayout(graph,empty)
    private val state = ComfyEditorState(graph)
    private val wan = layout.cards.getValue("1")
    private val sampler = layout.cards.getValue("2")

    @Test fun realInputsAndOutputsOwnSeparateAnchors() {
        assertTrue(layout.cards.getValue("3").outputs.isEmpty())
        assertTrue(layout.cards.getValue("4").inputs.isEmpty())
        assertEquals(listOf("positive","negative","latent"),wan.outputs.map { it.name })
        for (p in wan.inputs+wan.outputs) {
            val local=wan.anchor(p)
            assertEquals(if(p.output) wan.width-PortInset else PortInset,local.x)
            assertEquals(p,layout.hit(state.position(wan.id)+local,8f,state::position))
        }
        assertEquals(wan.outputs.size,wan.outputs.map(wan::anchor).distinct().size)
        assertEquals(3,layout.wires.size)
    }

    @Test fun tappingLongFieldNamesTargetsTheirOwnInputRow() {
        val input = wan.inputs.single { it.name=="clip_vision_output" }
        val insideLabel = state.position(wan.id) + wan.anchor(input) + Offset(65f,0f)
        assertEquals(input,layout.hit(insideLabel,20f,state::position))
    }

    @Test fun tappedEndpointsReplaceOnlyTheChosenInputInEitherOrder() {
        val positive = sampler.inputs.single { it.name=="positive" }
        val negative = sampler.inputs.single { it.name=="negative" }
        state.tap(wan.outputs[1]);state.tap(positive)
        assertEquals(connection("1",1),state.doc.inputs("2")["positive"])
        state.tap(negative);state.tap(wan.outputs[0])
        assertEquals(connection("1",0),state.doc.inputs("2")["negative"])
        assertNull(state.armed)
    }

    @Test fun draggingResolvesExactlyTheHoveredSlotUnderPanAndZoom() {
        state.pan=Offset(-140f,28f);state.zoom=1.7f
        val end=sampler.inputs.single { it.name=="positive" }
        val p=state.position("2")+sampler.anchor(end)
        val world=state.world(state.pan+p*state.zoom)
        state.dragPort(wan.outputs[1],world)
        state.finish(layout.hit(state.pointer!!,23f/state.zoom,state::position))
        assertEquals(connection("1",1),state.doc.inputs("2")["positive"])
        assertNull(state.armed);assertNull(state.pointer)
    }

    @Test fun invalidDropAndCancelPreserveExistingEdges() {
        state.dragPort(wan.outputs[1],Offset.Zero)
        state.finish(sampler.inputs.first { it.name=="model" })
        assertTrue(state.error.isNotEmpty());assertEquals(graph,state.doc)
        state.dragPort(wan.outputs[0],Offset.Zero);state.finish(null)
        state.tap(wan.outputs[0]);state.cancelConnection()
        assertNull(state.armed);assertNull(state.pointer);assertEquals(graph,state.doc)
    }

    @Test fun cycleIsRejectedAndOneOutputCanFeedTwoDifferentInputs() {
        val doc=WorkflowImport.read("""{"a":{"class_type":"Pipe","inputs":{}},"b":{"class_type":"Pipe","inputs":{"x":["a",0]}}}""")
        val def=Json.parseToJsonElement("""{"Pipe":{"input":{"required":{"x":["IMAGE"],"y":["IMAGE"]}},"output":["IMAGE"]}}""").jsonObject
        val cards=ComfyGraphLayout(doc,def).cards
        val edit=ComfyEditorState(doc)
        edit.tap(cards.getValue("b").outputs.single());edit.tap(cards.getValue("a").inputs.first())
        assertTrue(edit.error.isNotEmpty());assertEquals(doc.exportApi(),edit.doc.exportApi())
        edit.tap(cards.getValue("a").outputs.single());edit.tap(cards.getValue("b").inputs.last())
        assertEquals(connection("a",0),edit.doc.inputs("b")["x"]);assertEquals(connection("a",0),edit.doc.inputs("b")["y"])
        edit.disconnect("b","x");assertNull(edit.doc.inputs("b")["x"]);assertNotNull(edit.doc.inputs("b")["y"])
    }

    @Test fun instanceAndUnknownNodesPreserveSlotIndicesAndOmitScalarWidgets() {
        val source="""{"a":{"class_type":"Extension","inputs":{"steps":10}},"b":{"class_type":"Unknown","inputs":{"image":["a",2]}}}"""
        val defs=Json.parseToJsonElement("""{"Extension":{"input":{"required":{"steps":["INT",{}],"vae":["VAE"],"factor":["FLOAT",{"forceInput":true}]}},
            "output":["IMAGE","IMAGE","MASK"],"output_name":["first","second","mask"]}}""").jsonObject
        val cards=ComfyGraphLayout(WorkflowImport.read(source),defs).cards
        assertEquals(listOf("vae","factor"),cards.getValue("a").inputs.map { it.name })
        assertEquals(listOf("first","second","mask"),cards.getValue("a").outputs.map { it.name })
        assertEquals("image",cards.getValue("b").inputs.single().name)
        val offline=ComfyGraphLayout(WorkflowImport.read(source),empty)
        assertEquals(2,offline.wires.single().from.slot)
        assertFalse("Extension" in ComfyNodes.catalog)
    }

    @Test fun importedExtensionCanBeReconnectedOfflineAfterItsLastCableIsRemoved() {
        val api = """{"src":{"class_type":"Outside","inputs":{}},"dst":{"class_type":"OutsideSink","inputs":{"pixels":["src",1]}}}"""
        val editor = ComfyEditorState(ComfyGraphLayout.importDocument(api,empty))
        editor.disconnect("dst","pixels")
        val reopened = WorkflowImport.read(editor.doc.canvasJson().toString())
        val layout = ComfyGraphLayout(reopened,empty)
        val source = layout.cards.getValue("src").outputs[1]
        val target = layout.cards.getValue("dst").inputs.single { it.name=="pixels" }
        editor.tap(source); editor.tap(target)
        assertEquals(WorkflowImport.read(api).exportApi(),editor.doc.exportApi())
    }

    @Test fun automaticLayoutLeavesRoomForCardsAndImportedCoordinatesRoundTrip() {
        val sameColumn=layout.cards.values.filter { state.position(it.id).x==0f }.sortedBy { state.position(it.id).y }
        for((a,b) in sameColumn.zipWithNext()) assertTrue(state.position(a.id).y+a.height < state.position(b.id).y)
        val canvas=graph.canvasJson()
        val reopened=ComfyGraphLayout.importDocument(canvas.toString(),empty)
        assertEquals(graph.positions,reopened.positions)
        val before=state.doc.exportApi()
        state.moving="1";state.delta=Offset(43f,-27f)
        state.finishMove()
        assertEquals(before,state.doc.exportApi());assertNotEquals(graph.positions,state.doc.positions)
    }

    @Test fun repeatedAddsLeaveAllCardsReachableAtTheSameViewportCenter() {
        val editor = ComfyEditorState(ComfyWorkflow())
        repeat(5) {
            editor.addNode("KSampler", Offset(180f,220f), ComfyGraphLayout(editor.doc,empty), empty)
        }
        val cards = ComfyGraphLayout(editor.doc,empty).cards.values
        for (a in cards) for (b in cards) if (a.id != b.id) {
            val bounds = androidx.compose.ui.geometry.Rect(editor.position(a.id),Size(a.width,a.height))
            assertFalse(bounds.overlaps(androidx.compose.ui.geometry.Rect(editor.position(b.id),Size(b.width,b.height))))
        }
    }

    @Test fun wideAndLargeFontPortLabelsKeepTheirOwnSpaceAndHitCoordinates() {
        val card = ComfyGraphLayout(graph,empty,2f) { it.length*22f }.cards.getValue("1")
        assertTrue(card.rowHeight >= 60f)
        val inputWidth = card.inputs.maxOf { it.name.length*22f }
        val outputWidth = card.outputs.maxOf { it.name.length*22f }
        assertTrue(card.width >= inputWidth+outputWidth+2*PortInset)
        assertTrue(card.outputs.all { card.anchor(it).y < card.height })
    }

    @Test fun staleInstanceDefinitionsCannotOverrideNewCredentialsOrAddress() {
        val draft=ComfyProfileDraft("同名","https://old.example","old",graph)
        val defs=buildJsonObject { put("Pipe",empty) }
        draft.received(draft.url,draft.secret,defs)
        assertEquals(defs,draft.definitions)
        draft.credential("rotated")
        draft.received("https://old.example","old",defs)
        assertTrue(draft.definitions.isEmpty())
        draft.address("https://new.example")
        draft.received("https://old.example","rotated",defs)
        assertTrue(draft.definitions.isEmpty())
    }

    @Test fun switchingPagesPreservesProfileAndViewportAndClearsTransientWire() {
        val image=ComfyProfileDraft("同名","https://images.example","image-key",graph)
        val video=ComfyProfileDraft("同名","https://videos.example","video-key",null)
        val edit=image.editor
        edit.selected="2";edit.viewport=Size(400f,550f);edit.fit(layout)
        val focus=Offset(160f,210f)
        val before=edit.world(focus)
        edit.transform(focus,Offset.Zero,1.3f)
        assertTrue((before-edit.world(focus)).getDistance()<.001f)
        val savedPan=edit.pan;val savedZoom=edit.zoom
        edit.tap(wan.outputs[0]);image.selectTab(1);image.name="山谷";image.address("http://lan:8188");image.credential("new")
        image.selectTab(0)
        assertNull(edit.armed);assertEquals("2",edit.selected);assertEquals(savedPan,edit.pan);assertEquals(savedZoom,edit.zoom)
        assertEquals(graph,edit.doc);assertEquals("http://lan:8188",image.url);assertEquals("new",image.secret)
        assertEquals("video-key",video.secret);assertEquals("https://videos.example",video.url);assertTrue(video.editor.doc.nodes.isEmpty())
    }

    @Test fun cardWidgetsReflectTypedParametersExposedBadgeAndHitTest() {
        val raw = WorkflowImport.read(
            """{"1":{"class_type":"KSampler","inputs":{"seed":42,"steps":20,"cfg":8.0,"sampler_name":"euler","scheduler":"simple","denoise":1.0}},
                "2":{"class_type":"CLIPTextEncode","inputs":{"text":"a cozy anime room"}}}""",
        ).copy(
            randomSeeds = setOf("1"),
            parameters = listOf(ComfyParameter("prompt", "string", listOf(ComfyField("2", "text")))),
        )
        val built = ComfyGraphLayout(raw, empty)
        val ksampler = built.cards.getValue("1")
        val clip = built.cards.getValue("2")
        assertEquals(listOf("seed", "steps", "cfg", "sampler_name", "scheduler", "denoise"), ksampler.widgets.map { it.name })
        assertTrue(ksampler.widgets.first().isRandomSeed)
        val stepsWidget = ksampler.widgets[1]
        assertEquals(stepsWidget, ksampler.widgetAt(stepsWidget.topOffset + stepsWidget.height / 2f))
        assertTrue(ksampler.widgets.last().topOffset + ksampler.widgets.last().height < ksampler.height)
        val textWidget = clip.widgets.single()
        assertEquals(WidgetKind.MULTILINE, textWidget.kind)
        assertEquals("prompt", textWidget.exposedKey)
    }

    @Test fun remoteInstanceDefinitionsCanBeListedAndAddedToCanvas() {
        val defs = Json.parseToJsonElement(
            """{"CustomUpscaler":{"display_name":"自定义放大","input":{"required":{"image":["IMAGE"],"scale":["FLOAT",{"default":2.0}]}},"output":["IMAGE"]}}""",
        ).jsonObject
        val catalog = ComfyCatalogMeta.catalogItems(defs)
        val custom = catalog.single { it.type == "CustomUpscaler" }
        assertEquals(ComfyNodeCategory.INSTANCE, custom.category)
        assertEquals("自定义放大", custom.title)

        val editor = ComfyEditorState(ComfyWorkflow())
        editor.addNode("CustomUpscaler", Offset(120f, 160f), ComfyGraphLayout(editor.doc, defs), defs)
        val addedId = editor.doc.nodes.keys.single()
        assertEquals("CustomUpscaler", editor.doc.type(addedId))
        assertEquals(JsonPrimitive(2.0), editor.doc.inputs(addedId)["scale"])
    }
}
