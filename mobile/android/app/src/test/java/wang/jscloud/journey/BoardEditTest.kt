package wang.jscloud.journey

import java.io.File
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class BoardEditTest {
    private fun item(
        id: String,
        type: String,
        x: Double = 0.0,
        y: Double = 0.0,
        w: Double = 200.0,
        h: Double = 160.0,
        rotation: Double = 0.0,
        scale: Double = 1.0,
        z: Double = 1.0,
        locked: Boolean = false,
        styleExtra: JSONObject = JSONObject(),
        contentExtra: JSONObject = JSONObject(),
        state: String = "active",
    ): JSONObject {
        val content = obj("type" to type).apply { merge(contentExtra) }
        val style = obj().apply {
            merge(styleExtra)
            if (locked) put("locked", true)
        }
        return obj(
            "id" to id,
            "kind" to "boardItem",
            "state" to state,
            "z" to z,
            "frame" to obj("x" to x, "y" to y, "w" to w, "h" to h, "rotation" to rotation, "scale" to scale),
            "style" to style,
            "content" to content,
            "updatedAt" to 1_700_000_000_000L,
        )
    }

    // ---- Low-count fixture boundary supplements (§5 B3) ----

    @Test
    fun rotateFramesBoundaryCases() {
        assertTrue(rotateFrames(emptyMap(), BoardPoint(0.0, 0.0), 45.0).isEmpty())

        val input =
            mapOf(
                "a" to BoardFrame(100.0, 100.0, 80.0, 40.0, rotation = -170.0),
                "b" to BoardFrame(200.0, 100.0, 40.0, 40.0, rotation = 175.0),
            )
        val rotated = rotateFrames(input, BoardPoint(190.0, 120.0), -20.0)
        assertEquals(170.0, rotated.getValue("a").rotation, 1e-6)
        assertEquals(155.0, rotated.getValue("b").rotation, 1e-6)
        // Rotating twice by +180 around center returns to original coords & angle
        val full = rotateFrames(rotateFrames(input, BoardPoint(190.0, 120.0), 180.0), BoardPoint(190.0, 120.0), 180.0)
        assertEquals(100.0, full.getValue("a").x, 0.11)
        assertEquals(100.0, full.getValue("a").y, 0.11)
        assertEquals(-170.0, full.getValue("a").rotation, 1e-6)
    }

    @Test
    fun rectFromBoundaryCases() {
        val brToTl = rectFrom(BoardPoint(120.0, 90.0), BoardPoint(-10.0, -20.0))
        assertEquals(BoardRect(-10.0, -20.0, 130.0, 110.0), brToTl)

        val blToTr = rectFrom(BoardPoint(-10.0, 90.0), BoardPoint(120.0, -20.0))
        assertEquals(BoardRect(-10.0, -20.0, 130.0, 110.0), blToTr)

        val zeroPoint = rectFrom(BoardPoint(5.5, -3.2), BoardPoint(5.5, -3.2))
        assertEquals(BoardRect(5.5, -3.2, 0.0, 0.0), zeroPoint)
    }

    @Test
    fun groupBoundsBoundaryCases() {
        assertNull(groupBounds(emptyList()))
        val single = groupBounds(listOf(BoardFrame(-50.0, -25.0, 100.0, 100.0, rotation = 90.0)))
        assertNotNull(single)
        assertEquals(-50.0, single!!.x, 1e-6)
        assertEquals(-25.0, single.y, 1e-6)
        assertEquals(100.0, single.w, 1e-6)
        assertEquals(100.0, single.h, 1e-6)
    }

    @Test
    fun snapToGuidesBoundaryCases() {
        // 1. Simultaneous X & Y snap on centers
        val moving = BoardRect(103.0, 204.0, 100.0, 80.0)
        val others = listOf(BoardRect(100.0, 100.0, 100.0, 60.0), BoardRect(250.0, 200.0, 60.0, 80.0))
        val both = snapToGuides(moving, others, threshold = 6.0, near = 300.0)
        assertEquals(-3.0, both.dx, 1e-6)
        assertEquals(-4.0, both.dy, 1e-6)
        assertEquals(2, both.guides.size)

        // 2. Near cutoff excludes far boxes even when edge aligns
        val farAligned = snapToGuides(
            BoardRect(102.0, 500.0, 100.0, 80.0),
            listOf(BoardRect(100.0, 0.0, 100.0, 80.0)),
            threshold = 6.0,
            near = 240.0,
        )
        assertEquals(0.0, farAligned.dx, 1e-6)
        assertEquals(0.0, farAligned.dy, 1e-6)
        assertTrue(farAligned.guides.isEmpty())

        // 3. Tie-breaking within 0.01 prefers closer box by gap
        val tieBreak = snapToGuides(
            BoardRect(100.0, 100.0, 50.0, 50.0),
            listOf(
                BoardRect(98.0, 400.0, 50.0, 50.0), // d = -2, gapY = 250
                BoardRect(102.0, 180.0, 50.0, 50.0), // d = +2, gapY = 30
            ),
            threshold = 6.0,
            near = 500.0,
        )
        assertEquals(2.0, tieBreak.dx, 1e-6)
        assertEquals(1, tieBreak.guides.size)
        assertEquals(102.0, tieBreak.guides[0].pos, 1e-6)
    }

    // ---- B3 Creation, Spawning & Editing Rules ----

    @Test
    fun specTemplateAndSpawnStaggerMatchWebRules() {
        val note = specTemplate(BoardCreateSpec.Note("green"))
        assertEquals(200.0, note.w, 1e-6)
        assertEquals(200.0, note.h, 1e-6)
        assertEquals("note", note.content.s("type"))
        assertEquals("green", note.style.s("color"))
        assertTrue(note.autoEdit)
        assertFalse(note.atBottom)

        val todo = specTemplate(BoardCreateSpec.Todo)
        assertEquals(260.0, todo.w, 1e-6)
        assertEquals(180.0, todo.h, 1e-6)
        assertEquals("待办", todo.content.s("title"))
        assertEquals("gray", todo.style.s("color"))
        assertEquals("plain", todo.style.s("variant"))
        assertTrue(todo.autoEdit)

        val section = specTemplate(BoardCreateSpec.Section())
        assertEquals(640.0, section.w, 1e-6)
        assertEquals(420.0, section.h, 1e-6)
        assertEquals("blue", section.style.s("color"))
        assertTrue(section.atBottom)
        assertTrue(section.autoEdit)

        val emoji = specTemplate(BoardCreateSpec.Emoji("✈️"))
        assertEquals(80.0, emoji.w, 1e-6)
        assertEquals(80.0, emoji.h, 1e-6)
        assertEquals("✈️", emoji.content.s("char"))
        assertFalse(emoji.autoEdit)

        val view = BoardViewport(x = 0.0, y = 0.0, k = 1.0)
        val stage = BoardSize(400.0, 400.0)
        val first = getCenterSpawnPoint(200.0, 200.0, stage, BoardInsets(), view, emptyList())
        assertEquals(BoardPoint(100.0, 100.0), first)
        val existing = listOf(item("n1", "note", x = 100.0, y = 100.0, w = 200.0, h = 200.0))
        val second = getCenterSpawnPoint(200.0, 200.0, stage, BoardInsets(), view, existing)
        assertEquals(BoardPoint(124.0, 124.0), second)

        val atLongPress = spawnAt(200.0, 200.0, BoardPoint(300.0, 300.0), stage, BoardInsets(), view, existing)
        assertEquals(BoardPoint(200.0, 200.0), atLongPress)
    }

    @Test
    fun textSpawnFrameClampsScaleByZoom() {
        val normal = textSpawnFrame(BoardPoint(100.0, 200.0), 0.8)
        assertEquals(1.25, normal.scale, 1e-6)
        assertEquals(100.0, normal.x, 1e-6)
        assertEquals(180.0, normal.y, 1e-6)
        assertEquals(50.0, normal.w, 1e-6)
        assertEquals(40.0, normal.h, 1e-6)

        val zoomedOut = textSpawnFrame(BoardPoint(0.0, 0.0), 0.15)
        assertEquals(4.0, zoomedOut.scale, 1e-6)

        val zoomedIn = textSpawnFrame(BoardPoint(0.0, 0.0), 3.0)
        assertEquals(0.5, zoomedIn.scale, 1e-6)
    }

    @Test
    fun noteTransitionRuleAllowsPlainAndBlocksRichHtml() {
        assertTrue(isNotePlainEditable(obj("type" to "note", "text" to "abc")))
        assertTrue(isNotePlainEditable(obj("type" to "note", "text" to "a\nb", "html" to "a<br>b")))
        assertTrue(isNotePlainEditable(obj("type" to "note", "text" to "a\nb", "html" to "<div>a</div><div><br></div>")))
        assertTrue(isNotePlainEditable(obj("type" to "note", "text" to "<标签>", "html" to "&lt;标签&gt;")))

        assertFalse(isNotePlainEditable(obj("type" to "note", "text" to "bold", "html" to "<b>bold</b>")))
        assertFalse(isNotePlainEditable(obj("type" to "note", "text" to "red", "html" to "<span data-color=\"red\">red</span>")))
        assertFalse(isNotePlainEditable(obj("type" to "note", "text" to "center", "html" to "<div data-align=\"center\">center</div>")))
        assertFalse(isNotePlainEditable(obj("type" to "note", "text" to "item", "html" to "<ul data-list=\"check\"><li data-checked=\"true\">item</li></ul>")))
    }

    // ---- Selection, Marquee, Section Members & Transform Patches ----

    @Test
    fun marqueeAndSectionMembershipFollowWebRules() {
        val sec = item("sec", "section", x = 0.0, y = 0.0, w = 300.0, h = 300.0)
        val inside = item("n1", "note", x = 20.0, y = 20.0, w = 100.0, h = 100.0)
        val halfIn = item("n2", "note", x = 250.0, y = 20.0, w = 100.0, h = 100.0)
        val lockedInside = item("n3", "note", x = 50.0, y = 50.0, w = 80.0, h = 80.0, locked = true)
        val linkSkipped = item("l1", "link", x = 20.0, y = 20.0, w = 50.0, h = 50.0)
        val all = listOf(sec, inside, halfIn, lockedInside, linkSkipped)

        val withContents = withSectionContents(listOf("sec"), all)
        assertEquals(listOf("sec", "n1", "n2"), withContents)

        // Marquee intersects partial note, but requires full containment for section
        val partialRect = BoardRect(10.0, 10.0, 150.0, 150.0)
        assertEquals(setOf("n1", "n3"), marqueeHits(partialRect, all))

        val fullRect = BoardRect(-10.0, -10.0, 320.0, 320.0)
        assertEquals(setOf("sec", "n1", "n2", "n3"), marqueeHits(fullRect, all))
    }

    @Test
    fun sideResizeGroupResizeAndTransformPatchScaleStrokeAndClearTilt() {
        val noteFrame = BoardFrame(100.0, 100.0, 200.0, 160.0)
        val shrunk = sideFrame(noteFrame, "note", "w", BoardPoint(250.0, 150.0))
        assertEquals(100.0, shrunk.w, 1e-6)
        assertEquals(200.0, shrunk.x, 1e-6)

        val strokeItem =
            item(
                "s1",
                "stroke",
                x = 10.0,
                y = 20.0,
                w = 100.0,
                h = 50.0,
                styleExtra = obj("color" to "red", "size" to 4),
                contentExtra = obj("tool" to "pen", "points" to JSONArray("[[0,0],[50,25],[100,50]]")),
            )
        val strokePatch = buildTransformPatch(strokeItem, BoardFrame(10.0, 20.0, 200.0, 100.0))
        assertEquals("[[0,0],[100,50],[200,100]]", strokePatch.o("content").a("points").toString())

        val tiltedEmoji =
            item(
                "e1",
                "emoji",
                x = 0.0,
                y = 0.0,
                w = 80.0,
                h = 80.0,
                styleExtra = obj("tilt" to 8),
                contentExtra = obj("char" to "😀"),
            )
        val rotPatch = buildTransformPatch(tiltedEmoji, BoardFrame(0.0, 0.0, 80.0, 80.0, rotation = 20.0))
        assertEquals(0, rotPatch.o("style").optInt("tilt", -1))

        val textItem = item("t1", "text", x = 0.0, y = 0.0, w = 120.0, h = 40.0, styleExtra = obj("autoWidth" to true))
        val textPatch = buildTransformPatch(textItem, BoardFrame(0.0, 0.0, 180.0, 40.0), isTextSideResize = true, measuredTextH = 66.0)
        assertFalse(textPatch.o("style").optBoolean("autoWidth", true))
        assertEquals(66.0, textPatch.o("frame").d("h"), 1e-6)

        val grouped =
            groupResizeFrames(
                itemsById = mapOf("n1" to item("n1", "note", 0.0, 0.0, 100.0, 100.0), "e1" to tiltedEmoji),
                frames0 = mapOf("n1" to BoardFrame(0.0, 0.0, 100.0, 100.0), "e1" to BoardFrame(100.0, 0.0, 100.0, 100.0)),
                box0 = BoardRect(0.0, 0.0, 200.0, 100.0),
                anchor = "se",
                worldPoint = BoardPoint(400.0, 100.0),
            )
        assertEquals(200.0, grouped.getValue("n1").w, 1e-6)
        assertEquals(200.0, grouped.getValue("e1").x, 1e-6)
    }

    @Test
    fun zOrderDuplicateLockWrapAndHistoryStackMatchWeb() {
        val a = item("a", "note", x = 10.0, y = 20.0, w = 100.0, h = 100.0, z = 2.0, locked = true)
        val b = item("b", "todo", x = 150.0, y = 40.0, w = 200.0, h = 120.0, z = 5.0)
        val c = item("c", "section", x = 0.0, y = 0.0, w = 400.0, h = 300.0, z = -3.0)
        val all = listOf(a, b, c)

        val front = bringToFrontChanges(listOf(b, a), all)
        assertEquals(listOf("a" to 6.0, "b" to 7.0), front.map { it.first to it.second.d("z") })

        val back = sendToBackChanges(listOf(a, b), all)
        assertEquals(listOf("b" to -4.0, "a" to -5.0), back.map { it.first to it.second.d("z") })

        val dupes = duplicateSpecs(listOf(a, c), all)
        assertEquals(-3.0, dupes[0].d("z"), 1e-6) // section keeps original z
        assertEquals(6.0, dupes[1].d("z"), 1e-6) // note gets topZ
        assertFalse(dupes[1].o("style").optBoolean("locked", true))
        assertEquals(34.0, dupes[1].o("frame").d("x"), 1e-6)

        assertTrue(toggleLockChanges(listOf(a, b)).all { it.second.o("style").optBoolean("locked") })
        assertTrue(toggleLockChanges(listOf(a)).none { it.second.o("style").optBoolean("locked") })

        val wrap = wrapInSectionSpec(listOf(a, b), all)!!
        assertEquals(-30.0, wrap.o("frame").d("x"), 1e-6)
        assertEquals(-44.0, wrap.o("frame").d("y"), 1e-6)
        assertEquals(420.0, wrap.o("frame").d("w"), 1e-6)
        assertEquals(244.0, wrap.o("frame").d("h"), 1e-6)
        assertEquals(-4.0, wrap.d("z"), 1e-6)

        // History max 100 steps and note html undo capture
        val stack = BoardHistoryStack()
        repeat(105) { idx -> stack.push(BoardHistoryEntry.Add(listOf("id-$idx"))) }
        assertEquals(100, stack.undoSize)
        val popped = stack.undo() as BoardHistoryEntry.Add
        assertEquals(listOf("id-104"), popped.ids)
        val redone = stack.redo() as BoardHistoryEntry.Add
        assertEquals(listOf("id-104"), redone.ids)

        val note = item("n", "note", contentExtra = obj("text" to "hi"), styleExtra = obj("variant" to "lined"))
        val change = recordPatchBefore(note, obj("style" to obj("variant" to "plain"), "content" to obj("type" to "note", "text" to "bye", "html" to "bye")))
        assertFalse(change.before.o("style").optBoolean("locked"))
        assertEquals("lined", change.before.o("style").s("variant"))
        assertEquals("hi", change.before.o("content").s("html"))

        // Empty text add pop (pushing at capacity 100 evicted 1 oldest entry, then popping leaves 99)
        stack.push(BoardHistoryEntry.Add(listOf("empty-txt")))
        stack.popIfTopAdd("empty-txt")
        assertEquals(99, stack.undoSize)
    }

    @Test
    fun recentDeletionsEmojiSearchAndA11yHelpersMatchWeb() {
        val emptyText = item("t-empty", "text", state = "deleted", contentExtra = obj("text" to ""))
        val realText = item("t-real", "text", state = "deleted", contentExtra = obj("text" to "标题"))
        val skippedLink = item("l1", "link", state = "deleted")
        val noteBlank = item("n1", "note", state = "deleted", contentExtra = obj("text" to ""))
        val filtered = recentDeletionItems(listOf(emptyText, realText, skippedLink, noteBlank))
        assertEquals(listOf("t-real", "n1"), filtered.map { it.s("id") })
        assertEquals("空白便签", recentDeletionTitle(noteBlank))
        assertEquals("标题", recentDeletionTitle(realText))

        val assetFile = File("src/main/assets/emoji-data.json")
        assertTrue("emoji-data.json asset must exist", assetFile.exists())
        val catalog = parseEmojiCatalog(assetFile.readText(Charsets.UTF_8))
        assertEquals(10, catalog.groups.size)
        val planeResults = searchEmoji(catalog, "飞机")
        assertTrue(planeResults.contains("✈️"))
        val enResults = searchEmoji(catalog, "sunglasses")
        assertTrue(enResults.contains("😎"))

        var recent = emptyList<String>()
        for (i in 1..30) recent = recordRecentEmoji(recent, "E$i")
        assertEquals(24, recent.size)
        assertEquals("E30", recent.first())
        recent = recordRecentEmoji(recent, "E10")
        assertEquals("E10", recent.first())
        assertEquals(24, recent.size)

        val lockedNote = item("ln", "note", locked = true, contentExtra = obj("text" to "行程提醒"))
        assertEquals("便签：行程提醒，已选中，已锁定", boardItemAccessibilityLabel(lockedNote, selected = true))

        val todoContent = obj("type" to "todo", "title" to "清单", "items" to JSONArray("[{\"id\":\"1\",\"text\":\"买票\",\"done\":false}]"))
        val toggled = toggleTodoItem(todoContent, "1")
        assertTrue(toggled.a("items").getJSONObject(0).optBoolean("done"))
    }
}
