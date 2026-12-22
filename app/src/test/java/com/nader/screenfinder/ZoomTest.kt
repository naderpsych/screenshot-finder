package com.nader.screenfinder

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.IntSize
import org.junit.Assert.*
import org.junit.Test

class ZoomTest {
    private val frame=IntSize(500,1000)
    private val center=Offset(250f,500f)
    @Test fun pinchKeepsPointUnderFinger() {
        val z=Zoom().move(2f,Offset(100f,300f),Offset.Zero,frame,0.5f)
        assertEquals(Offset(150f,200f),z.offset)
        assertEquals(Zoom(),z.move(0.1f,center,Offset.Zero,frame,0.5f))
    }
    @Test fun stayInsideImageAndClamp() {
        val z=Zoom().move(2f,center,Offset(10000f,-10000f),frame,0.2f)
        assertEquals(Offset(0f,-500f),z.offset)
        assertEquals(8f,z.move(99f,center,Offset.Zero,frame,0.2f).scale,0f)
    }
}
