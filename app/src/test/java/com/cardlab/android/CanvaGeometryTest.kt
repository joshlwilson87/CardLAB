package com.cardlab.android
import org.junit.Assert.*
import org.junit.Test
class CanvaGeometryTest {
    @Test fun standardCard(){assertEquals(CanvaPixels(1088,1720),CanvaGeometry.pixels(CardDimensions()))}
    @Test fun customCard(){val d=CardDimensions(50.0,80.0);val p=CanvaGeometry.pixels(d);assertTrue(CanvaGeometry.matches(d,p.width,p.height))}
    @Test fun largeCard(){val p=CanvaGeometry.pixels(CardDimensions(190.0,277.0));assertTrue(p.width.toLong()*p.height<=25000000)}
    @Test fun invalidExport(){assertFalse(CanvaGeometry.matches(CardDimensions(),1720,1088));assertFalse(CanvaGeometry.matches(CardDimensions(),0,0))}
}
