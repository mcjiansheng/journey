package wang.jscloud.journey

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class BoardManagementTest {
    @Test
    fun exportScaleClampsBetweenQuarterAndTwoAndEnforcesPixelCaps() {
        assertEquals(2.0, exportScale(400.0, 300.0), 1e-9)
        val medium = exportScale(4000.0, 3000.0)
        assertEquals(kotlin.math.sqrt(24_000_000.0 / 12_000_000.0), medium, 1e-9)
        assertTrue(medium in 1.0..1.5)
        val wide = exportScale(12_000.0, 800.0)
        assertEquals(16_000.0 / 12_000.0, wide, 1e-9)
        assertEquals(0.25, exportScale(30_000.0, 30_000.0), 1e-9)
        assertEquals(2.0, exportScale(0.0, -10.0), 1e-9)
    }

    @Test
    fun exportFileNameSanitizesInvalidCharsAndFallsBack() {
        val date = Date(1764892800000L) // fixed instant
        val expectedDate = SimpleDateFormat("yyyyMMdd", Locale.US).format(date)
        assertEquals(
            "Tokyo Trip-方案 2-$expectedDate.png",
            exportFileName("Tokyo/Trip", "方案:2?", date),
        )
        assertEquals(
            "Journey-白板-$expectedDate.png",
            exportFileName("Journey", "   ", date),
        )
        assertEquals(
            "主白板-$expectedDate.png",
            exportFileName("", "主白板", date),
        )
    }

    @Test
    fun computeBoardExportPlanSortsByZUsesMeasuredTextAndAddsPadding() {
        assertNull(computeBoardExportPlan(emptyList()))

        val topItem =
            obj(
                "id" to "i2",
                "z" to 5,
                "frame" to obj("x" to 100.0, "y" to 80.0, "w" to 120.0, "h" to 40.0, "scale" to 1.0),
                "content" to obj("type" to "text", "text" to "Hello"),
                "style" to obj("autoWidth" to true),
            )
        val bottomItem =
            obj(
                "id" to "i1",
                "z" to 1,
                "frame" to obj("x" to 0.0, "y" to 0.0, "w" to 200.0, "h" to 100.0, "scale" to 1.0),
                "content" to obj("type" to "note", "text" to "Note"),
                "style" to JSONObject(),
            )
        val plan =
            computeBoardExportPlan(
                activeItems = listOf(topItem, bottomItem),
                measuredTextSizes = mapOf("i2" to BoardSize(260.0, 90.0)),
            )
        assertNotNull(plan)
        plan!!
        assertEquals(listOf("i1", "i2"), plan.sortedItems.map { it.s("id") })
        // i1: [0..200, 0..100], i2 with measured autoWidth: [100..360, 80..170]
        assertEquals(0.0, plan.bounds.x, 1e-6)
        assertEquals(0.0, plan.bounds.y, 1e-6)
        assertEquals(360.0, plan.bounds.w, 1e-6)
        assertEquals(170.0, plan.bounds.h, 1e-6)
        assertEquals(64.0, plan.pad, 1e-6)
        assertEquals(488.0, plan.worldW, 1e-6)
        assertEquals(298.0, plan.worldH, 1e-6)
        assertEquals(2.0, plan.scale, 1e-9)
        assertEquals(976, plan.pixelW)
        assertEquals(596, plan.pixelH)
    }

    @Test
    fun deleteAndRestoreBoardPermissionsMatchWebRules() {
        val adminModeSnap =
            obj(
                "trip" to obj("ownerId" to "owner-1", "teamMode" to "admin"),
                "members" to
                    JSONArray(
                        listOf(
                            obj("userId" to "owner-1", "isAdmin" to true),
                            obj("userId" to "admin-2", "isAdmin" to true),
                            obj("userId" to "member-3", "isAdmin" to false),
                        ),
                    ),
            )
        assertTrue(canDeleteBoard(adminModeSnap, "owner-1"))
        assertTrue(canDeleteBoard(adminModeSnap, "admin-2"))
        assertFalse(canDeleteBoard(adminModeSnap, "member-3"))
        assertFalse(canDeleteBoard(adminModeSnap, ""))

        assertTrue(canRestoreBoard(adminModeSnap, "owner-1"))
        assertTrue(canRestoreBoard(adminModeSnap, "admin-2"))
        assertFalse(canRestoreBoard(adminModeSnap, "member-3"))

        val openModeSnap =
            obj(
                "trip" to obj("ownerId" to "owner-1", "teamMode" to "all"),
                "members" to
                    JSONArray(
                        listOf(
                            obj("userId" to "owner-1", "isAdmin" to true),
                            obj("userId" to "admin-2", "isAdmin" to true),
                        ),
                    ),
            )
        assertTrue(canDeleteBoard(openModeSnap, "owner-1"))
        assertFalse(canDeleteBoard(openModeSnap, "admin-2"))
        assertTrue(canRestoreBoard(openModeSnap, "admin-2"))
    }

    @Test
    fun neighborBoardAfterDeletePrefersNextThenPrevious() {
        val b1 = obj("id" to "b1", "title" to "A")
        val b2 = obj("id" to "b2", "title" to "B")
        val b3 = obj("id" to "b3", "title" to "C")
        assertEquals("b2", neighborBoardAfterDelete(listOf(b1, b2, b3), "b1")?.s("id"))
        assertEquals("b3", neighborBoardAfterDelete(listOf(b1, b2, b3), "b2")?.s("id"))
        assertEquals("b2", neighborBoardAfterDelete(listOf(b1, b2, b3), "b3")?.s("id"))
        assertNull(neighborBoardAfterDelete(listOf(b1), "b1"))
    }

    @Test
    fun buildPinnedWidgetPatchAndCacheCountAppendWorkAsSpecified() = runBlocking {
        val boards = listOf(obj("id" to "board-main", "title" to "主白板"))
        val (targetId, patch) =
            buildPinnedWidgetPatch(
                boards = boards,
                content = obj("widget" to "expense-summary", "title" to "预算总览"),
                size = "L",
            )
        assertEquals("board-main", targetId)
        assertEquals("board-main", patch.s("boardId"))
        assertEquals("widget", patch.o("content").s("type"))
        assertEquals("expense-summary", patch.o("content").s("widget"))
        assertEquals("L", patch.o("style").s("size"))
        assertEquals(200, patch.o("frame").optInt("x"))
        assertEquals(150, patch.o("frame").optInt("y"))
        assertEquals(352, patch.o("frame").optInt("w"))
        assertEquals(352, patch.o("frame").optInt("h"))

        val cache = MemoryBoardCacheStore()
        cache.write(
            "t1",
            "b2",
            BoardCacheEntry(
                cursor = 4L,
                epoch = 1L,
                items =
                    listOf(
                        normalizeBoardItem(obj("id" to "x1", "boardId" to "b2", "state" to "active")),
                        normalizeBoardItem(obj("id" to "x2", "boardId" to "b2", "state" to "deleted")),
                    ),
            ),
        )
        val enqueued = mutableListOf<Triple<String, String, String>>()
        val controller =
            BoardSyncController(
                api =
                    object : BoardItemsApi {
                        override fun fetchBoardItems(tripId: String, boardId: String, since: Long?): JSONObject =
                            obj("items" to JSONArray(), "cursor" to 0L, "epoch" to 1L)
                    },
                cache = cache,
                enqueueMutation = { kind, objId, objType, _, _ -> enqueued.add(Triple(kind, objId, objType)) },
                currentUserId = { "u1" },
                nowProvider = { 1000L },
            )
        assertNull(controller.cachedActiveItemCount("t1", "b1"))
        assertEquals(1, controller.cachedActiveItemCount("t1", "b2"))

        // Open b2, then pin onto b1 while b2 is active -> b1 cache updated, live b2 untouched.
        controller.openBoard("t1", "b2")
        controller.appendPinnedItem("t1", "b1", "pin-1", patch)
        assertEquals(1, controller.cachedActiveItemCount("t1", "b1"))
        assertEquals(1, controller.items.count { it.s("state") != "deleted" })
        assertEquals(listOf(Triple("create", "pin-1", "boardItem")), enqueued)

        // Pin onto currently active b2 -> both cache and live items include pin-2.
        controller.appendPinnedItem("t1", "b2", "pin-2", patch)
        assertEquals(2, controller.cachedActiveItemCount("t1", "b2"))
        assertTrue(controller.items.any { it.s("id") == "pin-2" })
    }
}
