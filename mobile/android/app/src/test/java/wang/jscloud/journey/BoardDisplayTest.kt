package wang.jscloud.journey

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class BoardDisplayTest {
    private fun boardItem(
        id: String,
        type: String,
        z: Double = 0.0,
        frame: JSONObject = obj("x" to 0, "y" to 0, "w" to 160, "h" to 120, "rotation" to 0, "scale" to 1),
        style: JSONObject = JSONObject(),
        extraContent: JSONObject = JSONObject(),
        state: String = "active",
    ): JSONObject {
        val content = obj("type" to type).apply { merge(extraContent) }
        return obj(
            "id" to id,
            "kind" to "boardItem",
            "state" to state,
            "z" to z,
            "frame" to frame,
            "style" to style,
            "content" to content,
        )
    }

    @Test
    fun unifiedZOrderSortsStrokesAndStickersTogether() {
        val items =
            listOf(
                boardItem("stroke-over", "stroke", z = 25.0),
                boardItem("note-mid", "note", z = 10.0),
                boardItem("stroke-under", "stroke", z = 5.0),
                boardItem("section-back", "section", z = -2.0),
                boardItem("deleted-item", "note", z = 99.0, state = "deleted"),
            )
        val sorted = sortItemsByZ(items)
        assertEquals(
            listOf("section-back", "stroke-under", "note-mid", "stroke-over"),
            sorted.map { it.s("id") },
        )
    }

    @Test
    fun unimplementedLinkAndShapeAreSafelySkippedWithoutCrashing() {
        val items =
            listOf(
                boardItem("note-1", "note", z = 1.0, extraContent = obj("text" to "hi")),
                boardItem("link-1", "link", z = 2.0, extraContent = obj("url" to "https://example.com", "title" to "Example")),
                boardItem("shape-1", "shape", z = 3.0, extraContent = obj("kind" to "rect", "filled" to true)),
                boardItem("stroke-1", "stroke", z = 4.0, extraContent = obj("tool" to "pen", "points" to JSONArray("[[0,0],[10,10]]"))),
                boardItem("widget-1", "widget", z = 5.0, style = obj("size" to "M"), extraContent = obj("kind" to "activity", "activityId" to "a1")),
                boardItem("future-1", "futureWidgetType", z = 6.0),
            )

        assertEquals(BoardItemRenderKind.SKIP, boardItemRenderKind(items[1]))
        assertEquals(BoardItemRenderKind.SKIP, boardItemRenderKind(items[2]))
        assertEquals(BoardItemRenderKind.UNKNOWN, boardItemRenderKind(items[5]))

        val rendered = renderableBoardItems(items)
        assertEquals(
            listOf("note-1", "stroke-1", "widget-1", "future-1"),
            rendered.map { it.s("id") },
        )
    }

    @Test
    fun zoomAroundAndTransformGestureClampAndPreserveWorldAnchor() {
        val view = BoardViewport(x = 100.0, y = 50.0, k = DEFAULT_ZOOM)
        val screenAnchor = BoardPoint(250.0, 400.0)
        val worldBefore = toWorld(screenAnchor, view)

        val zoomedIn = zoomAround(view, BOARD_ZOOM_STEP, screenAnchor.x, screenAnchor.y)
        val worldAfter = toWorld(screenAnchor, zoomedIn)
        assertEquals(DEFAULT_ZOOM * BOARD_ZOOM_STEP, zoomedIn.k, 1e-9)
        assertEquals(worldBefore.x, worldAfter.x, 1e-6)
        assertEquals(worldBefore.y, worldAfter.y, 1e-6)

        val clampedMax = zoomAround(view, 100.0, screenAnchor.x, screenAnchor.y)
        assertEquals(BOARD_ZOOM_MAX, clampedMax.k, 1e-9)

        val clampedMin = zoomAround(view, 0.001, screenAnchor.x, screenAnchor.y)
        assertEquals(BOARD_ZOOM_MIN, clampedMin.k, 1e-9)

        val gesture =
            applyTransformGesture(
                view = view,
                centroid = BoardPoint(300.0, 320.0),
                pan = BoardPoint(40.0, -20.0),
                zoomFactor = 1.25,
            )
        assertEquals(DEFAULT_ZOOM * 1.25, gesture.k, 1e-9)
        val prevUnderFinger = toWorld(BoardPoint(260.0, 340.0), view)
        val nextUnderFinger = toWorld(BoardPoint(300.0, 320.0), gesture)
        assertEquals(prevUnderFinger.x, nextUnderFinger.x, 1e-6)
        assertEquals(prevUnderFinger.y, nextUnderFinger.y, 1e-6)
    }

    @Test
    fun filterVisibleItemsRespectsMarginAndRotatedBounds() {
        val view = BoardViewport(x = 0.0, y = 0.0, k = 1.0)
        val stage = BoardSize(390.0, 844.0)
        val inView = boardItem("in", "note", frame = obj("x" to 50, "y" to 50, "w" to 150, "h" to 150))
        val nearEdgeRotated =
            boardItem("rot", "note", frame = obj("x" to -310, "y" to 100, "w" to 120, "h" to 120, "rotation" to 45))
        val farAway = boardItem("far", "note", frame = obj("x" to 2000, "y" to 2000, "w" to 100, "h" to 100))

        val visible = filterVisibleItems(listOf(inView, nearEdgeRotated, farAway), view, stage)
        assertEquals(listOf("in", "rot"), visible.map { it.s("id") })
    }

    @Test
    fun allPenHlAndNoteTokensResolveAcrossThemesAndPalettes() {
        for (paletteName in listOf("forest", "atlas")) {
            for (dark in listOf(false, true)) {
                val colors = DesignTokens.palette(paletteName, dark)
                for ((_, token) in PEN) {
                    assertNotEquals(0L, resolveBoardTokenColor(token, colors).value.toLong())
                }
                for ((_, token) in HL) {
                    assertNotEquals(0L, resolveBoardTokenColor(token, colors).value.toLong())
                }
                for ((_, token) in NOTE) {
                    assertNotEquals(0L, resolveBoardTokenColor(token, colors).value.toLong())
                }
                assertEquals(colors.danger, resolveBoardTokenColor(PEN.getValue("red"), colors))
                assertEquals(colors.primary, resolveBoardTokenColor(PEN.getValue("accent"), colors))
                assertEquals(colors.noteYellow, resolveNoteCardColor("yellow", colors))
                assertEquals(colors.noteGreen, resolveNoteCardColor("mint", colors))
            }
        }
    }

    @Test
    fun gifSelectionAndVariantRulesRespectViewportSizeLimitAndReducedMotion() {
        val view = BoardViewport(x = 0.0, y = 0.0, k = 1.0)
        val stage = BoardSize(400.0, 800.0)
        val gifs =
            (0 until 15).map { idx ->
                boardItem(
                    id = "gif-$idx",
                    type = "image",
                    frame = obj("x" to 150, "y" to (idx * 40), "w" to 100, "h" to 100),
                    extraContent = obj("assetId" to "a-$idx", "mime" to "image/gif", "animated" to true),
                )
            }
        val tinyGif =
            boardItem(
                id = "gif-tiny",
                type = "image",
                frame = obj("x" to 180, "y" to 380, "w" to 30, "h" to 30),
                extraContent = obj("assetId" to "a-tiny", "mime" to "image/gif", "animated" to true),
            )
        val offscreenGif =
            boardItem(
                id = "gif-off",
                type = "image",
                frame = obj("x" to 900, "y" to 300, "w" to 120, "h" to 120),
                extraContent = obj("assetId" to "a-off", "mime" to "image/gif", "animated" to true),
            )

        val playing = selectPlayingGifIds(gifs + tinyGif + offscreenGif, view, stage, reducedMotion = false)
        assertEquals(12, playing.size)
        assertFalse("gif-tiny" in playing)
        assertFalse("gif-off" in playing)

        val paused = selectPlayingGifIds(gifs, view, stage, reducedMotion = true, manualPlayIds = setOf("gif-3"))
        assertEquals(setOf("gif-3"), paused)

        assertEquals("thumb", chooseImageAssetVariant(100.0, 100.0, 1.0, isGif = true, shouldPlayGif = false))
        assertEquals("full", chooseImageAssetVariant(100.0, 100.0, 1.0, isGif = true, shouldPlayGif = true))
        assertEquals("thumb", chooseImageAssetVariant(200.0, 150.0, 0.5, isGif = false, shouldPlayGif = false))
        assertEquals("full", chooseImageAssetVariant(400.0, 300.0, 0.8, isGif = false, shouldPlayGif = false))
    }

    @Test
    fun galleryCropMathAndWidgetFallbacksAreSafe() {
        val box = galleryImageBox(imgW = 800.0, imgH = 400.0, cropX = 0.5, cropY = 0.0, cropZoom = 2.0, w = 200.0, h = 200.0)
        assertEquals(800.0, box.width, 1e-6)
        assertEquals(400.0, box.height, 1e-6)
        assertEquals(-450.0, box.left, 1e-6)
        assertEquals(-100.0, box.top, 1e-6)

        val badWidget = boardItem("w-bad", "widget", style = obj("size" to "L"), extraContent = obj("kind" to "activity"))
        assertEquals("S", widgetSize(badWidget))

        val unknownWidget = boardItem("w-unk", "widget", extraContent = obj("kind" to "future"))
        assertEquals("S", widgetSize(unknownWidget))
        assertEquals("未知小组件", widgetDisplayLabel("future"))
    }
}
