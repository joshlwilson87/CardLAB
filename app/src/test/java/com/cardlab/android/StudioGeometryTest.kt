package com.cardlab.android

import org.junit.Assert.*
import org.junit.Test

class StudioGeometryTest {
    @Test fun defaultDimensions() {
        val d=CardDimensions()
        assertEquals(52.4,d.trimWidth,0.00001)
        assertEquals(84.0,d.trimHeight,0.00001)
        assertEquals(54.4,d.printWidth,0.00001)
        assertEquals(86.0,d.printHeight,0.00001)
        assertEquals(72f,StudioGeometry.points(25.4),0.0001f)
    }
    @Test fun mixedCardsNeverOverlap() {
        val placements=StudioGeometry.pack(List(30){if(it%3==0) CardDimensions(50.0,80.0) else CardDimensions()})
        assertEquals(30,placements.size)
        assertTrue(placements.last().page>0)
        for(p in placements) {
            assertTrue(p.x>=StudioGeometry.MARGIN && p.y>=StudioGeometry.MARGIN && p.x+p.width<=StudioGeometry.PAGE_WIDTH-StudioGeometry.MARGIN+0.00001 && p.y+p.height<=StudioGeometry.PAGE_HEIGHT-StudioGeometry.MARGIN-StudioGeometry.FOOTER+0.00001)
            for(q in placements.filter{it.page==p.page && it.index!=p.index})
                assertTrue(p.x+p.width<=q.x || q.x+q.width<=p.x || p.y+p.height<=q.y || q.y+q.height<=p.y)
        }
    }
    @Test fun tenStandardCardsFitOneSheet() {
        val placements=StudioGeometry.pack(List(10){CardDimensions()})
        assertEquals(10,placements.size)
        assertTrue(placements.all{it.page==0})
    }
    @Test(expected=IllegalArgumentException::class) fun invalidClearance() { CardDimensions(clearance=30.0) }
    @Test(expected=IllegalArgumentException::class) fun oversizedPrint() { StudioGeometry.pack(listOf(CardDimensions(190.0,277.0,0.0))) }
}
