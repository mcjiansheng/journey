package wang.jscloud.journey

import java.util.Locale
import kotlin.math.roundToInt
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

/**
 * Shared fixtures from mobile/fixtures, generated from the web client by
 * mobile/tools/generate-fixtures.mjs (docs/设计文档/11-原生端功能对齐.md §4).
 *
 * Each later work package ports a web function and adds a test here that replays
 * `Fixtures.cases(file, "<fn>")` through the port and checks it with `Fixtures.same`.
 */
object Fixtures {
    val files =
        listOf(
            "rich-text.json",
            "board-geometry.json",
            "board-widgets.json",
            "board-sync.json",
            "itinerary.json",
            "place-information.json",
        )

    fun load(name: String): JSONObject =
        JSONObject(
            Fixtures::class.java.classLoader!!.getResourceAsStream(name)!!.bufferedReader().use {
                it.readText()
            }
        )

    class Case(val args: JSONArray, val result: Any?)

    /**
     * Successful cases of one function. An argument "$snapshot" stands for the file's
     * top-level `snapshot`; "$fn:simplify" for a callback the caller passes in itself.
     */
    fun cases(file: JSONObject, fn: String, module: String? = null): List<Case> =
        file.a("cases").rows()
            .filter { it.s("fn") == fn && (module == null || it.s("module") == module) && !it.has("error") }
            .map { c ->
                val raw = c.a("args")
                val args = JSONArray()
                for (i in 0 until raw.length()) {
                    val a = raw.get(i)
                    args.put(
                        if (a is String && a.startsWith("\$") && !a.startsWith("\$fn:")) file.get(a.substring(1))
                        else a
                    )
                }
                Case(args, c.opt("result"))
            }

    /** Deep JSON equality; numbers may differ by 1e-9. */
    fun same(expected: Any?, actual: Any?): Boolean {
        val e = expected ?: JSONObject.NULL
        val a = actual ?: JSONObject.NULL
        return when {
            e is Number && a is Number -> Math.abs(e.toDouble() - a.toDouble()) <= 1e-9
            e is JSONObject && a is JSONObject -> {
                val keys = e.keys().asSequence().toSet()
                keys == a.keys().asSequence().toSet() && keys.all { same(e.get(it), a.get(it)) }
            }
            e is JSONArray && a is JSONArray ->
                e.length() == a.length() && (0 until e.length()).all { same(e.get(it), a.get(it)) }
            else -> e == a
        }
    }
}

class SharedFixturesTest {
    private val itinerary = Fixtures.load("itinerary.json")
    private val snapshotObjects = itinerary.o("snapshot").a("objects").rows()

    @Test
    fun everyFixtureFileIsGeneratedAndHasCases() {
        for (name in Fixtures.files) {
            val file = Fixtures.load(name)
            assertTrue(name, file.s("\$comment").contains("generate-fixtures.mjs"))
            assertTrue(name, file.a("cases").length() > 0)
        }
    }

    @Test
    fun deletedContentListsOnlyKindsTheWebClientRestores() {
        // The snapshot also holds a deleted board, which this client must not list.
        assertEquals(
            listOf("day-3", "act-5", "fav-4", "exp-5"),
            deletedContent(snapshotObjects).map { it.s("id") },
        )
    }

    @Test
    fun orderedActivitiesMatchTheWebClient() {
        val cases = Fixtures.cases(itinerary, "orderedActivities", "domain")
        assertTrue(cases.isNotEmpty())
        for (c in cases) {
            val dayId = c.args.getString(1)
            val expected = (c.result as JSONArray).rows().map { it.s("id") }
            assertEquals(dayId, expected, orderedActivities(snapshotObjects, dayId).map { it.s("id") })
        }
    }

    @Test
    fun routeSignaturesMatchTheWebClientForTheSharedSnapshot() {
        val cases = Fixtures.cases(itinerary, "routeSignature", "domain")
        assertTrue(cases.isNotEmpty())
        for (c in cases)
            assertEquals(
                c.result,
                routeSignature(c.args.getJSONObject(0), c.args.getJSONObject(1), c.args.getString(2)),
            )
    }

    @Test
    fun safePlaceUrlMatchesTheWebClient() {
        val file = Fixtures.load("place-information.json")
        val cases = Fixtures.cases(file, "safePlaceUrl")
        assertTrue(cases.isNotEmpty())
        for (c in cases) {
            val expected = c.result as? String ?: ""
            assertEquals(c.args.opt(0)?.toString(), expected, safePlaceUrl(c.args.opt(0)))
        }
    }

    @Test
    fun normalizePlaceInformationMatchesTheWebClient() {
        val file = Fixtures.load("place-information.json")
        val cases = Fixtures.cases(file, "normalizePlaceInformation")
        assertTrue(cases.isNotEmpty())
        for (c in cases) {
            val actual = normalizePlaceInformation(c.args.optJSONObject(0))
            assertTrue("Mismatch for ${c.args}: expected=${c.result}, actual=$actual", Fixtures.same(c.result, actual))
        }
    }

    @Test
    fun cleanBoardStylePatchAndNextBoardStyleMatchTheWebClient() {
        val boardGeo = Fixtures.load("board-geometry.json")
        val expectedKeys =
            boardGeo.o("constants").a("BOARD_STYLE_KEYS").let { arr ->
                (0 until arr.length()).map { arr.getString(it) }
            }
        assertEquals(expectedKeys, BOARD_STYLE_KEYS)

        val cleanCases = Fixtures.cases(boardGeo, "cleanBoardStylePatch", "board")
        assertTrue(cleanCases.isNotEmpty())
        for (c in cleanCases) {
            val actual = cleanBoardStylePatch(c.args.optJSONObject(0))
            assertTrue("cleanBoardStylePatch ${c.args}", Fixtures.same(c.result, actual))
        }

        val nextCases = Fixtures.cases(boardGeo, "nextBoardStyle", "board")
        assertTrue(nextCases.isNotEmpty())
        for (c in nextCases) {
            val current = if (c.args.isNull(0)) null else c.args.optJSONObject(0)
            val patch = if (c.args.isNull(1)) null else c.args.optJSONObject(1)
            val replace = c.args.optJSONObject(2)?.optBoolean("replace", false) == true
            val actual = nextBoardStyle(current, patch, replace)
            if (c.result == null || c.result === JSONObject.NULL) {
                assertNull("nextBoardStyle ${c.args}", actual)
            } else {
                assertTrue("nextBoardStyle ${c.args}", Fixtures.same(c.result, actual))
            }
        }
    }

    @Test
    fun boardViewportAndDisplayConstantsAndRulesMatchTheWebClient() {
        val boardGeo = Fixtures.load("board-geometry.json")
        val constants = boardGeo.o("constants")

        assertEquals(constants.getDouble("DEFAULT_ZOOM"), DEFAULT_ZOOM, 1e-9)
        assertEquals(constants.getDouble("HL_WIDTH"), HL_WIDTH, 1e-9)
        assertEquals(constants.getDouble("HL_OPACITY"), HL_OPACITY, 1e-9)
        assertEquals(
            (0 until constants.a("GALLERY_RATIOS").length()).map { constants.a("GALLERY_RATIOS").getString(it) },
            GALLERY_RATIOS,
        )
        assertEquals(
            (0 until constants.a("COLORABLE_TYPES").length()).map { constants.a("COLORABLE_TYPES").getString(it) },
            COLORABLE_TYPES,
        )
        assertTrue(Fixtures.same(constants.o("PEN"), JSONObject(PEN)))
        assertTrue(Fixtures.same(constants.o("HL"), JSONObject(HL)))
        assertTrue(Fixtures.same(constants.o("NOTE"), JSONObject(NOTE)))
        assertTrue(Fixtures.same(constants.o("NOTE_NAMES"), JSONObject(NOTE_NAMES)))
        assertTrue(
            Fixtures.same(
                constants.o("GALLERY_PADDING"),
                JSONObject(GALLERY_PADDING.mapValues { JSONArray(it.value) }),
            )
        )
        fun pairsToJsonArray(pairs: List<Pair<String, String>>) =
            JSONArray(pairs.map { JSONArray(listOf(it.first, it.second)) })
        assertTrue(Fixtures.same(constants.a("MAP_STYLES"), pairsToJsonArray(MAP_STYLES)))
        assertTrue(Fixtures.same(constants.a("IMAGE_FRAMES"), pairsToJsonArray(IMAGE_FRAMES)))
        val actualVariants = JSONObject()
        STYLE_VARIANTS.forEach { (k, v) -> actualVariants.put(k, pairsToJsonArray(v)) }
        assertTrue(Fixtures.same(constants.o("STYLE_VARIANTS"), actualVariants))

        fun toView(obj: JSONObject) =
            BoardViewport(obj.getDouble("x"), obj.getDouble("y"), obj.getDouble("k"))

        fun toSize(obj: JSONObject) =
            BoardSize(obj.getDouble("w"), obj.getDouble("h"))

        fun toInsets(obj: JSONObject?) =
            if (obj == null) BoardInsets()
            else
                BoardInsets(
                    left = obj.optDouble("left", 0.0),
                    right = obj.optDouble("right", 0.0),
                    top = obj.optDouble("top", 0.0),
                    bottom = obj.optDouble("bottom", 0.0),
                )

        fun pointJson(p: BoardPoint) = obj("x" to p.x, "y" to p.y)
        fun rectJson(r: BoardRect) = obj("x" to r.x, "y" to r.y, "w" to r.w, "h" to r.h)
        fun viewJson(v: BoardViewport) = obj("x" to v.x, "y" to v.y, "k" to v.k)
        fun sizeJson(s: BoardSize) = obj("w" to s.w, "h" to s.h)

        val toWorldCases = Fixtures.cases(boardGeo, "toWorld", "board")
        assertTrue(toWorldCases.isNotEmpty())
        for (c in toWorldCases) {
            val pt = c.args.getJSONObject(0)
            val actual = pointJson(toWorld(BoardPoint(pt.getDouble("x"), pt.getDouble("y")), toView(c.args.getJSONObject(1))))
            assertTrue("toWorld ${c.args}", Fixtures.same(c.result, actual))
        }

        val toScreenCases = Fixtures.cases(boardGeo, "toScreen", "board")
        assertTrue(toScreenCases.isNotEmpty())
        for (c in toScreenCases) {
            val pt = c.args.getJSONObject(0)
            val actual = pointJson(toScreen(BoardPoint(pt.getDouble("x"), pt.getDouble("y")), toView(c.args.getJSONObject(1))))
            assertTrue("toScreen ${c.args}", Fixtures.same(c.result, actual))
        }

        val boundsCases = Fixtures.cases(boardGeo, "contentBounds", "board")
        assertTrue(boundsCases.isNotEmpty())
        for (c in boundsCases) {
            val actual = contentBounds(c.args.getJSONArray(0).rows())?.let(::rectJson)
            assertTrue("contentBounds ${c.args}", Fixtures.same(c.result, actual))
        }

        val centerCases = Fixtures.cases(boardGeo, "center", "board")
        assertTrue(centerCases.isNotEmpty())
        for (c in centerCases) {
            val items = c.args.getJSONArray(0).rows()
            val viewport = if (c.args.length() > 1 && !c.args.isNull(1)) toSize(c.args.getJSONObject(1)) else BoardSize(1200.0, 800.0)
            val insets = if (c.args.length() > 2 && !c.args.isNull(2)) toInsets(c.args.getJSONObject(2)) else BoardInsets()
            val maxK = if (c.args.length() > 3 && !c.args.isNull(3)) c.args.getDouble(3) else 1.0
            val actual = viewJson(center(items, viewport, insets, maxK))
            assertTrue("center ${c.args}: expected=${c.result}, actual=$actual", Fixtures.same(c.result, actual))
        }

        val visibleAreaCases = Fixtures.cases(boardGeo, "visibleArea", "board")
        assertTrue(visibleAreaCases.isNotEmpty())
        for (c in visibleAreaCases) {
            val stage = toSize(c.args.getJSONObject(0))
            val insets = if (c.args.length() > 1 && !c.args.isNull(1)) toInsets(c.args.getJSONObject(1)) else BoardInsets()
            assertTrue("visibleArea ${c.args}", Fixtures.same(c.result, rectJson(visibleArea(stage, insets))))
        }

        val topZCases = Fixtures.cases(boardGeo, "topZ", "board")
        assertTrue(topZCases.isNotEmpty())
        for (c in topZCases) {
            assertTrue("topZ ${c.args}", Fixtures.same(c.result, topZ(c.args.getJSONArray(0).rows())))
        }

        val bottomZCases = Fixtures.cases(boardGeo, "bottomZ", "board")
        assertTrue(bottomZCases.isNotEmpty())
        for (c in bottomZCases) {
            assertTrue("bottomZ ${c.args}", Fixtures.same(c.result, bottomZ(c.args.getJSONArray(0).rows())))
        }

        val noteColorCases = Fixtures.cases(boardGeo, "noteColor", "board")
        assertTrue(noteColorCases.isNotEmpty())
        for (c in noteColorCases) {
            val input = if (c.args.length() == 0 || c.args.isNull(0)) null else c.args.optString(0)
            assertEquals("noteColor ${c.args}", c.result, noteColor(input))
        }

        val strokeLookCases = Fixtures.cases(boardGeo, "strokeLook", "board")
        assertTrue(strokeLookCases.isNotEmpty())
        for (c in strokeLookCases) {
            val tool = if (c.args.isNull(0)) null else c.args.optString(0)
            val color = if (c.args.length() > 1 && !c.args.isNull(1)) c.args.optString(1) else null
            val size = if (c.args.length() > 2 && !c.args.isNull(2)) c.args.optDouble(2) else null
            val look = strokeLook(tool, color, size)
            val actual = obj("stroke" to look.stroke, "width" to look.width, "opacity" to look.opacity)
            assertTrue("strokeLook ${c.args}", Fixtures.same(c.result, actual))
        }

        val pathDCases = Fixtures.cases(boardGeo, "pathD", "board")
        assertTrue(pathDCases.isNotEmpty())
        for (c in pathDCases) {
            val ptsArr = c.args.getJSONArray(0)
            val pts = (0 until ptsArr.length()).map { idx ->
                val p = ptsArr.getJSONArray(idx)
                p.getDouble(0) to p.getDouble(1)
            }
            val actual = serializeStrokeCommands(strokeCommands(pts))
            assertEquals("pathD ${c.args}", c.result, actual)
        }

        val simplifyCases = Fixtures.cases(boardGeo, "simplify", "board")
        assertEquals(6, simplifyCases.size)
        for (c in simplifyCases) {
            val ptsArr = c.args.getJSONArray(0)
            val pts = (0 until ptsArr.length()).map { idx ->
                val p = ptsArr.getJSONArray(idx)
                p.getDouble(0) to p.getDouble(1)
            }
            val simplified =
                if (c.args.length() > 1 && !c.args.isNull(1)) simplify(pts, c.args.getDouble(1))
                else simplify(pts)
            val actualArr = JSONArray()
            for ((px, py) in simplified) {
                actualArr.put(JSONArray().apply { put(px); put(py) })
            }
            assertTrue("simplify ${c.args}", Fixtures.same(c.result, actualArr))
        }

        val framesForCases = Fixtures.cases(boardGeo, "framesFor", "board")
        assertTrue(framesForCases.isNotEmpty())
        for (c in framesForCases) {
            val actual = framesFor(c.args.optJSONObject(0))?.let(::pairsToJsonArray)
            assertTrue("framesFor ${c.args}", Fixtures.same(c.result, actual))
        }

        val variantsForCases = Fixtures.cases(boardGeo, "variantsFor", "board")
        assertTrue(variantsForCases.isNotEmpty())
        for (c in variantsForCases) {
            val actual = variantsFor(c.args.optJSONObject(0))?.let(::pairsToJsonArray)
            assertTrue("variantsFor ${c.args}", Fixtures.same(c.result, actual))
        }

        val ratioValueCases = Fixtures.cases(boardGeo, "ratioValue", "board")
        assertTrue(ratioValueCases.isNotEmpty())
        for (c in ratioValueCases) {
            val r = if (c.args.length() == 0 || c.args.isNull(0)) "1:1" else c.args.optString(0)
            assertTrue("ratioValue ${c.args}", Fixtures.same(c.result, ratioValue(r)))
        }

        val ratioNumberCases = Fixtures.cases(boardGeo, "ratioNumber", "board-geometry")
        assertTrue(ratioNumberCases.isNotEmpty())
        for (c in ratioNumberCases) {
            val r = if (c.args.length() == 0 || c.args.isNull(0)) "1:1" else c.args.optString(0)
            assertTrue("ratioNumber ${c.args}", Fixtures.same(c.result, ratioNumber(r)))
        }

        val snapRatioCases = Fixtures.cases(boardGeo, "snapRatio", "board-geometry")
        assertTrue(snapRatioCases.isNotEmpty())
        for (c in snapRatioCases) {
            assertEquals("snapRatio ${c.args}", c.result, snapRatio(c.args.getDouble(0)))
        }

        val gallerySizeCases = Fixtures.cases(boardGeo, "galleryFrameSize", "board")
        assertTrue(gallerySizeCases.isNotEmpty())
        for (c in gallerySizeCases) {
            val w = c.args.getDouble(0)
            val ratio = if (c.args.isNull(1)) null else c.args.optString(1)
            val fs = if (c.args.length() > 2 && !c.args.isNull(2)) c.args.optString(2) else "none"
            assertTrue("galleryFrameSize ${c.args}", Fixtures.same(c.result, sizeJson(galleryFrameSize(w, ratio, fs))))
        }

        val rotationCases = Fixtures.cases(boardGeo, "itemRotation", "board")
        assertTrue(rotationCases.isNotEmpty())
        for (c in rotationCases) {
            assertTrue("itemRotation ${c.args}", Fixtures.same(c.result, itemRotation(c.args.optJSONObject(0))))
        }

        fun toRectArg(obj: JSONObject) =
            BoardRect(obj.getDouble("x"), obj.getDouble("y"), obj.getDouble("w"), obj.getDouble("h"))

        fun toPairsArg(arr: JSONArray): List<Pair<Double, Double>> =
            (0 until arr.length()).map { idx ->
                val p = arr.getJSONArray(idx)
                p.getDouble(0) to p.getDouble(1)
            }

        fun pairsResultJson(pts: List<Pair<Double, Double>>) =
            JSONArray(pts.map { p -> JSONArray(listOf(p.first, p.second)) })

        val projectCases = Fixtures.cases(boardGeo, "project", "board")
        assertEquals(5, projectCases.size)
        for (c in projectCases) {
            val actual = pairsResultJson(project(toPairsArg(c.args.getJSONArray(0)), toRectArg(c.args.getJSONObject(1))))
            assertTrue("project ${c.args}", Fixtures.same(c.result, actual))
        }

        val hourOfCases = Fixtures.cases(boardGeo, "hourOf", "board")
        assertEquals(9, hourOfCases.size)
        for (c in hourOfCases) {
            assertTrue("hourOf ${c.args}", Fixtures.same(c.result, hourOf(c.args.optJSONObject(0))))
        }

        val skyCases = Fixtures.cases(boardGeo, "sky", "board")
        assertEquals(12, skyCases.size)
        for (c in skyCases) {
            val h = if (c.args.isNull(0)) null else (c.args.opt(0) as? Number)?.toDouble()
            assertTrue("sky ${c.args}", Fixtures.same(c.result, sky(h)))
        }

        val mapSvgCases = Fixtures.cases(boardGeo, "mapSvg", "board")
        assertEquals(3, mapSvgCases.size)
        for (c in mapSvgCases) {
            val actual = mapSvg(c.args.optString(0), c.args.getDouble(1), c.args.getDouble(2))
            assertEquals("mapSvg ${c.args}", c.result, actual)
        }

        val geoFitCases = Fixtures.cases(boardGeo, "geoFit", "board")
        assertEquals(6, geoFitCases.size)
        for (c in geoFitCases) {
            val opts = c.args.optJSONObject(4)
            val maxZoom = opts?.optInt("maxZoom", 17) ?: 17
            val singleZoom = opts?.optInt("singleZoom", 15) ?: 15
            val v = geoFit(
                toPairsArg(c.args.getJSONArray(0)),
                toRectArg(c.args.getJSONObject(1)),
                c.args.getDouble(2),
                c.args.getDouble(3),
                maxZoom,
                singleZoom,
            )
            val actual = v?.let { obj("lng" to it.lng, "lat" to it.lat, "zoom" to it.zoom) }
            assertTrue("geoFit ${c.args}", Fixtures.same(c.result, actual))
        }

        val geoProjectCases = Fixtures.cases(boardGeo, "geoProject", "board")
        assertEquals(2, geoProjectCases.size)
        for (c in geoProjectCases) {
            val v = c.args.getJSONObject(1)
            val view = GeoView(v.getDouble("lng"), v.getDouble("lat"), v.getInt("zoom"))
            val actual = pairsResultJson(
                geoProject(
                    toPairsArg(c.args.getJSONArray(0)),
                    view,
                    c.args.getDouble(2),
                    c.args.getDouble(3),
                )
            )
            assertTrue("geoProject ${c.args}", Fixtures.same(c.result, actual))
        }

        val geoTilesCases = Fixtures.cases(boardGeo, "geoTiles", "board")
        assertEquals(3, geoTilesCases.size)
        for (c in geoTilesCases) {
            val v = c.args.getJSONObject(0)
            val view = GeoView(v.getDouble("lng"), v.getDouble("lat"), v.getInt("zoom"))
            val opts = c.args.optJSONObject(3)
            val maxZoom = opts?.optInt("maxZoom", 18) ?: 18
            val actual = JSONArray(
                geoTiles(view, c.args.getDouble(1), c.args.getDouble(2), maxZoom).map { t ->
                    obj("x" to t.x, "y" to t.y, "z" to t.z, "left" to t.left, "top" to t.top, "size" to t.size)
                }
            )
            assertTrue("geoTiles ${c.args}", Fixtures.same(c.result, actual))
        }
    }

    @Test
    fun boardTokenCssColorsMatchTheWebClient() {
        val boardGeo = Fixtures.load("board-geometry.json")
        val cases = Fixtures.cases(boardGeo, "cssColor", "tokens")
        assertEquals(68, cases.size)
        for (c in cases) {
            val cssVar = c.args.getString(0)
            val paletteName = c.args.getString(1)
            val dark = c.args.getString(2) == "dark"
            val color = resolveBoardTokenColor(cssVar, DesignTokens.palette(paletteName, dark))
            val r = (color.red * 255f).roundToInt().coerceIn(0, 255)
            val g = (color.green * 255f).roundToInt().coerceIn(0, 255)
            val b = (color.blue * 255f).roundToInt().coerceIn(0, 255)
            val actualHex = String.format(Locale.US, "#%02x%02x%02x", r, g, b)
            assertEquals("cssColor $cssVar/$paletteName/${c.args.getString(2)}", c.result, actualHex)
        }
    }

    @Test
    fun boardWidgetConstantsAndSizeMatchTheWebClient() {
        val boardWidgets = Fixtures.load("board-widgets.json")
        val constants = boardWidgets.o("constants")
        val actualSizes = JSONObject()
        WIDGET_SIZES.forEach { (k, v) -> actualSizes.put(k, JSONArray(listOf(v.first, v.second))) }
        assertTrue("WIDGET_SIZES", Fixtures.same(constants.o("WIDGET_SIZES"), actualSizes))

        val actualKinds = JSONObject()
        WIDGET_KINDS.forEach { (k, v) -> actualKinds.put(k, JSONArray(v)) }
        assertTrue("WIDGET_KINDS", Fixtures.same(constants.o("WIDGET_KINDS"), actualKinds))

        val sizeCases = Fixtures.cases(boardWidgets, "widgetSize")
        assertEquals(30, sizeCases.size)
        for (c in sizeCases) {
            assertEquals("widgetSize ${c.args}", c.result, widgetSize(c.args.optJSONObject(0)))
        }

        assertEquals(constants.getDouble("WIDGET_SCALE_MIN"), WIDGET_SCALE_MIN, 1e-9)
        assertEquals(constants.getDouble("WIDGET_SCALE_MAX"), WIDGET_SCALE_MAX, 1e-9)
        assertEquals(constants.getString("UNSORTED_KEY"), UNSORTED_KEY)

        val scaleCases = Fixtures.cases(boardWidgets, "widgetScale")
        assertEquals(30, scaleCases.size)
        for (c in scaleCases) {
            assertEquals(
                "widgetScale ${c.args}",
                (c.result as Number).toDouble(),
                widgetScale(c.args.optJSONObject(0)),
                1e-9,
            )
        }

        val edgeHandleCases = Fixtures.cases(boardWidgets, "widgetEdgeHandles")
        assertEquals(30, edgeHandleCases.size)
        for (c in edgeHandleCases) {
            assertTrue(
                "widgetEdgeHandles ${c.args}",
                Fixtures.same(c.result, JSONArray(widgetEdgeHandles(c.args.optJSONObject(0)))),
            )
        }

        val depCases = Fixtures.cases(boardWidgets, "widgetDeps")
        assertEquals(30, depCases.size)
        for (c in depCases) {
            val snapshot = if (c.args.isNull(0)) null else c.args.optJSONObject(0)
            assertEquals(
                "widgetDeps ${c.args}",
                c.result,
                widgetDeps(snapshot, c.args.optJSONObject(1)),
            )
        }

        val placeGroupCases = Fixtures.cases(boardWidgets, "placeGroups")
        assertEquals(2, placeGroupCases.size)
        for (c in placeGroupCases) {
            val snapshot = if (c.args.isNull(0)) null else c.args.optJSONObject(0)
            assertTrue(
                "placeGroups ${c.args}",
                Fixtures.same(c.result, JSONArray(placeGroups(snapshot))),
            )
        }

        val markGroupNameCases = Fixtures.cases(boardWidgets, "markGroupName")
        assertEquals(2, markGroupNameCases.size)
        for (c in markGroupNameCases) {
            assertEquals(
                "markGroupName ${c.args}",
                c.result,
                markGroupName(c.args.optJSONObject(0)),
            )
        }

        val pickSizeCases = Fixtures.cases(boardWidgets, "pickWidgetSize")
        assertEquals(5, pickSizeCases.size)
        for (c in pickSizeCases) {
            val kind = if (c.args.isNull(0)) null else c.args.optString(0)
            assertEquals(
                "pickWidgetSize ${c.args}",
                c.result,
                pickWidgetSize(
                    kind,
                    c.args.getDouble(1),
                    c.args.getDouble(2),
                    c.args.optString(3),
                    c.args.optString(4),
                ),
            )
        }

        val modelCases = Fixtures.cases(boardWidgets, "widgetModel")
        assertEquals(88, modelCases.size)
        for (c in modelCases) {
            val snapshot = c.args.optJSONObject(0) ?: JSONObject()
            val item = c.args.optJSONObject(1) ?: JSONObject()
            val opts = c.args.optJSONObject(2)
            val now = opts?.optLong("now", System.currentTimeMillis()) ?: System.currentTimeMillis()
            val tz = if (opts == null || opts.isNull("deviceTimeZone")) null else opts.optString("deviceTimeZone")
            val actual = widgetModel(snapshot, item, now, tz)
            assertTrue(
                "widgetModel ${item.optJSONObject("content")?.optString("kind")}/${item.optJSONObject("style")?.optString("size")} ${c.args}",
                Fixtures.same(c.result, actual),
            )
        }
    }

    @Test
    fun richTextAndRoundTripMatchTheWebClient() {
        val rt = Fixtures.load("rich-text.json")

        val expectedColors = rt.getJSONArray("noteTextColors")
        assertEquals(6, expectedColors.length())
        assertEquals(expectedColors.length(), NOTE_TEXT_COLORS.size)
        for (i in 0 until expectedColors.length()) {
            val expected = expectedColors.getJSONObject(i)
            val actual = NOTE_TEXT_COLORS[i]
            assertEquals(expected.getString("id"), actual.id)
            assertEquals(expected.getString("name"), actual.name)
            assertEquals(expected.getString("value"), actual.value)
        }

        val sanitizeCases = Fixtures.cases(rt, "sanitizeRichText")
        assertEquals(30, sanitizeCases.size)
        for (c in sanitizeCases) {
            val input = if (c.args.length() == 0 || c.args.isNull(0)) "" else c.args.getString(0)
            val expected = c.result as String
            assertEquals("sanitizeRichText $input", expected, sanitizeRichText(input))

            // Native rich-text parse -> serialize round-trip must preserve sanitized whitelist and plain text
            val roundTripped = serializeRichNoteHtml(parseRichNoteHtml(input))
            assertEquals("roundTrip whitelist $input", roundTripped, sanitizeRichText(roundTripped))
            assertEquals(
                "roundTrip plain equivalence $input",
                richTextToPlain(expected),
                richTextToPlain(roundTripped),
            )
        }

        val plainCases = Fixtures.cases(rt, "richTextToPlain")
        assertEquals(30, plainCases.size)
        for (c in plainCases) {
            val input = if (c.args.length() == 0 || c.args.isNull(0)) "" else c.args.getString(0)
            assertEquals("richTextToPlain $input", c.result, richTextToPlain(input))
        }

        val p2rCases = Fixtures.cases(rt, "plainToRichText")
        assertEquals(5, p2rCases.size)
        for (c in p2rCases) {
            val input = if (c.args.length() == 0 || c.args.isNull(0)) "" else c.args.getString(0)
            assertEquals("plainToRichText ${c.args}", c.result, plainToRichText(input))
        }
    }

    @Test
    fun boardGeometryEditFunctionsMatchTheWebClient() {
        val boardGeo = Fixtures.load("board-geometry.json")

        fun pt(o: JSONObject) = BoardPoint(o.getDouble("x"), o.getDouble("y"))
        fun ptJson(p: BoardPoint) = obj("x" to p.x, "y" to p.y)
        fun rect(o: JSONObject) = BoardRect(o.getDouble("x"), o.getDouble("y"), o.getDouble("w"), o.getDouble("h"))
        fun rectJson(r: BoardRect) = obj("x" to r.x, "y" to r.y, "w" to r.w, "h" to r.h)
        fun size(o: JSONObject) = BoardSize(o.getDouble("w"), o.getDouble("h"))
        fun frame(o: JSONObject) = BoardFrame.fromJson(o)
        fun frameWithInputKeys(input: JSONObject, f: BoardFrame): JSONObject =
            input.copyJson().apply {
                put("x", f.x)
                put("y", f.y)
                put("w", f.w)
                put("h", f.h)
                if (has("rotation") || f.rotation != 0.0) put("rotation", f.rotation)
                if (has("scale")) put("scale", f.scale)
            }

        val scaledCases = Fixtures.cases(boardGeo, "scaled", "board")
        assertEquals(55, scaledCases.size)
        for (c in scaledCases) {
            val item = c.args.getJSONObject(0)
            val f0 = frame(c.args.getJSONObject(1))
            val b0 = size(c.args.getJSONObject(2))
            val sx = c.args.getDouble(3)
            val sy = c.args.getDouble(4)
            val anchor = if (c.args.length() > 5 && !c.args.isNull(5)) c.args.getString(5) else "se"
            val actual = scaled(item, f0, b0, sx, sy, anchor).toJson()
            assertTrue("scaled ${c.args}: expected=${c.result} actual=$actual", Fixtures.same(c.result, actual))
        }

        val keepAnchorCases = Fixtures.cases(boardGeo, "keepAnchor", "board-geometry")
        assertEquals(5, keepAnchorCases.size)
        for (c in keepAnchorCases) {
            val prevJson = c.args.getJSONObject(0)
            val nextJson = c.args.getJSONObject(1)
            val anchor = c.args.getString(2)
            val res = keepAnchor(frame(prevJson), frame(nextJson), anchor)
            val actual = frameWithInputKeys(nextJson, res)
            assertTrue("keepAnchor ${c.args}: expected=${c.result} actual=$actual", Fixtures.same(c.result, actual))
        }

        val toLocalCases = Fixtures.cases(boardGeo, "toLocal", "board-geometry")
        assertEquals(1, toLocalCases.size)
        for (c in toLocalCases) {
            val actual = ptJson(toLocal(pt(c.args.getJSONObject(0)), frame(c.args.getJSONObject(1))))
            assertTrue("toLocal ${c.args}", Fixtures.same(c.result, actual))
        }

        val rotatePointCases = Fixtures.cases(boardGeo, "rotatePoint", "board-geometry")
        assertEquals(3, rotatePointCases.size)
        for (c in rotatePointCases) {
            val actual = ptJson(rotatePoint(pt(c.args.getJSONObject(0)), pt(c.args.getJSONObject(1)), c.args.getDouble(2)))
            assertTrue("rotatePoint ${c.args}", Fixtures.same(c.result, actual))
        }

        val normalizeAngleCases = Fixtures.cases(boardGeo, "normalizeAngle", "board-geometry")
        assertEquals(5, normalizeAngleCases.size)
        for (c in normalizeAngleCases) {
            assertEquals(
                "normalizeAngle ${c.args}",
                (c.result as Number).toDouble(),
                normalizeAngle(c.args.getDouble(0)),
                1e-9,
            )
        }

        val frameCenterCases = Fixtures.cases(boardGeo, "frameCenter", "board-geometry")
        assertEquals(1, frameCenterCases.size)
        for (c in frameCenterCases) {
            assertTrue("frameCenter", Fixtures.same(c.result, ptJson(frameCenter(frame(c.args.getJSONObject(0))))))
        }

        val frameCornersCases = Fixtures.cases(boardGeo, "frameCorners", "board-geometry")
        assertEquals(1, frameCornersCases.size)
        for (c in frameCornersCases) {
            val actual = JSONArray(frameCorners(frame(c.args.getJSONObject(0))).map(::ptJson))
            assertTrue("frameCorners", Fixtures.same(c.result, actual))
        }

        val frameBoundsCases = Fixtures.cases(boardGeo, "frameBounds", "board-geometry")
        assertEquals(2, frameBoundsCases.size)
        for (c in frameBoundsCases) {
            val actual = rectJson(frameBounds(frame(c.args.getJSONObject(0))))
            assertTrue("frameBounds ${c.args}", Fixtures.same(c.result, actual))
        }

        val unionBoundsCases = Fixtures.cases(boardGeo, "unionBounds", "board-geometry")
        assertEquals(2, unionBoundsCases.size)
        for (c in unionBoundsCases) {
            val boxes = c.args.getJSONArray(0).rows().map(::rect)
            val actual = unionBounds(boxes)?.let(::rectJson)
            assertTrue("unionBounds ${c.args}", Fixtures.same(c.result, actual))
        }

        val groupBoundsCases = Fixtures.cases(boardGeo, "groupBounds", "board-geometry")
        assertEquals(1, groupBoundsCases.size)
        for (c in groupBoundsCases) {
            val frames = c.args.getJSONArray(0).rows().map(::frame)
            val actual = groupBounds(frames)?.let(::rectJson)
            assertTrue("groupBounds ${c.args}", Fixtures.same(c.result, actual))
        }

        val intersectsCases = Fixtures.cases(boardGeo, "intersects", "board-geometry")
        assertEquals(2, intersectsCases.size)
        for (c in intersectsCases) {
            assertEquals(
                "intersects ${c.args}",
                c.result,
                intersects(rect(c.args.getJSONObject(0)), rect(c.args.getJSONObject(1))),
            )
        }

        val containsCases = Fixtures.cases(boardGeo, "contains", "board-geometry")
        assertEquals(2, containsCases.size)
        for (c in containsCases) {
            assertEquals(
                "contains ${c.args}",
                c.result,
                contains(rect(c.args.getJSONObject(0)), rect(c.args.getJSONObject(1))),
            )
        }

        val overlapShareCases = Fixtures.cases(boardGeo, "overlapShare", "board-geometry")
        assertEquals(2, overlapShareCases.size)
        for (c in overlapShareCases) {
            assertEquals(
                "overlapShare ${c.args}",
                (c.result as Number).toDouble(),
                overlapShare(rect(c.args.getJSONObject(0)), rect(c.args.getJSONObject(1))),
                1e-9,
            )
        }

        val inSectionCases = Fixtures.cases(boardGeo, "inSection", "board-geometry")
        assertEquals(3, inSectionCases.size)
        for (c in inSectionCases) {
            val isSec = c.args.length() > 2 && c.args.optBoolean(2, false)
            assertEquals(
                "inSection ${c.args}",
                c.result,
                inSection(frame(c.args.getJSONObject(0)), rect(c.args.getJSONObject(1)), isSec),
            )
        }

        val rectFromCases = Fixtures.cases(boardGeo, "rectFrom", "board-geometry")
        assertEquals(1, rectFromCases.size)
        for (c in rectFromCases) {
            val actual = rectJson(rectFrom(pt(c.args.getJSONObject(0)), pt(c.args.getJSONObject(1))))
            assertTrue("rectFrom", Fixtures.same(c.result, actual))
        }

        val handleAngleCases = Fixtures.cases(boardGeo, "handleAngle", "board-geometry")
        assertEquals(2, handleAngleCases.size)
        for (c in handleAngleCases) {
            assertEquals(
                "handleAngle ${c.args}",
                (c.result as Number).toDouble(),
                handleAngle(pt(c.args.getJSONObject(0)), pt(c.args.getJSONObject(1))),
                1e-9,
            )
        }

        val snapAngleCases = Fixtures.cases(boardGeo, "snapAngle", "board-geometry")
        assertEquals(14, snapAngleCases.size)
        for (c in snapAngleCases) {
            val step = c.args.length() > 1 && c.args.optBoolean(1, false)
            assertEquals(
                "snapAngle ${c.args}",
                (c.result as Number).toDouble(),
                snapAngle(c.args.getDouble(0), step),
                1e-9,
            )
        }

        val rotateFramesCases = Fixtures.cases(boardGeo, "rotateFrames", "board-geometry")
        assertEquals(1, rotateFramesCases.size)
        for (c in rotateFramesCases) {
            val inputMap = c.args.getJSONObject(0)
            val frames = mutableMapOf<String, BoardFrame>()
            inputMap.keys().forEach { id -> frames[id] = frame(inputMap.getJSONObject(id)) }
            val rotated = rotateFrames(frames, pt(c.args.getJSONObject(1)), c.args.getDouble(2))
            val actual = JSONObject()
            rotated.forEach { (id, f) ->
                actual.put(
                    id,
                    inputMap.getJSONObject(id).copyJson().apply {
                        put("x", f.x)
                        put("y", f.y)
                        put("rotation", f.rotation)
                    },
                )
            }
            assertTrue("rotateFrames: expected=${c.result} actual=$actual", Fixtures.same(c.result, actual))
        }

        val snapToGuidesCases = Fixtures.cases(boardGeo, "snapToGuides", "board-geometry")
        assertEquals(3, snapToGuidesCases.size)
        for (c in snapToGuidesCases) {
            val moving = rect(c.args.getJSONObject(0))
            val others = c.args.getJSONArray(1).rows().map(::rect)
            val threshold = c.args.getDouble(2)
            val near = if (c.args.length() > 3 && !c.args.isNull(3)) c.args.getDouble(3) else Double.POSITIVE_INFINITY
            val res = snapToGuides(moving, others, threshold, near)
            val actual =
                obj(
                    "dx" to res.dx,
                    "dy" to res.dy,
                    "guides" to
                        JSONArray(
                            res.guides.map { g ->
                                obj("axis" to g.axis, "pos" to g.pos, "from" to g.from, "to" to g.to)
                            }
                        ),
                )
            assertTrue("snapToGuides ${c.args}: expected=${c.result} actual=$actual", Fixtures.same(c.result, actual))
        }

        val alignFramesCases = Fixtures.cases(boardGeo, "alignFrames", "board-geometry")
        assertEquals(8, alignFramesCases.size)
        for (c in alignFramesCases) {
            val inputMap = c.args.getJSONObject(0)
            val frames = mutableMapOf<String, BoardFrame>()
            inputMap.keys().forEach { id -> frames[id] = frame(inputMap.getJSONObject(id)) }
            val aligned = alignFrames(frames, c.args.getString(1))
            val actual = JSONObject()
            aligned.forEach { (id, f) ->
                actual.put(
                    id,
                    inputMap.getJSONObject(id).copyJson().apply {
                        put("x", f.x)
                        put("y", f.y)
                    },
                )
            }
            assertTrue("alignFrames ${c.args}: expected=${c.result} actual=$actual", Fixtures.same(c.result, actual))
        }

        val scaleStrokeCases = Fixtures.cases(boardGeo, "scaleStrokePoints", "board-geometry")
        assertEquals(2, scaleStrokeCases.size)
        for (c in scaleStrokeCases) {
            val ptsArr = c.args.getJSONArray(0)
            val pts = (0 until ptsArr.length()).map { i ->
                val p = ptsArr.getJSONArray(i)
                p.getDouble(0) to p.getDouble(1)
            }
            val scaledPts = scaleStrokePoints(pts, frame(c.args.getJSONObject(1)), frame(c.args.getJSONObject(2)))
            val actual = JSONArray(scaledPts.map { (x, y) -> JSONArray(listOf(x, y)) })
            assertTrue("scaleStrokePoints ${c.args}", Fixtures.same(c.result, actual))
        }

        val segCases = Fixtures.cases(boardGeo, "segmentDistance", "board-geometry")
        assertEquals(2, segCases.size)
        for (c in segCases) {
            val actual =
                segmentDistance(
                    c.args.getDouble(0),
                    c.args.getDouble(1),
                    c.args.getDouble(2),
                    c.args.getDouble(3),
                    c.args.getDouble(4),
                    c.args.getDouble(5),
                    c.args.getDouble(6),
                    c.args.getDouble(7),
                )
            assertEquals("segmentDistance ${c.args}", (c.result as Number).toDouble(), actual, 1e-9)
        }

        val strokeHitCases = Fixtures.cases(boardGeo, "strokeHit", "board-geometry")
        assertEquals(3, strokeHitCases.size)
        for (c in strokeHitCases) {
            val actual =
                strokeHit(
                    c.args.getJSONObject(0),
                    pt(c.args.getJSONObject(1)),
                    pt(c.args.getJSONObject(2)),
                    c.args.getDouble(3),
                )
            assertEquals("strokeHit ${c.args}", c.result, actual)
        }

        val finalizeStrokeCases = Fixtures.cases(boardGeo, "finalizeStroke", "board-geometry")
        assertEquals(2, finalizeStrokeCases.size)
        for (c in finalizeStrokeCases) {
            val ptsArr = c.args.getJSONArray(0)
            val pts = (0 until ptsArr.length()).map { idx ->
                val p = ptsArr.getJSONArray(idx)
                p.getDouble(0) to p.getDouble(1)
            }
            val limit = if (c.args.length() > 2 && !c.args.isNull(2)) c.args.getInt(2) else 1000
            val finalized = finalizeStroke(pts, ::simplify, limit)
            val actualFrame =
                JSONObject().apply {
                    put("x", finalized.frame.x)
                    put("y", finalized.frame.y)
                    put("w", finalized.frame.w)
                    put("h", finalized.frame.h)
                    put("scale", finalized.frame.scale)
                }
            val actualPts = JSONArray()
            for ((px, py) in finalized.points) {
                actualPts.put(JSONArray().apply { put(px); put(py) })
            }
            val actual = JSONObject().apply {
                put("frame", actualFrame)
                put("points", actualPts)
            }
            assertTrue("finalizeStroke ${c.args.length()}", Fixtures.same(c.result, actual))
        }
    }

    @Test
    fun boardPendingSyncRulesMatchTheWebClient() {
        val boardSync = Fixtures.load("board-sync.json")
        assertEquals(BOARD_PENDING_TTL_MS, boardSync.o("constants").optLong("PENDING_TTL"))

        val mergeCases = Fixtures.cases(boardSync, "mergeExpected")
        assertTrue(mergeCases.isNotEmpty())
        for (c in mergeCases) {
            val prev = if (c.args.isNull(0)) null else c.args.optJSONObject(0)
            val next = if (c.args.isNull(1)) null else c.args.optJSONObject(1)
            val actual = mergeExpected(prev, next)
            assertTrue("mergeExpected ${c.args}", Fixtures.same(c.result, actual))
        }

        val reconcileCases = Fixtures.cases(boardSync, "reconcilePending")
        assertTrue(reconcileCases.isNotEmpty())
        for (c in reconcileCases) {
            val serverItems = c.args.getJSONArray(0).rows()
            val localItems = c.args.getJSONArray(1).rows()
            val pendingObj = c.args.getJSONObject(2)
            val pending = LinkedHashMap<String, PendingBoardExpect>()
            val keys = pendingObj.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                val entry = pendingObj.getJSONObject(k)
                pending[k] = PendingBoardExpect(entry.getJSONObject("expect"), entry.getLong("at"))
            }
            val now = c.args.getLong(3)
            val actualItems = reconcilePending(serverItems, localItems, pending, now)
            val expected = c.result as JSONObject
            assertTrue(
                "reconcilePending items ${c.args}",
                Fixtures.same(expected.getJSONArray("items"), JSONArray(actualItems)),
            )
            val actualPending = JSONObject()
            pending.forEach { (k, v) ->
                actualPending.put(k, obj("expect" to v.expect, "at" to v.at))
            }
            assertTrue(
                "reconcilePending pending ${c.args}",
                Fixtures.same(expected.getJSONObject("pending"), actualPending),
            )
        }

        val staleCases = Fixtures.cases(boardSync, "isStaleResponse")
        assertTrue(staleCases.isNotEmpty())
        for (c in staleCases) {
            val res = if (c.args.isNull(0)) null else c.args.optJSONObject(0)
            val cursor = c.args.getLong(1)
            val epoch = if (c.args.isNull(2)) null else c.args.getLong(2)
            assertEquals("isStaleResponse ${c.args}", c.result, isStaleResponse(res, cursor, epoch))
        }
    }

    @Test
    fun boardExportRulesMatchTheWebClient() {
        val boardGeo = Fixtures.load("board-geometry.json")
        val cases = Fixtures.cases(boardGeo, "exportScale", "board-export")
        assertEquals(11, cases.size)
        for (c in cases) {
            val w = (c.args.get(0) as Number).toDouble()
            val h = (c.args.get(1) as Number).toDouble()
            val expected = (c.result as Number).toDouble()
            assertEquals("exportScale ${c.args}", expected, exportScale(w, h), 1e-9)
        }
    }

    @Test
    fun fixtureComparisonToleratesFloatingPointNoiseOnly() {
        assertTrue(Fixtures.same(JSONObject("""{"a":[1,2.5],"b":null}"""), JSONObject("""{"b":null,"a":[1.0,2.5000000000001]}""")))
        assertFalse(Fixtures.same(JSONObject("""{"a":1}"""), JSONObject("""{"a":1,"b":2}""")))
        assertFalse(Fixtures.same(JSONArray("[1,2]"), JSONArray("[2,1]")))
    }
}
