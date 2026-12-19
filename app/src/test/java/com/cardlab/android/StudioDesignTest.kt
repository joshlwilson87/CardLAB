package com.cardlab.android
import org.junit.Assert.*
import org.junit.Test
import org.json.JSONObject
class StudioDesignTest {
    @Test fun existingBleedAndCanvaLinksArePreserved(){
        val original = StudioTemplates.create("Existing", null).copy(dimensions = CardDimensions(bleed = 1.0)).linkCanva(false, "front", "url")
        val restored = StudioDesign.read(original.json())
        assertEquals(original, restored)
        assertEquals(1.0, restored.dimensions.bleed, 0.00001)
        assertEquals(54.4, restored.dimensions.printWidth, 0.00001)
    }
    @Test fun roundTrip(){
        val original=StudioTemplates.create("Stories","https://example.com/art.png","playlist",4)
            .copy(dimensions=CardDimensions(53.0,85.0),gradientEnd=0xff123456.toInt(),gradientAngle=135f,
                backLayers=listOf(StudioLayer(kind=StudioLayerKind.TEXT,text="Rear")),canvaDesignId="design",canvaEditUrl="https://www.canva.com/design/design/edit")
        assertEquals(original,StudioDesign.read(JSONObject(original.json().toString())))
    }
    @Test fun playlistAutofillSourceSurvivesArtworkReplacementAndLegacyProjectsLoad() {
        val source = StudioTemplates.create("Playlist", "https://example.com/cover.jpg", "playlist-id")
        val edited = source.copy(title = "Card name", layers = emptyList())
        val restored = StudioDesign.read(edited.json())
        assertEquals("Playlist", restored.playlistTitle)
        assertEquals("https://example.com/cover.jpg", restored.playlistArtwork)
        val legacy = StudioDesign.read(edited.json().apply {
            remove("playlistTitle")
            remove("playlistArtwork")
        })
        assertEquals("playlist-id", legacy.playlistId)
        assertNull(legacy.playlistTitle)
        assertNull(legacy.playlistArtwork)
    }

    @Test fun duplicateDoesNotReuseCanvaDesign(){
        val original=StudioTemplates.create("Test",null).copy(canvaDesignId="d",canvaEditUrl="https://www.canva.com/design/d/edit")
        val copy=original.duplicate()
        assertNotEquals(original.id,copy.id);assertNull(copy.canvaDesignId);assertNull(copy.canvaEditUrl);assertEquals(original.layers,copy.layers)
    }
    @Test fun legacyProjectWithoutGradient(){
        val original=StudioTemplates.create("Test",null)
        val json=original.json();json.remove("gradientEnd");json.remove("gradientAngle")
        assertEquals(original,StudioDesign.read(json))
    }
    @Test fun independentRearStyleRoundTrips(){
        val rear=StudioBackground(0xff112233.toInt(),0xff445566.toInt(),45f)
        val original=StudioTemplates.create("Test",null).copy(backLayers=emptyList(),rearStyle=rear)
        val restored=StudioDesign.read(JSONObject(original.json().toString()))
        assertEquals(rear,restored.style(true))
        assertEquals(original.style(false),restored.style(false))
        assertEquals(rear,restored.copy(background=0xffabcdef.toInt()).style(true))
        assertEquals(original,restored)
    }
    @Test fun legacyRearInheritsFront(){
        val original=StudioTemplates.create("Test",null).copy(backLayers=emptyList(),gradientEnd=123,gradientAngle=45f)
        val json=original.json();json.remove("rearStyle")
        val restored=StudioDesign.read(json)
        assertEquals(restored.style(false),restored.style(true))
    }
    @Test fun independentCanvaLinksRoundTrip(){
        val original=StudioTemplates.create("Test",null).linkCanva(false,"front","https://www.canva.com/design/front/edit")
            .linkCanva(true,"rear","https://www.canva.com/design/rear/edit")
        val restored=StudioDesign.read(JSONObject(original.json().toString()))
        assertEquals(original,restored)
        assertEquals("front",restored.canvaId(false))
        assertEquals("rear",restored.canvaId(true))
        val unlinked = StudioDesign.read(restored.linkCanva(true, null, null).json())
        assertEquals("front", unlinked.canvaId(false))
        assertNull(unlinked.canvaId(true))
        assertNull(unlinked.canvaUrl(true))
        assertEquals(restored.layers, unlinked.layers)
        assertEquals(restored.backLayers, unlinked.backLayers)
        assertNull(restored.duplicate().canvaId(true))
        assertNull(restored.duplicate().canvaId(false))
        val legacy=original.json().apply{remove("rearCanvaId");remove("rearCanvaUrl")}
        assertEquals("front",StudioDesign.read(legacy).canvaId(false))
        assertNull(StudioDesign.read(legacy).canvaId(true))
    }
    @Test fun resizingDetachesOnlyWhenCanvasChanges(){
        val original=StudioTemplates.create("Test",null).linkCanva(false,"front","url").linkCanva(true,"rear","url")
        val corners=original.resize(original.dimensions.copy(cornerRadius=2.0))
        assertEquals("front",corners.canvaId(false));assertEquals("rear",corners.canvaId(true))
        val resized=original.resize(original.dimensions.copy(width=60.0))
        assertNull(resized.canvaId(false));assertNull(resized.canvaId(true))
        assertEquals(original.layers,resized.layers)
        assertEquals(original.backLayers,resized.backLayers)
    }
    @Test fun everyTemplateRoundTrips(){
        StudioTemplates.names.indices.forEach{index->
            val design=StudioTemplates.create("Test","https://example.com/image.png",style=index)
            assertTrue(design.layers.isNotEmpty());assertEquals(design,StudioDesign.read(JSONObject(design.json().toString())))
        }
    }
}
