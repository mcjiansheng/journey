package wang.jscloud.journey

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BoardDrawTest {
    @Test
    fun simplifyHandlesCollinearAndDegenerateSegments() {
        val single = listOf(5.0 to 7.0)
        assertEquals(single, simplify(single))

        // Coincident endpoints produce dx=0, dy=0, dist=0 in JS `board.js` simplify formula -> collapses to [start, end]
        val coincidentEndpoints = listOf(0.0 to 0.0, 0.0 to 5.0, 0.0 to 0.0)
        assertEquals(listOf(0.0 to 0.0, 0.0 to 0.0), simplify(coincidentEndpoints, 1.5))

        val peaked = listOf(0.0 to 0.0, 10.0 to 5.0, 20.0 to 0.0)
        assertEquals(peaked, simplify(peaked, 1.5))

        val flat = listOf(0.0 to 0.0, 10.0 to 0.5, 20.0 to 0.0)
        assertEquals(listOf(0.0 to 0.0, 20.0 to 0.0), simplify(flat, 1.5))
    }

    @Test
    fun finalizeStrokeEnforcesMinFrameNegativeCoordsAndPointCap() {
        val tiny = finalizeStroke(listOf(-4.2 to -9.7, -3.9 to -9.2))
        assertEquals(-5.0, tiny.frame.x, 1e-9)
        assertEquals(-10.0, tiny.frame.y, 1e-9)
        assertEquals(20.0, tiny.frame.w, 1e-9)
        assertEquals(20.0, tiny.frame.h, 1e-9)
        assertEquals(0.8 to 0.3, tiny.points.first())

        val dense = (0 until 2500).map { i -> i.toDouble() to (if (i % 2 == 0) 0.0 else 40.0) }
        val capped = finalizeStroke(dense, ::simplify, limit = 1000)
        assertTrue("Expected <= 1000 points but got ${capped.points.size}", capped.points.size <= 1000)
        assertTrue(capped.points.isNotEmpty())
    }

    @Test
    fun segmentDistanceAndStrokeHitCoverEdgeCases() {
        assertEquals(0.0, segmentDistance(0.0, 0.0, 10.0, 10.0, 0.0, 10.0, 10.0, 0.0), 1e-9)
        assertEquals(3.0, segmentDistance(0.0, 0.0, 10.0, 0.0, 2.0, 3.0, 8.0, 3.0), 1e-9)
        assertEquals(5.0, segmentDistance(0.0, 0.0, 0.0, 0.0, 3.0, 4.0, 3.0, 4.0), 1e-9)
        assertEquals(2.0, segmentDistance(0.0, 0.0, 5.0, 0.0, 7.0, 0.0, 12.0, 0.0), 1e-9)

        // Rotated stroke hit & zoomed-out wide radius
        val rotated =
            obj(
                "id" to "s1",
                "frame" to obj("x" to 100.0, "y" to 100.0, "w" to 100.0, "h" to 40.0, "rotation" to 90.0, "scale" to 1.0),
                "content" to
                    obj(
                        "type" to "stroke",
                        "tool" to "pen",
                        "points" to
                            JSONArray(
                                listOf(
                                    JSONArray(listOf(0.0, 20.0)),
                                    JSONArray(listOf(100.0, 20.0)),
                                )
                            ),
                    ),
                "style" to obj("color" to "default", "size" to 4),
            )
        // Center is (150, 120); rotated 90 deg, line goes vertically through (150, 70)..(150, 170)
        assertTrue(strokeHit(rotated, BoardPoint(130.0, 120.0), BoardPoint(170.0, 120.0), 8.0))
        assertFalse(strokeHit(rotated, BoardPoint(0.0, 0.0), BoardPoint(10.0, 0.0), 8.0))

        // Stray point outside frame bounds should still hit
        val stray =
            obj(
                "id" to "s2",
                "frame" to obj("x" to 0.0, "y" to 0.0, "w" to 20.0, "h" to 20.0, "rotation" to 0.0, "scale" to 1.0),
                "content" to
                    obj(
                        "type" to "stroke",
                        "tool" to "pen",
                        "points" to JSONArray(listOf(JSONArray(listOf(0.0, 0.0)), JSONArray(listOf(60.0, 10.0)))),
                    ),
            )
        assertTrue(strokeHit(stray, BoardPoint(55.0, 0.0), BoardPoint(55.0, 20.0), 4.0))
    }

    @Test
    fun buildStrokeItemDataNormalizesPenAndHighlighter() {
        assertNull(buildStrokeItemData(emptyList(), "pen", "default", 4, emptyList()))
        assertNull(buildStrokeItemData(listOf(10.0 to 10.0), "pen", "default", 4, emptyList()))

        val existing = listOf(obj("id" to "n1", "state" to "active", "z" to 5))
        val penData = buildStrokeItemData(listOf(10.0 to 10.0, 50.0 to 30.0), "pen", "badColor", 99, existing)
        assertNotNull(penData)
        assertEquals("stroke", penData!!.o("content").s("type"))
        assertEquals("pen", penData.o("content").s("tool"))
        assertEquals("default", penData.o("style").s("color"))
        assertEquals(4, penData.o("style").optInt("size"))
        assertEquals(6, penData.optInt("z"))

        val hlData = buildStrokeItemData(listOf(0.0 to 0.0, 100.0 to 0.0), "highlighter", "pink", 2, existing)
        assertNotNull(hlData)
        assertEquals("highlighter", hlData!!.o("content").s("tool"))
        assertEquals("pink", hlData.o("style").s("color"))
        assertEquals(16, hlData.o("style").optInt("size"))
    }

    @Test
    fun findErasedStrokeIdsSkipsLockedNonStrokeAndTracksAlreadyErased() {
        val unlocked =
            obj(
                "id" to "st-unlocked",
                "frame" to obj("x" to 100.0, "y" to 100.0, "w" to 100.0, "h" to 20.0, "rotation" to 0.0, "scale" to 1.0),
                "content" to
                    obj(
                        "type" to "stroke",
                        "tool" to "highlighter",
                        "points" to JSONArray(listOf(JSONArray(listOf(0.0, 10.0)), JSONArray(listOf(100.0, 10.0)))),
                    ),
                "style" to obj("color" to "yellow", "size" to 16, "locked" to false),
            )
        val locked =
            obj(
                "id" to "st-locked",
                "frame" to obj("x" to 100.0, "y" to 100.0, "w" to 100.0, "h" to 20.0, "rotation" to 0.0, "scale" to 1.0),
                "content" to
                    obj(
                        "type" to "stroke",
                        "tool" to "pen",
                        "points" to JSONArray(listOf(JSONArray(listOf(0.0, 10.0)), JSONArray(listOf(100.0, 10.0)))),
                    ),
                "style" to obj("color" to "red", "size" to 8, "locked" to true),
            )
        val noteOverStroke =
            obj(
                "id" to "note-1",
                "frame" to obj("x" to 90.0, "y" to 90.0, "w" to 200.0, "h" to 200.0, "rotation" to 0.0, "scale" to 1.0),
                "content" to obj("type" to "note", "text" to "covering note"),
                "style" to obj("color" to "yellow"),
            )
        val active = listOf(unlocked, locked, noteOverStroke)

        val hits = findErasedStrokeIds(active, BoardPoint(150.0, 60.0), BoardPoint(150.0, 160.0), 1.0)
        assertEquals(listOf("st-unlocked"), hits)

        val skipped = findErasedStrokeIds(active, BoardPoint(150.0, 60.0), BoardPoint(150.0, 160.0), 1.0, setOf("st-unlocked"))
        assertTrue(skipped.isEmpty())
    }

    @Test
    fun quickA11yStrokeProducesValidFinalizedStroke() {
        val pts = buildQuickA11yStrokePoints(BoardPoint(200.0, 300.0), viewK = 0.5, offsetIndex = 1)
        assertEquals(5, pts.size)
        val data = buildStrokeItemData(pts, "pen", "purple", 8, emptyList())
        assertNotNull(data)
        assertEquals("purple", data!!.o("style").s("color"))
        assertEquals(8, data.o("style").optInt("size"))
    }
}
