package wang.jscloud.journey

import java.util.UUID
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import org.json.JSONArray
import org.json.JSONObject

const val BOARD_MAX_HISTORY = 100
const val BOARD_DRAG_THRESHOLD_DP = 3.0
const val BOARD_TODO_MAX_TITLE = 40
const val BOARD_TODO_MAX_ITEMS = 60
const val BOARD_TODO_MAX_ITEM_TEXT = 120
const val BOARD_SECTION_MAX_TITLE = 40
const val BOARD_TEXT_MAX_LEN = 500

val BOARD_WIDGET_SIZE_NAMES: Map<String, String> =
    mapOf("S" to "小", "M" to "中", "L" to "大")

enum class BoardTool {
    SELECT,
    MARQUEE,
    TEXT,
    PEN,
    HIGHLIGHTER,
    ERASER,
}

sealed class BoardCreateSpec {
    data class Note(val color: String = "yellow") : BoardCreateSpec()
    data object Todo : BoardCreateSpec()
    data class Section(val color: String = "blue") : BoardCreateSpec()
    data class Emoji(val char: String) : BoardCreateSpec()
    data object Gallery : BoardCreateSpec()
    data class Sticker(val sticker: JSONObject) : BoardCreateSpec()
    data class Widget(val contentFields: JSONObject, val size: String = "M") : BoardCreateSpec()
}

data class BoardSpawnTemplate(
    val content: JSONObject,
    val style: JSONObject,
    val w: Double,
    val h: Double,
    val atBottom: Boolean,
    val autoEdit: Boolean,
)

fun specTemplate(spec: BoardCreateSpec): BoardSpawnTemplate =
    when (spec) {
        is BoardCreateSpec.Note ->
            BoardSpawnTemplate(
                content = obj("type" to "note", "text" to ""),
                style = obj("color" to noteColor(spec.color)),
                w = 200.0,
                h = 200.0,
                atBottom = false,
                autoEdit = true,
            )
        is BoardCreateSpec.Todo ->
            BoardSpawnTemplate(
                content = obj("type" to "todo", "title" to "待办", "items" to JSONArray()),
                style = obj("color" to "gray", "variant" to "plain"),
                w = 260.0,
                h = 180.0,
                atBottom = false,
                autoEdit = true,
            )
        is BoardCreateSpec.Section ->
            BoardSpawnTemplate(
                content = obj("type" to "section", "title" to ""),
                style = obj("color" to noteColor(spec.color), "variant" to "plain"),
                w = 640.0,
                h = 420.0,
                atBottom = true,
                autoEdit = true,
            )
        is BoardCreateSpec.Emoji ->
            BoardSpawnTemplate(
                content = obj("type" to "emoji", "char" to spec.char),
                style = JSONObject(),
                w = 80.0,
                h = 80.0,
                atBottom = false,
                autoEdit = false,
            )
        is BoardCreateSpec.Gallery ->
            BoardSpawnTemplate(
                content = obj("type" to "gallery", "images" to JSONArray()),
                style = obj("ratio" to "4:3"),
                w = 320.0,
                h = 240.0,
                atBottom = false,
                autoEdit = false,
            )
        is BoardCreateSpec.Sticker -> {
            val st = spec.sticker
            val side = 140.0
            val stW = st.d("width", side).takeIf { it > 0.0 } ?: side
            val stH = st.d("height", side).takeIf { it > 0.0 } ?: side
            val ratio = stH / stW
            val w = if (ratio > 1.0) boardJsRound(side / ratio) else side
            val h = if (ratio > 1.0) side else boardJsRound(side * ratio)
            BoardSpawnTemplate(
                content =
                    obj(
                        "type" to "image",
                        "mime" to st.s("mime").ifBlank { "image/png" },
                        "width" to st.optInt("width", side.toInt()),
                        "height" to st.optInt("height", side.toInt()),
                        "animated" to st.optBoolean("animated", false),
                        "caption" to "",
                    ),
                style = obj("frameStyle" to "sticker"),
                w = w,
                h = h,
                atBottom = false,
                autoEdit = false,
            )
        }
        is BoardCreateSpec.Widget -> {
            val base = WIDGET_SIZES[spec.size] ?: (352 to 168)
            val content = obj("type" to "widget").apply { merge(spec.contentFields) }
            BoardSpawnTemplate(
                content = content,
                style = obj("size" to spec.size),
                w = base.first.toDouble(),
                h = base.second.toDouble(),
                atBottom = false,
                autoEdit = false,
            )
        }
    }

/** Port of `getCenterSpawnPoint` in `Board.jsx`. */
fun getCenterSpawnPoint(
    w: Double,
    h: Double,
    stageSize: BoardSize,
    insets: BoardInsets = BoardInsets(),
    view: BoardViewport,
    activeItems: List<JSONObject>,
): BoardPoint {
    if (stageSize.w <= 0.0 || stageSize.h <= 0.0) return BoardPoint(100.0, 100.0)
    val a = visibleArea(stageSize, insets)
    val mid = toWorld(BoardPoint(a.x + a.w / 2.0, a.y + a.h / 2.0), view)
    var x = boardJsRound(mid.x - w / 2.0)
    var y = boardJsRound(mid.y - h / 2.0)
    while (
        activeItems.any { it ->
            val f = itemFrameRect(it)
            abs(f.x - x) < 12.0 && abs(f.y - y) < 12.0
        }
    ) {
        x += 24.0
        y += 24.0
    }
    return BoardPoint(x, y)
}

/** Port of `spawnAt` in `Board.jsx`. */
fun spawnAt(
    w: Double,
    h: Double,
    at: BoardPoint?,
    stageSize: BoardSize,
    insets: BoardInsets = BoardInsets(),
    view: BoardViewport,
    activeItems: List<JSONObject>,
): BoardPoint =
    if (at != null) BoardPoint(boardJsRound(at.x - w / 2.0), boardJsRound(at.y - h / 2.0))
    else getCenterSpawnPoint(w, h, stageSize, insets, view, activeItems)

/** Port of `textScale` in `Board.jsx:1211-1212`. */
fun computeTextScale(zoomK: Double): Double {
    val safeK = if (zoomK.isFinite() && zoomK > 0.0) zoomK else DEFAULT_ZOOM
    return (boardJsRound((1.0 / safeK) * 100.0) / 100.0).coerceIn(0.5, 4.0)
}

/** Initial frame for a new text sticker tapped at world point `worldPt` (`Board.jsx:1268-1274`). */
fun textSpawnFrame(worldPt: BoardPoint, zoomK: Double): BoardFrame {
    val s = computeTextScale(zoomK)
    return BoardFrame(
        x = boardJsRound(worldPt.x),
        y = boardJsRound(worldPt.y - 16.0 * s),
        w = boardJsRound(40.0 * s),
        h = boardJsRound(32.0 * s),
        rotation = 0.0,
        scale = s,
    )
}

fun buildCreateItemData(
    spec: BoardCreateSpec,
    at: BoardPoint?,
    stageSize: BoardSize,
    insets: BoardInsets,
    view: BoardViewport,
    activeItems: List<JSONObject>,
): JSONObject {
    val t = specTemplate(spec)
    val pt = spawnAt(t.w, t.h, at, stageSize, insets, view, activeItems)
    val z = if (t.atBottom) bottomZ(activeItems) else topZ(activeItems)
    return obj(
        "content" to t.content,
        "style" to t.style,
        "frame" to BoardFrame(pt.x, pt.y, t.w, t.h, 0.0, 1.0).toJson(),
        "z" to z,
    )
}

/** Port of `sectionMembers` in `Board.jsx:98-106`. */
fun sectionMembers(section: JSONObject, items: List<JSONObject>): List<JSONObject> {
    val secId = section.s("id")
    val secFrame = itemBoardFrame(section)
    val out = mutableListOf<JSONObject>()
    for (it in items) {
        if (it.s("id") == secId || it.s("state") == "deleted" || itemFrameObj(it) == null) continue
        if (boardItemRenderKind(it) == BoardItemRenderKind.SKIP) continue
        val bounds = frameBounds(itemBoardFrameWithRotation(it))
        if (inSection(secFrame, bounds, itemContentObj(it).s("type") == "section")) {
            out.add(it)
        }
    }
    return out
}

/** Port of `withSectionContents` in `Board.jsx:1311-1320`. */
fun withSectionContents(
    selectedUnlockedIds: Collection<String>,
    activeItems: List<JSONObject>,
): List<String> {
    val byId = activeItems.associateBy { it.s("id") }
    val out = LinkedHashSet<String>(selectedUnlockedIds)
    for (id in selectedUnlockedIds) {
        val it = byId[id] ?: continue
        if (itemContentObj(it).s("type") != "section") continue
        for (other in sectionMembers(it, activeItems)) {
            val otherId = other.s("id")
            if (otherId !in out && !itemLocked(other)) {
                out.add(otherId)
            }
        }
    }
    return out.toList()
}

/** Port of marquee hit-testing in `Board.jsx:1545-1551`. */
fun marqueeHits(
    rect: BoardRect,
    activeItems: List<JSONObject>,
    base: Set<String> = emptySet(),
): Set<String> {
    val hits = LinkedHashSet<String>(base)
    for (it in activeItems) {
        if (boardItemRenderKind(it) == BoardItemRenderKind.SKIP) continue
        val b = frameBounds(itemBoardFrameWithRotation(it))
        val isSection = itemContentObj(it).s("type") == "section"
        if (if (isSection) contains(rect, b) else intersects(rect, b)) {
            hits.add(it.s("id"))
        }
    }
    return hits
}

data class SideResizeResult(val frame: BoardFrame, val ratio: String? = null)

/** Port of `sideFrame` in `Board.jsx:1472-1508` for note/text/todo/section/gallery. */
fun sideResizeResult(
    item: JSONObject,
    frame0: BoardFrame,
    side: String,
    localPoint: BoardPoint,
): SideResizeResult {
    val itemType = itemContentObj(item).s("type")
    val minW = MIN_SIDE[itemType] ?: 40.0
    val minH = MIN_SIDE_H[itemType] ?: 40.0
    var w = frame0.w
    var h = frame0.h
    if (side == "e") w = max(minW, localPoint.x - frame0.x)
    if (side == "w") w = max(minW, frame0.x + frame0.w - localPoint.x)
    if (side == "s") h = max(minH, localPoint.y - frame0.y)
    if (side == "n") h = max(minH, frame0.y + frame0.h - localPoint.y)

    var ratio: String? = null
    if (itemType == "gallery") {
        val frameStyle = itemStyleObj(item).s("frameStyle").ifBlank { "none" }
        val pad = GALLERY_PADDING[frameStyle] ?: GALLERY_PADDING.getValue("none")
        val pt = pad[0]
        val pr = pad[1]
        val pb = pad[2]
        val pl = pad[3]
        val innerW = max(1.0, w - pl - pr)
        val innerH = max(1.0, h - pt - pb)
        val snapped = snapRatio(innerW / innerH)
        ratio = snapped
        val r = ratioNumber(snapped)
        if (side == "e" || side == "w") {
            w = boardJsRound(innerH * r + pl + pr)
        } else {
            h = boardJsRound(innerW / r + pt + pb)
        }
    }

    val next =
        frame0.copy(
            w = boardJsRound(w),
            h = boardJsRound(h),
            x = if (side == "w") boardJsRound(frame0.x + frame0.w - w) else frame0.x,
            y = if (side == "n") boardJsRound(frame0.y + frame0.h - h) else frame0.y,
        )
    return SideResizeResult(frame = keepAnchor(frame0, next, side), ratio = ratio)
}

/** Port of `sideFrame` in `Board.jsx:1472-1508` for note/text/todo/section. */
fun sideFrame(
    frame0: BoardFrame,
    itemType: String,
    side: String,
    localPoint: BoardPoint,
): BoardFrame =
    sideResizeResult(
        item = obj("content" to obj("type" to itemType)),
        frame0 = frame0,
        side = side,
        localPoint = localPoint,
    ).frame

/** Port of `gresize` in `Board.jsx:1615-1640`. */
fun groupResizeFrames(
    itemsById: Map<String, JSONObject>,
    frames0: Map<String, BoardFrame>,
    box0: BoardRect,
    anchor: String,
    worldPoint: BoardPoint,
): Map<String, BoardFrame> {
    val fixedX = if ('w' in anchor) box0.x + box0.w else box0.x
    val fixedY = if ('n' in anchor) box0.y + box0.h else box0.y
    val bw = if (box0.w != 0.0) box0.w else 1.0
    val bh = if (box0.h != 0.0) box0.h else 1.0
    val s =
        max(
                0.1,
                max(abs(worldPoint.x - fixedX) / bw, abs(worldPoint.y - fixedY) / bh),
            )
            .coerceAtMost(10.0)
    val out = LinkedHashMap<String, BoardFrame>(frames0.size)
    for ((id, f0) in frames0) {
        val item = itemsById[id] ?: continue
        val c0 = frameCenter(f0)
        val c1 = BoardPoint(fixedX + (c0.x - fixedX) * s, fixedY + (c0.y - fixedY) * s)
        val sz = scaled(item, f0, BoardSize(f0.w, f0.h), s, s, "se")
        out[id] =
            sz.copy(
                x = boardJsRound(c1.x - sz.w / 2.0),
                y = boardJsRound(c1.y - sz.h / 2.0),
                rotation = f0.rotation,
            )
    }
    return out
}

/**
 * Builds the `patch` payload for a completed transform (`Board.jsx:1715-1740`), scaling stroke
 * points when a stroke's frame size changed, disabling `autoWidth` on text side resize, and
 * clearing legacy `style.tilt` once rotated.
 */
fun buildTransformPatch(
    item: JSONObject,
    newFrame: BoardFrame,
    isTextSideResize: Boolean = false,
    measuredTextH: Double? = null,
): JSONObject {
    val oldFrame = itemBoardFrame(item)
    val content = itemContentObj(item)
    val style = itemStyleObj(item)
    val type = content.s("type")

    var finalFrame = newFrame
    if (isTextSideResize && type == "text" && measuredTextH != null) {
        finalFrame = newFrame.copy(h = measuredTextH)
    }
    val patch = obj("frame" to finalFrame.toJson())

    if (type == "stroke" &&
        itemFrameObj(item) != null &&
        (finalFrame.w != oldFrame.w || finalFrame.h != oldFrame.h)
    ) {
        val nextContent = content.copyJson()
        val pts = content.optJSONArray("points")
        if (pts != null) {
            nextContent.put("points", scaleStrokePointsArray(pts, oldFrame, finalFrame))
        }
        patch.put("content", nextContent)
    }

    var nextStyle: JSONObject? = null
    if (isTextSideResize && type == "text") {
        nextStyle = style.copyJson().apply { put("autoWidth", false) }
    }
    val oldTilt = style.dNullable("tilt") ?: 0.0
    if (oldTilt != 0.0 && finalFrame.rotation != oldFrame.rotation) {
        nextStyle = (nextStyle ?: style.copyJson()).apply { put("tilt", 0) }
    }
    if (nextStyle != null) {
        patch.put("style", nextStyle)
    }
    return patch
}

/** Dimension pill text while resizing/rotating/reshaping (`BoardItem.jsx:334-343`). */
fun transformDimLabel(
    item: JSONObject,
    liveFrame: BoardFrame,
    angleLabel: String? = null,
    reshapeSize: String? = null,
    galleryRatio: String? = null,
): String {
    if (angleLabel != null) return angleLabel
    if (reshapeSize != null) return BOARD_WIDGET_SIZE_NAMES[reshapeSize] ?: reshapeSize
    if (galleryRatio != null) return galleryRatio
    val type = itemContentObj(item).s("type")
    return when (type) {
        "widget" -> {
            val previewItem =
                item.copyJson().apply {
                    put("frame", liveFrame.toJson())
                }
            val sizeName = BOARD_WIDGET_SIZE_NAMES[widgetSize(previewItem)] ?: "小"
            "$sizeName · ${(widgetScale(previewItem) * 100.0).roundToInt()}%"
        }
        "text" -> "${(liveFrame.scale * 100.0).roundToInt()}%"
        else -> "${boardJsRound(liveFrame.w).toInt()} × ${boardJsRound(liveFrame.h).toInt()}"
    }
}

/**
 * Hit-tests visible board items from top to bottom in world coordinates.
 * Sections hit only on their external title tab or border ring so interior items stay clickable.
 */
fun hitTestBoardItem(
    worldPt: BoardPoint,
    view: BoardViewport,
    visibleItems: List<JSONObject>,
    measuredTextSizes: Map<String, BoardSize> = emptyMap(),
): JSONObject? {
    val safeK = max(BOARD_ZOOM_MIN, view.k)
    for (item in visibleItems.asReversed()) {
        val kind = boardItemRenderKind(item)
        if (kind == BoardItemRenderKind.SKIP) continue
        val id = item.s("id")
        val raw = itemBoardFrameWithRotation(item)
        val f =
            if (kind == BoardItemRenderKind.TEXT) {
                val m = measuredTextSizes[id]
                if (m != null) {
                    val autoWidth = itemStyleObj(item).opt("autoWidth") != false
                    raw.copy(w = if (autoWidth) m.w else raw.w, h = m.h)
                } else {
                    raw
                }
            } else {
                raw
            }

        when (kind) {
            BoardItemRenderKind.SECTION -> {
                val metrics = sectionVisualMetrics(f.w, safeK, itemStyleObj(item).s("variant") == "dashed")
                val tabH = 30.0 * metrics.titleScale
                val tabW = min(metrics.titleMaxWidthDp * metrics.titleScale, max(120.0 * metrics.titleScale, f.w))
                val tabRect = BoardRect(f.x, f.y - 36.0 * metrics.titleScale, tabW, tabH + 8.0)
                val borderHit = max(14.0 / safeK, 10.0)
                val outer = BoardRect(f.x - borderHit, f.y - borderHit, f.w + borderHit * 2.0, f.h + borderHit * 2.0)
                val inner =
                    BoardRect(
                        f.x + borderHit,
                        f.y + borderHit,
                        max(0.0, f.w - borderHit * 2.0),
                        max(0.0, f.h - borderHit * 2.0),
                    )
                val inTab =
                    worldPt.x >= tabRect.x &&
                        worldPt.x <= tabRect.x + tabRect.w &&
                        worldPt.y >= tabRect.y &&
                        worldPt.y <= tabRect.y + tabRect.h
                val inOuter =
                    worldPt.x >= outer.x &&
                        worldPt.x <= outer.x + outer.w &&
                        worldPt.y >= outer.y &&
                        worldPt.y <= outer.y + outer.h
                val inInner =
                    inner.w > 0.0 &&
                        inner.h > 0.0 &&
                        worldPt.x > inner.x &&
                        worldPt.x < inner.x + inner.w &&
                        worldPt.y > inner.y &&
                        worldPt.y < inner.y + inner.h
                if (inTab || (inOuter && !inInner)) return item
            }
            BoardItemRenderKind.STROKE -> {
                val content = itemContentObj(item)
                val style = itemStyleObj(item)
                val tool =
                    if (content.s("tool") == "highlighter" || style.s("tool") == "highlighter") "highlighter"
                    else "pen"
                val look = strokeLook(tool, style.s("color").ifBlank { null }, style.dNullable("size"))
                val radius = max(12.0 / safeK, look.width / 2.0)
                if (strokeHit(item, worldPt, worldPt, radius)) return item
            }
            else -> {
                val local = toLocal(worldPt, f)
                val pad = 4.0 / safeK
                if (local.x >= f.x - pad &&
                    local.x <= f.x + f.w + pad &&
                    local.y >= f.y - pad &&
                    local.y <= f.y + f.h + pad
                ) {
                    return item
                }
            }
        }
    }
    return null
}

/** Variants exposed by B3 (`note`, `text`, `emoji`, `todo`, `section`). */
fun b3VariantsFor(item: JSONObject?): List<Pair<String, String>>? {
    val type = item?.let(::itemContentObj)?.s("type") ?: return null
    if (type !in B3_STYLE_VARIANT_TYPES) return null
    return STYLE_VARIANTS[type]
}

/** Pop-up mode for 「外观与样式…」 in B3 (`"style"`, `"color"`, or `null`). */
fun b3LookPopFor(items: List<JSONObject>): String? {
    if (items.isEmpty() || items.all(::itemLocked)) return null
    if (items.size == 1 && b3VariantsFor(items.first()) != null) return "style"
    if (items.all { itemContentObj(it).s("type") in COLORABLE_TYPES }) return "color"
    return null
}

/** All style variants supported through B7 (including `widget` kinds). */
fun boardVariantsFor(item: JSONObject?): List<Pair<String, String>>? {
    val content = item?.let(::itemContentObj) ?: return null
    val type = content.s("type")
    if (type == "widget") return STYLE_VARIANTS[content.s("kind")]
    return b3VariantsFor(item)
}

/** Pop-up mode for 「外观与样式…」 across B3 + B5 frames + B7 widgets (`"style"`, `"color"`, or `null`). */
fun boardLookPopFor(items: List<JSONObject>): String? {
    if (items.isEmpty() || items.all(::itemLocked)) return null
    val one = if (items.size == 1) items.first() else null
    if (one != null && (boardVariantsFor(one) != null || framesFor(one) != null || isMapWidget(one))) return "style"
    if (items.all { itemContentObj(it).s("type") in COLORABLE_TYPES }) return "color"
    return null
}

/** Section hints when a single item or section is selected (`Board.jsx:2125-2141`). */
fun computeSectionHints(
    selectedItems: List<JSONObject>,
    activeItems: List<JSONObject>,
    liveFrames: Map<String, BoardFrame> = emptyMap(),
): Map<String, String> {
    if (selectedItems.size != 1) return emptyMap()

    fun withLive(it: JSONObject): JSONObject {
        val lf = liveFrames[it.s("id")] ?: return it
        return it.copyJson().apply { put("frame", lf.toJson()) }
    }

    val one = withLive(selectedItems.first())
    val oneId = one.s("id")
    val hints = LinkedHashMap<String, String>()
    if (itemContentObj(one).s("type") == "section") {
        val liveItems = activeItems.map(::withLive)
        for (member in sectionMembers(one, liveItems)) {
            hints[member.s("id")] = "member"
        }
    } else {
        val sections =
            activeItems
                .filter { itemContentObj(it).s("type") == "section" && it.s("id") != oneId }
                .map(::withLive)
        val parent =
            sections
                .filter { sec -> sectionMembers(sec, listOf(one)).isNotEmpty() }
                .minByOrNull { sec ->
                    val f = itemFrameRect(sec)
                    f.w * f.h
                }
        if (parent != null) {
            hints[parent.s("id")] = "parent"
        }
    }
    return hints
}

fun bringToFrontChanges(
    selected: List<JSONObject>,
    activeItems: List<JSONObject>,
): List<Pair<String, JSONObject>> {
    var z = topZ(activeItems)
    return selected
        .sortedBy(::itemZ)
        .map { it.s("id") to obj("z" to z++) }
}

fun sendToBackChanges(
    selected: List<JSONObject>,
    activeItems: List<JSONObject>,
): List<Pair<String, JSONObject>> {
    var z = bottomZ(activeItems)
    return selected
        .sortedByDescending(::itemZ)
        .map { it.s("id") to obj("z" to z--) }
}

fun duplicateSpecs(
    selected: List<JSONObject>,
    activeItems: List<JSONObject>,
): List<JSONObject> {
    var z = topZ(activeItems)
    return selected
        .sortedBy(::itemZ)
        .map { it ->
            val f = itemBoardFrame(it)
            val content = itemContentObj(it).copyJson()
            val style = itemStyleObj(it).copyJson().apply { put("locked", false) }
            val nextZ = if (content.s("type") == "section") itemZ(it) else z++
            obj(
                "content" to content,
                "style" to style,
                "frame" to f.copy(x = f.x + 24.0, y = f.y + 24.0).toJson(),
                "z" to nextZ,
            )
        }
}

fun toggleLockChanges(selected: List<JSONObject>): List<Pair<String, JSONObject>> {
    if (selected.isEmpty()) return emptyList()
    val lock = !selected.all(::itemLocked)
    return selected.map { it ->
        val style = itemStyleObj(it).copyJson().apply { put("locked", lock) }
        it.s("id") to obj("style" to style)
    }
}

fun wrapInSectionSpec(
    selected: List<JSONObject>,
    activeItems: List<JSONObject>,
): JSONObject? {
    val targets = selected.filter { itemContentObj(it).s("type") != "section" }
    if (targets.isEmpty()) return null
    val b = groupBounds(targets.map(::itemBoardFrame)) ?: return null
    val pad = 40.0
    return obj(
        "content" to obj("type" to "section", "title" to ""),
        "style" to obj("color" to "blue", "variant" to "plain"),
        "frame" to
            BoardFrame(
                    x = boardJsRound(b.x - pad),
                    y = boardJsRound(b.y - pad - 24.0),
                    w = boardJsRound(b.w + pad * 2.0),
                    h = boardJsRound(b.h + pad * 2.0 + 24.0),
                )
                .toJson(),
        "z" to bottomZ(activeItems),
    )
}

fun nudgeChanges(
    unlocked: List<JSONObject>,
    dx: Double,
    dy: Double,
): List<Pair<String, JSONObject>> =
    unlocked.map { it ->
        val f = itemBoardFrame(it)
        it.s("id") to obj("frame" to f.copy(x = f.x + dx, y = f.y + dy).toJson())
    }

fun a11yScalePatch(item: JSONObject, factor: Double): JSONObject {
    val f0 = itemBoardFrameWithRotation(item)
    val next = scaled(item, f0, BoardSize(f0.w, f0.h), factor, factor, "c")
    return buildTransformPatch(item, next)
}

fun a11yRotatePatch(item: JSONObject, deltaDeg: Double): JSONObject {
    val f0 = itemBoardFrameWithRotation(item)
    val next = f0.copy(rotation = normalizeAngle(f0.rotation + deltaDeg))
    return buildTransformPatch(item, next)
}

fun toggleTodoItem(content: JSONObject, todoId: String): JSONObject {
    val nextItems = JSONArray()
    val rows = content.a("items").rows()
    for (row in rows) {
        val copy = row.copyJson()
        if (copy.s("id") == todoId) {
            copy.put("done", !copy.optBoolean("done", false))
        }
        nextItems.put(copy)
    }
    return content.copyJson().apply { put("items", nextItems) }
}

data class TodoDraftItem(
    val id: String = UUID.randomUUID().toString(),
    val text: String,
    val done: Boolean = false,
)

fun sanitizeTodoContent(title: String, items: List<TodoDraftItem>): JSONObject {
    val cleanTitle = title.trim().take(BOARD_TODO_MAX_TITLE)
    val arr = JSONArray()
    items
        .take(BOARD_TODO_MAX_ITEMS)
        .forEach { entry ->
            val text = entry.text.trim().take(BOARD_TODO_MAX_ITEM_TEXT)
            if (text.isNotEmpty()) {
                arr.put(
                    obj(
                        "id" to entry.id.ifBlank { UUID.randomUUID().toString() },
                        "text" to text,
                        "done" to entry.done,
                    )
                )
            }
        }
    return obj("type" to "todo", "title" to cleanTitle, "items" to arr)
}

fun <T> reorderTodoItems(items: List<T>, from: Int, to: Int): List<T> {
    if (from !in items.indices || to !in items.indices || from == to) return items
    val next = items.toMutableList()
    val moved = next.removeAt(from)
    next.add(to, moved)
    return next
}

fun sanitizeSectionTitle(raw: String): String = raw.trim().take(BOARD_SECTION_MAX_TITLE)

fun computeNoteAutoHeight(
    currentFrameH: Double,
    measuredContentHeightDp: Double,
): Double? {
    val clamped = measuredContentHeightDp.coerceIn(80.0, 900.0)
    return if (clamped > currentFrameH + 2.0) boardJsRound(clamped) else null
}

fun computeTodoAutoHeight(
    currentFrameH: Double,
    itemCount: Int,
): Double? {
    // Header + progress + padding + per-item row height
    val estimated = 68.0 + max(1, itemCount) * 32.0
    val target = estimated.coerceIn(100.0, 1200.0)
    return if (target > currentFrameH + 2.0) boardJsRound(target) else null
}

data class BoardPatchHistoryChange(
    val id: String,
    val before: JSONObject,
    val after: JSONObject,
)

sealed class BoardHistoryEntry {
    data class Patch(val changes: List<BoardPatchHistoryChange>) : BoardHistoryEntry()
    data class Add(val ids: List<String>) : BoardHistoryEntry()
    data class Delete(val ids: List<String>) : BoardHistoryEntry()
}

fun recordPatchBefore(item: JSONObject, patch: JSONObject): BoardPatchHistoryChange {
    val before = JSONObject()
    val keys = patch.keys()
    while (keys.hasNext()) {
        val key = keys.next()
        when (key) {
            "style" -> {
                val styleCopy = obj("locked" to false)
                styleCopy.merge(itemStyleObj(item))
                before.put("style", styleCopy)
            }
            "content" -> {
                val contentCopy = itemContentObj(item).copyJson()
                if (contentCopy.s("type") == "note" && !contentCopy.has("html")) {
                    contentCopy.put("html", plainToRichText(contentCopy.s("text")))
                }
                before.put("content", contentCopy)
            }
            "frame" -> before.put("frame", itemBoardFrame(item).toJson())
            "z" -> before.put("z", itemZ(item))
            "linkedActivityId" -> {
                val v =
                    when {
                        item.has("linkedActivityId") -> item.get("linkedActivityId")
                        item.optJSONObject("payload")?.has("linkedActivityId") == true ->
                            item.o("payload").get("linkedActivityId")
                        else -> JSONObject.NULL
                    }
                before.put("linkedActivityId", v ?: JSONObject.NULL)
            }
            else -> before.put(key, item.opt(key) ?: JSONObject.NULL)
        }
    }
    return BoardPatchHistoryChange(id = item.s("id"), before = before, after = patch.copyJson())
}

/** In-memory per-visit undo/redo stack (max 100 steps, cleared on leaving the board). */
class BoardHistoryStack(private val maxSteps: Int = BOARD_MAX_HISTORY) {
    private val undoList = mutableListOf<BoardHistoryEntry>()
    private val redoList = mutableListOf<BoardHistoryEntry>()

    val canUndo: Boolean
        get() = undoList.isNotEmpty()

    val canRedo: Boolean
        get() = redoList.isNotEmpty()

    val undoSize: Int
        get() = undoList.size

    val redoSize: Int
        get() = redoList.size

    fun push(entry: BoardHistoryEntry) {
        if (undoList.size >= maxSteps) {
            val drop = undoList.size - (maxSteps - 1)
            repeat(drop) { undoList.removeAt(0) }
        }
        undoList.add(entry)
        redoList.clear()
    }

    fun undo(): BoardHistoryEntry? {
        if (undoList.isEmpty()) return null
        val entry = undoList.removeAt(undoList.lastIndex)
        redoList.add(entry)
        return entry
    }

    fun redo(): BoardHistoryEntry? {
        if (redoList.isEmpty()) return null
        val entry = redoList.removeAt(redoList.lastIndex)
        undoList.add(entry)
        return entry
    }

    /** Removes a top `Add([id])` entry when an empty brand-new text item is discarded. */
    fun popIfTopAdd(id: String) {
        val top = undoList.lastOrNull() as? BoardHistoryEntry.Add ?: return
        if (top.ids == listOf(id)) {
            undoList.removeAt(undoList.lastIndex)
        }
    }

    fun clear() {
        undoList.clear()
        redoList.clear()
    }
}

/** Port of `BoardRecentDeletions.jsx` filtering rule (skip empty text and unimplemented link/shape). */
fun recentDeletionItems(deletedItems: List<JSONObject>): List<JSONObject> =
    deletedItems.filter { it ->
        val kind = boardItemRenderKind(it)
        if (kind == BoardItemRenderKind.SKIP) return@filter false
        val content = itemContentObj(it)
        !(content.s("type") == "text" && content.s("text").isEmpty())
    }

/** Port of `BoardRecentDeletions.jsx` item title rule. */
fun recentDeletionTitle(item: JSONObject): String {
    val content = itemContentObj(item)
    return when (content.s("type")) {
        "note" -> content.s("text").ifEmpty { richTextToPlain(content.s("html")) }.ifEmpty { "空白便签" }
        "widget" -> "小组件 · ${content.s("kind")}"
        "text" -> content.s("text").ifEmpty { "文本" }
        "emoji" -> "表情 ${content.s("char").ifEmpty { content.s("emoji") }}".trimEnd()
        "image" -> "图片"
        "gallery" -> "笔迹"
        else -> "笔迹"
    }
}

fun boardItemAccessibilityLabel(
    item: JSONObject,
    selected: Boolean,
    snapshot: JSONObject? = null,
): String {
    val content = itemContentObj(item)
    val type = content.s("type")
    val kindLabel =
        when (type) {
            "note" -> "便签"
            "text" -> "文字"
            "emoji" -> "表情"
            "image" -> "图片"
            "gallery" -> "图库"
            "todo" -> "待办"
            "section" -> "分区"
            "stroke" -> if (content.s("tool") == "highlighter") "荧光笔迹" else "画笔笔迹"
            "widget" -> "${widgetDisplayLabel(content.s("kind"))}小组件"
            else -> "白板对象"
        }
    val detail =
        when (type) {
            "note" -> content.s("text").ifEmpty { richTextToPlain(content.s("html")) }.trim().take(30)
            "text" -> content.s("text").trim().take(30)
            "todo" -> content.s("title").ifBlank { "待办" }
            "section" -> content.s("title").ifBlank { "未命名分区" }
            "emoji" -> content.s("char").ifEmpty { content.s("emoji") }
            "image" -> content.s("caption").trim().take(30)
            "widget" ->
                if (snapshot != null) {
                    val m = widgetModel(snapshot, item)
                    when (content.s("kind")) {
                        "activity" -> m.s("title")
                        "day", "route" -> m.s("dayLabel")
                        "place" -> m.s("name")
                        "places" -> "${m.s("title")} ${m.a("stops").length()} 个地点"
                        "countdown" -> "${m.s("label")} ${m.opt("number") ?: ""}${m.s("unit")}".trim()
                        "clock" -> "${m.s("destination")} ${m.s("timeStr")}"
                        "expense" -> "已支付 ${m.s("formattedTotal")}"
                        else -> ""
                    }.take(30)
                } else {
                    ""
                }
            else -> ""
        }
    return buildString {
        append(kindLabel)
        if (detail.isNotEmpty()) append("：").append(detail)
        if (selected) append("，已选中")
        if (itemLocked(item)) append("，已锁定")
    }
}
