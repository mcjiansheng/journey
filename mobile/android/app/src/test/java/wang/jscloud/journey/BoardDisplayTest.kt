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
                assertEquals(colors.inkRed, resolveBoardTokenColor(PEN.getValue("red"), colors))
                assertNotEquals(colors.danger, colors.inkRed)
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
        assertEquals("thumb", chooseImageAssetVariant(200.0, 150.0, 0.5, isGif = false, shouldPlayGif = false, density = 1.0))
        assertEquals("thumb", chooseImageAssetVariant(400.0, 300.0, 0.8, isGif = false, shouldPlayGif = false, density = 1.0))
        assertEquals("full", chooseImageAssetVariant(520.0, 300.0, 0.8, isGif = false, shouldPlayGif = false, density = 1.0))
        // High-density screens must compare physical pixels against 400px thumb cap.
        assertEquals("full", chooseImageAssetVariant(200.0, 150.0, 0.8, isGif = false, shouldPlayGif = false, density = 2.625))
        assertEquals("thumb", chooseImageAssetVariant(150.0, 120.0, 0.8, isGif = false, shouldPlayGif = false, density = 2.625))
        assertEquals("full", chooseImageAssetVariant(180.0, 120.0, 0.8, isGif = false, shouldPlayGif = false, density = 3.0))
    }

    @Test
    fun gif2026RulingChecksOnlyCurrentGalleryPhotoAndRestrictsReducedMotionEligibility() {
        val view = BoardViewport(x = 0.0, y = 0.0, k = 1.0)
        val stage = BoardSize(400.0, 800.0)
        val gallery =
            boardItem(
                id = "gal-1",
                type = "gallery",
                frame = obj("x" to 80, "y" to 250, "w" to 240, "h" to 180),
                extraContent =
                    obj(
                        "images" to
                            JSONArray(
                                listOf(
                                    obj("assetId" to "s-0", "mime" to "image/png", "animated" to false),
                                    obj("assetId" to "g-1", "mime" to "image/gif", "animated" to true),
                                )
                            )
                    ),
            )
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

        // Gallery page 0 is static PNG -> not eligible
        val eligiblePage0 = selectEligibleGifIds(listOf(gallery), view, stage, galleryIndices = mapOf("gal-1" to 0))
        assertFalse("gal-1" in eligiblePage0)

        // Gallery page 1 is GIF -> eligible
        val eligiblePage1 = selectEligibleGifIds(listOf(gallery), view, stage, galleryIndices = mapOf("gal-1" to 1))
        assertTrue("gal-1" in eligiblePage1)

        // Under reducedMotion, manual play button & playback are restricted to eligible <= 12 / >= 48dp / in-viewport GIFs
        val allItems = gifs + tinyGif + offscreenGif
        val eligibleAll = selectEligibleGifIds(allItems, view, stage)
        assertEquals(12, eligibleAll.size)
        val pausedOnlyValid =
            selectPlayingGifIds(
                visibleItems = allItems,
                view = view,
                stage = stage,
                reducedMotion = true,
                manualPlayIds = eligibleAll + setOf("gif-tiny", "gif-off"),
            )
        assertEquals(eligibleAll, pausedOnlyValid)
        assertFalse("gif-tiny" in pausedOnlyValid)
        assertFalse("gif-off" in pausedOnlyValid)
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
        assertEquals("地点分类", widgetDisplayLabel("places"))
    }

    @Test
    fun boardFixDisplayRulesMatchWebBehavior() {
        // #4: World-layer density freezes fontScale at 1f while preserving display density.
        val worldDensity = boardWorldDensity(2.625f)
        assertEquals(2.625f, worldDensity.density, 1e-6f)
        assertEquals(1f, worldDensity.fontScale, 1e-6f)

        // #5: Scaled text layout size scales with frame.scale so rotation centers match web.
        val scaledAuto = scaledTextBoxSize(unscaledW = 100.0, unscaledH = 30.0, scale = 2.0, autoWidth = true, frameW = 80.0)
        assertEquals(200.0, scaledAuto.w, 1e-6)
        assertEquals(60.0, scaledAuto.h, 1e-6)
        val scaledFixed = scaledTextBoxSize(unscaledW = 100.0, unscaledH = 30.0, scale = 0.5, autoWidth = false, frameW = 140.0)
        assertEquals(140.0, scaledFixed.w, 1e-6)
        assertEquals(20.0, scaledFixed.h, 1e-6)

        // #9: Section border, radius, and title tab compensate for zoom.
        val zoomedOutSection = sectionVisualMetrics(frameW = 500.0, zoom = 0.5, dashed = true)
        assertEquals(18.0, zoomedOutSection.cornerRadiusDp, 1e-6)
        assertEquals(4.0, zoomedOutSection.borderWidthDp, 1e-6)
        assertEquals(12.0, zoomedOutSection.dashOnDp, 1e-6)
        assertEquals(8.0, zoomedOutSection.dashOffDp, 1e-6)
        assertEquals(1.5, zoomedOutSection.titleScale, 1e-6)
        assertEquals(300.0, zoomedOutSection.titleMaxWidthDp, 1e-6)

        val zoomedInSection = sectionVisualMetrics(frameW = 300.0, zoom = 2.0, dashed = false)
        assertEquals(9.0, zoomedInSection.cornerRadiusDp, 1e-6)
        assertEquals(0.75, zoomedInSection.borderWidthDp, 1e-6)
        assertEquals(1.0, zoomedInSection.titleScale, 1e-6)
        assertEquals(240.0, zoomedInSection.titleMaxWidthDp, 1e-6)

        // #10: Dot grid centers align with CSS radial-gradient (+step/2).
        val normalDots = boardDotGridSpec(BoardViewport(x = 0.0, y = 0.0, k = 1.0))
        assertFalse(normalDots.sparse)
        assertEquals(24.0, normalDots.stepDp, 1e-6)
        assertEquals(12.0, normalDots.firstX, 1e-6)
        assertEquals(12.0, normalDots.firstY, 1e-6)
        val shiftedDots = boardDotGridSpec(BoardViewport(x = -6.0, y = 18.0, k = 0.25))
        assertTrue(shiftedDots.sparse)
        assertEquals(12.0, shiftedDots.stepDp, 1e-6)
        assertEquals(0.0, shiftedDots.firstX, 1e-6)
        assertEquals(0.0, shiftedDots.firstY, 1e-6)

        // #11: Lock badge inversely scales by zoom.
        assertEquals(2.0, lockBadgeScale(0.5), 1e-6)
        assertEquals(0.5, lockBadgeScale(2.0), 1e-6)
        assertEquals(1.0 / BOARD_ZOOM_MIN, lockBadgeScale(0.05), 1e-6)

        // Detail 2 & 3: GIF repeat count preservation and density-scaled text outline stroke.
        assertEquals(-1, resolveGifRepeatCount(-1, oneShot = false))
        assertEquals(3, resolveGifRepeatCount(3, oneShot = false))
        assertEquals(0, resolveGifRepeatCount(3, oneShot = true))
        assertEquals(6.16f, textOutlineStrokePx(28f, 1f), 1e-4f)
        assertEquals(16.17f, textOutlineStrokePx(28f, 2.625f), 1e-4f)
    }
}
