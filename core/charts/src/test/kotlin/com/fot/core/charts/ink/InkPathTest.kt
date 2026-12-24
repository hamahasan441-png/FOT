package com.fot.core.charts.ink

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class InkPathTest {
    private val corner = InkPath.of(0f, 0f, 10f, 0f, 10f, 30f)

    @Test
    fun aLightFollowsTheLineWithTheSameSpeed() {
        assertEquals(40f, corner.length, 1e-4f)
        assertEquals(10f, corner.x(0.25f), 1e-4f)
        assertEquals(0f, corner.y(0.25f), 1e-4f)
        assertEquals(10f, corner.x(0.625f), 1e-4f)
        assertEquals(15f, corner.y(0.625f), 1e-4f)
        assertEquals("before the way it stands at the beginning", 0f, corner.x(-1f), 0f)
        assertEquals("after the way it stands at the end", 30f, corner.y(2f), 1e-4f)
    }

    @Test
    fun aPieceKeepsTheCornersAndTheWholeIsTheLineItself() {
        assertArrayEquals(floatArrayOf(5f, 0f, 10f, 0f, 10f, 10f), corner.piece(0.125f, 0.5f)!!.points, 1e-4f)
        assertSame(corner, corner.piece(0f, 1f))
        assertNull(corner.piece(0.5f, 0.5f))
        assertNull("a line without length has no piece", InkPath.of(3f, 3f, 3f, 3f).piece(0f, 0.5f))
        assertEquals(3f, InkPath.of(3f, 3f, 3f, 3f).x(0.7f), 0f)
    }

    @Test
    fun theWayAroundABoxEndsWhereItBeganAndStaysOnTheEdge() {
        val edge = InkPath.around(10f, 20f, 110f, 80f, 12f)
        assertEquals(edge.points[0], edge.points[edge.points.size - 2], 1e-4f)
        assertEquals(edge.points[1], edge.points.last(), 1e-4f)
        for (i in edge.points.indices step 2) {
            assertTrue(edge.points[i] in 9.99f..110.01f && edge.points[i + 1] in 19.99f..80.01f)
        }
        assertEquals(2 * 100f + 2 * 60f, InkPath.around(10f, 20f, 110f, 80f, 0f).length, 1e-3f)
    }
}
