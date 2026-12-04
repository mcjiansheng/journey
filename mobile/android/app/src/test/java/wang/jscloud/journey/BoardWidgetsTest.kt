package wang.jscloud.journey

import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BoardWidgetsTest {
    @Test
    fun resolveMapSketchModeFollowsWebFallbackRules() {
        assertEquals(
            MapSketchMode.SKETCH,
            resolveMapSketchMode(
                detail = false,
                hasView = true,
                online = true,
                mapStyle = "standard",
                staticOk = true,
                failedStatic = false,
                failedTiles = false,
            ),
        )
        assertEquals(
            MapSketchMode.SKETCH,
            resolveMapSketchMode(
                detail = true,
                hasView = true,
                online = true,
                mapStyle = "sketch",
                staticOk = true,
                failedStatic = false,
                failedTiles = false,
            ),
        )
        assertEquals(
            MapSketchMode.TILES,
            resolveMapSketchMode(
                detail = true,
                hasView = true,
                online = true,
                mapStyle = "satellite",
                staticOk = true,
                failedStatic = false,
                failedTiles = false,
            ),
        )
        assertEquals(
            MapSketchMode.STATIC,
            resolveMapSketchMode(
                detail = true,
                hasView = true,
                online = true,
                mapStyle = "light",
                staticOk = true,
                failedStatic = false,
                failedTiles = false,
            ),
        )
        assertEquals(
            MapSketchMode.TILES,
            resolveMapSketchMode(
                detail = true,
                hasView = true,
                online = true,
                mapStyle = "light",
                staticOk = true,
                failedStatic = true,
                failedTiles = false,
            ),
        )
        assertEquals(
            MapSketchMode.SKETCH,
            resolveMapSketchMode(
                detail = true,
                hasView = true,
                online = true,
                mapStyle = "light",
                staticOk = false,
                failedStatic = false,
                failedTiles = true,
            ),
        )
        assertEquals(
            MapSketchMode.SKETCH,
            resolveMapSketchMode(
                detail = true,
                hasView = true,
                online = false,
                mapStyle = "standard",
                staticOk = true,
                failedStatic = false,
                failedTiles = false,
            ),
        )
    }

    @Test
    fun offlineBadgeOnlyAppearsInDetailModeWhenNonSketchFallsBackToSketch() {
        assertTrue(shouldShowMapOfflineBadge(detail = true, hasView = true, mode = MapSketchMode.SKETCH, mapStyle = "standard"))
        assertFalse(shouldShowMapOfflineBadge(detail = false, hasView = true, mode = MapSketchMode.SKETCH, mapStyle = "standard"))
        assertFalse(shouldShowMapOfflineBadge(detail = true, hasView = true, mode = MapSketchMode.SKETCH, mapStyle = "sketch"))
        assertFalse(shouldShowMapOfflineBadge(detail = true, hasView = false, mode = MapSketchMode.SKETCH, mapStyle = "standard"))
        assertFalse(shouldShowMapOfflineBadge(detail = true, hasView = true, mode = MapSketchMode.TILES, mapStyle = "standard"))
    }

    @Test
    fun mapUrlsMatchWebAmapAndOsmFormatting() {
        val view = GeoView(lng = 120.1601, lat = 30.2575, zoom = 16)
        assertEquals(
            "http://127.0.0.1:4371/_AMapService/v3/staticmap?location=120.160100%2C30.257500&zoom=16&size=352*168&scale=2",
            staticMapUrl("http://127.0.0.1:4371/", view, 352.0, 168.0),
        )
        val tile = GeoTile(x = 109284, y = 53968, z = 17, left = -39, top = -18, size = 128.0)
        assertEquals(
            "https://webrd01.is.autonavi.com/appmaptile?lang=zh_cn&size=1&scale=1&style=8&x=109284&y=53968&z=17",
            rasterTileUrl(tile),
        )
        assertEquals(
            "https://webst01.is.autonavi.com/appmaptile?style=6&x=109284&y=53968&z=17",
            satelliteTileUrl(tile, labels = false),
        )
        assertEquals(
            "https://webst01.is.autonavi.com/appmaptile?style=8&x=109284&y=53968&z=17",
            satelliteTileUrl(tile, labels = true),
        )
    }

    @Test
    fun countdownFractionMatchesWebProgressBars() {
        assertEquals(0.5, countdownFraction(obj("label" to "距出发", "number" to 15)), 1e-9)
        assertEquals(0.0, countdownFraction(obj("label" to "距出发", "number" to 45)), 1e-9)
        assertEquals(0.4, countdownFraction(obj("label" to "旅途中", "number" to 2, "totalDays" to 5, "progress" to 2)), 1e-9)
        assertEquals(1.0, countdownFraction(obj("label" to "已结束", "number" to 0)), 1e-9)
    }

    @Test
    fun buildPlaceScheduleActivityPatchReadsFavoriteOrInlinePlace() {
        val snapshot = Fixtures.load("board-widgets.json").o("snapshot")
        val fromFav = obj(
            "id" to "w-fav",
            "content" to obj("type" to "widget", "kind" to "place", "favoriteId" to "fav-1"),
        )
        val favPatch = buildPlaceScheduleActivityPatch(snapshot, fromFav, "day-1")
        assertEquals("day-1", favPatch.s("dayId"))
        assertEquals(999, favPatch.getInt("order"))
        assertEquals("知味观", favPatch.s("title"))
        assertEquals(120.1601, favPatch.o("place").getDouble("lng"), 1e-6)
        assertEquals("GCJ-02", favPatch.o("place").s("coordSystem"))

        val inlineOnly = obj(
            "id" to "w-inline",
            "content" to obj(
                "type" to "widget",
                "kind" to "place",
                "favoriteId" to "missing",
                "place" to obj("name" to "雷峰塔", "address" to "南山路", "lng" to 120.148, "lat" to 30.231),
            ),
        )
        val inlinePatch = buildPlaceScheduleActivityPatch(snapshot, inlineOnly, "day-2")
        assertEquals("雷峰塔", inlinePatch.s("title"))
        assertEquals("day-2", inlinePatch.s("dayId"))
        assertEquals("南山路", inlinePatch.o("place").s("address"))
    }

    @Test
    fun boardWidgetVariantsLookPopSpawnSpecAndDimLabelMatchWeb() {
        val routeWidget = obj("content" to obj("type" to "widget", "kind" to "route", "dayId" to "day-1"), "style" to obj("size" to "M"))
        val clockWidget = obj("content" to obj("type" to "widget", "kind" to "clock"), "style" to obj("size" to "S"))
        val dayWidget = obj("content" to obj("type" to "widget", "kind" to "day"), "style" to obj("size" to "M"))

        assertEquals(listOf("plain" to "圆角卡片", "flat" to "扁平", "polaroid" to "相纸", "outline" to "描边"), boardVariantsFor(routeWidget))
        assertEquals(4, boardVariantsFor(clockWidget)?.size)
        assertNull(boardVariantsFor(dayWidget))
        assertEquals("style", boardLookPopFor(listOf(routeWidget)))
        assertEquals("style", boardLookPopFor(listOf(clockWidget)))
        assertNull(boardLookPopFor(listOf(dayWidget)))

        val spec = BoardCreateSpec.Widget(
            contentFields = obj("kind" to "places", "markKey" to "circle:coral"),
            size = "L",
        )
        val tpl = specTemplate(spec)
        assertEquals(352.0, tpl.w, 1e-9)
        assertEquals(352.0, tpl.h, 1e-9)
        assertEquals("L", tpl.style.s("size"))
        assertEquals("places", tpl.content.s("kind"))
        assertEquals("circle:coral", tpl.content.s("markKey"))
        assertFalse(tpl.autoEdit)

        assertEquals("大", transformDimLabel(dayWidget, BoardFrame(0.0, 0.0, 352.0, 352.0), reshapeSize = "L"))
        assertEquals("中 · 100%", transformDimLabel(dayWidget, BoardFrame(0.0, 0.0, 352.0, 168.0)))
        assertNotNull(JSONArray().toString())
    }
}
