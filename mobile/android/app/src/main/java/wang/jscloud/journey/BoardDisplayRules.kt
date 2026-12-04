package wang.jscloud.journey

import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt
import org.json.JSONArray
import org.json.JSONObject

const val DEFAULT_ZOOM = 0.8
const val BOARD_ZOOM_MIN = 0.15
const val BOARD_ZOOM_MAX = 3.0
const val BOARD_ZOOM_STEP = 1.2

const val HL_WIDTH = 16.0
const val HL_OPACITY = 0.45
const val BOARD_THUMB_MAX_PX = 400.0

val GALLERY_RATIOS = listOf("1:1", "3:4", "4:3", "16:9", "9:16", "1:2", "2:1")

val PEN: Map<String, String> =
    linkedMapOf(
        "default" to "var(--ink-default)",
        "accent" to "var(--ink-accent)",
        "red" to "var(--ink-red)",
        "orange" to "var(--ink-orange)",
        "blue" to "var(--ink-blue)",
        "purple" to "var(--ink-purple)",
    )

val HL: Map<String, String> =
    linkedMapOf(
        "yellow" to "var(--hl-yellow)",
        "green" to "var(--hl-green)",
        "blue" to "var(--hl-blue)",
        "pink" to "var(--hl-pink)",
    )

val NOTE: Map<String, String> =
    linkedMapOf(
        "yellow" to "var(--note-yellow)",
        "green" to "var(--note-green)",
        "blue" to "var(--note-blue)",
        "pink" to "var(--note-pink)",
        "purple" to "var(--note-purple)",
        "gray" to "var(--note-gray)",
    )

val NOTE_NAMES: Map<String, String> =
    linkedMapOf(
        "yellow" to "暖黄",
        "green" to "薄荷",
        "blue" to "晴空",
        "pink" to "淡粉",
        "purple" to "香芋",
        "gray" to "浅灰",
    )

private val NOTE_ALIASES =
    mapOf(
        "mint" to "green",
        "sky" to "blue",
        "lavender" to "purple",
        "orange" to "yellow",
    )

private val MAP_CARD_VARIANTS =
    listOf(
        "plain" to "圆角卡片",
        "flat" to "扁平",
        "polaroid" to "相纸",
        "outline" to "描边",
    )

val STYLE_VARIANTS: Map<String, List<Pair<String, String>>> =
    linkedMapOf(
        "note" to
            listOf(
                "plain" to "纯色",
                "lined" to "横线",
                "grid" to "方格",
                "kraft" to "牛皮纸",
                "tape" to "胶带",
                "torn" to "撕边",
            ),
        "text" to
            listOf(
                "plain" to "默认",
                "hand" to "手写",
                "marker" to "荧光底",
                "outline" to "描边",
                "label" to "标签",
            ),
        "emoji" to
            listOf(
                "plain" to "原样",
                "sticker" to "贴纸白边",
                "shadow" to "投影",
            ),
        "todo" to
            listOf(
                "plain" to "卡片",
                "paper" to "便签纸",
                "glass" to "玻璃",
            ),
        "section" to
            listOf(
                "plain" to "浅底",
                "dashed" to "虚线框",
                "solid" to "实色标题",
            ),
        "countdown" to
            listOf(
                "plain" to "渐变",
                "flip" to "翻页",
                "calendar" to "日历",
                "ring" to "圆环",
            ),
        "clock" to
            listOf(
                "plain" to "表盘",
                "digital" to "数字",
                "minimal" to "极简",
                "sky" to "天色",
            ),
        "expense" to
            listOf(
                "plain" to "卡片",
                "receipt" to "小票",
                "ring" to "圆环",
                "minimal" to "极简",
            ),
        "place" to MAP_CARD_VARIANTS,
        "places" to MAP_CARD_VARIANTS,
        "route" to MAP_CARD_VARIANTS,
    )

val MAP_STYLES: List<Pair<String, String>> =
    listOf(
        "standard" to "标准",
        "light" to "浅色",
        "dark" to "深色",
        "satellite" to "卫星",
        "sketch" to "手绘",
    )

val IMAGE_FRAMES: List<Pair<String, String>> =
    listOf(
        "none" to "无边框",
        "polaroid" to "拍立得",
        "tape" to "胶带",
        "stamp" to "邮票",
        "circle" to "圆形",
        "card" to "卡片",
        "sticker" to "透明贴纸",
    )

private val GALLERY_ALLOWED_FRAME_IDS = setOf("none", "polaroid", "card", "tape")

val COLORABLE_TYPES = listOf("note", "todo", "section")

val GALLERY_PADDING: Map<String, List<Int>> =
    linkedMapOf(
        "none" to listOf(0, 0, 0, 0),
        "tape" to listOf(0, 0, 0, 0),
        "card" to listOf(6, 6, 6, 6),
        "polaroid" to listOf(8, 8, 30, 8),
    )

val WIDGET_SIZES: Map<String, Pair<Int, Int>> =
    linkedMapOf(
        "S" to (168 to 168),
        "M" to (352 to 168),
        "L" to (352 to 352),
    )

val WIDGET_KINDS: Map<String, List<String>> =
    linkedMapOf(
        "activity" to listOf("S", "M"),
        "day" to listOf("S", "M", "L"),
        "place" to listOf("S", "M"),
        "route" to listOf("M", "L"),
        "countdown" to listOf("S", "M"),
        "clock" to listOf("S", "M"),
        "expense" to listOf("S", "M"),
        "places" to listOf("M", "L"),
    )

val WIDGET_KIND_LABELS: Map<String, String> =
    mapOf(
        "activity" to "日程",
        "day" to "这一天",
        "place" to "地点",
        "places" to "地点分类",
        "route" to "当日路线",
        "countdown" to "倒计时",
        "clock" to "当地时间",
        "expense" to "费用",
    )

/** Content types reserved in docs/server model but not implemented/rendered on web `main` (11 §2). */
val BOARD_UNIMPLEMENTED_TYPES = setOf("link", "shape")

enum class BoardItemRenderKind {
    NOTE,
    TEXT,
    EMOJI,
    IMAGE,
    GALLERY,
    TODO,
    SECTION,
    STROKE,
    WIDGET,
    SKIP,
    UNKNOWN,
}

data class BoardPoint(val x: Double, val y: Double)

data class BoardRect(val x: Double, val y: Double, val w: Double, val h: Double)

data class BoardSize(val w: Double, val h: Double)

data class BoardInsets(
    val left: Double = 0.0,
    val right: Double = 0.0,
    val top: Double = 0.0,
    val bottom: Double = 0.0,
)

data class BoardViewport(val x: Double = 0.0, val y: Double = 0.0, val k: Double = DEFAULT_ZOOM)

data class StrokeLook(val stroke: String, val width: Double, val opacity: Double)

sealed class StrokeCommand {
    data class MoveTo(val x: Double, val y: Double) : StrokeCommand()
    data class RelLineTo(val dx: Double, val dy: Double) : StrokeCommand()
    data class LineTo(val x: Double, val y: Double) : StrokeCommand()
    data class QuadTo(val cx: Double, val cy: Double, val x: Double, val y: Double) : StrokeCommand()
}

data class GalleryImageBox(val width: Double, val height: Double, val left: Double, val top: Double)

private fun jsRound(value: Double): Double = floor(value + 0.5)

private fun formatSvgNumber(value: Double): String {
    if (value == 0.0) return "0"
    if (value.isFinite() && floor(value) == value && abs(value) < 9e15) {
        return value.toLong().toString()
    }
    return value.toString()
}

internal fun JSONObject.d(key: String, default: Double = 0.0): Double {
    val raw = opt(key)
    return if (raw is Number) raw.toDouble().takeIf { it.isFinite() } ?: default else default
}

internal fun JSONObject.dNullable(key: String): Double? {
    val raw = opt(key)
    return if (raw is Number) raw.toDouble().takeIf { it.isFinite() } else null
}

fun itemContentObj(item: JSONObject): JSONObject =
    item.optJSONObject("content") ?: item.optJSONObject("payload")?.optJSONObject("content") ?: JSONObject()

fun itemStyleObj(item: JSONObject): JSONObject =
    item.optJSONObject("style") ?: item.optJSONObject("payload")?.optJSONObject("style") ?: JSONObject()

fun itemFrameObj(item: JSONObject): JSONObject? =
    item.optJSONObject("frame") ?: item.optJSONObject("payload")?.optJSONObject("frame")

fun itemFrameRect(item: JSONObject): BoardRect {
    val f = itemFrameObj(item) ?: return BoardRect(0.0, 0.0, 100.0, 100.0)
    return BoardRect(
        x = f.d("x", 0.0),
        y = f.d("y", 0.0),
        w = f.d("w", 0.0),
        h = f.d("h", 0.0),
    )
}

fun itemZ(item: JSONObject): Double {
    val raw = item.opt("z") ?: item.optJSONObject("payload")?.opt("z")
    return if (raw is Number) raw.toDouble().takeIf { it.isFinite() } ?: 0.0 else 0.0
}

fun itemLocked(item: JSONObject): Boolean {
    val style = itemStyleObj(item)
    return when {
        style.has("locked") && !style.isNull("locked") -> jsTruthy(style.get("locked"))
        item.has("locked") && !item.isNull("locked") -> jsTruthy(item.get("locked"))
        else -> false
    }
}

fun itemStrokePoints(content: JSONObject): List<Pair<Double, Double>> {
    val arr = content.optJSONArray("points") ?: return emptyList()
    val out = ArrayList<Pair<Double, Double>>(arr.length())
    for (i in 0 until arr.length()) {
        val pt = arr.optJSONArray(i) ?: continue
        val x = (pt.opt(0) as? Number)?.toDouble() ?: continue
        val y = (pt.opt(1) as? Number)?.toDouble() ?: continue
        if (x.isFinite() && y.isFinite()) out.add(x to y)
    }
    return out
}

fun boardItemRenderKind(item: JSONObject): BoardItemRenderKind {
    val content = itemContentObj(item)
    val type = content.s("type")
    return when (type) {
        "note" -> BoardItemRenderKind.NOTE
        "text" -> BoardItemRenderKind.TEXT
        "emoji" -> BoardItemRenderKind.EMOJI
        "image" -> BoardItemRenderKind.IMAGE
        "gallery" -> BoardItemRenderKind.GALLERY
        "todo" -> BoardItemRenderKind.TODO
        "section" -> BoardItemRenderKind.SECTION
        "stroke" -> BoardItemRenderKind.STROKE
        "widget" -> BoardItemRenderKind.WIDGET
        in BOARD_UNIMPLEMENTED_TYPES -> BoardItemRenderKind.SKIP
        "" -> if (content.s("kind").isNotEmpty()) BoardItemRenderKind.WIDGET else BoardItemRenderKind.UNKNOWN
        else -> BoardItemRenderKind.UNKNOWN
    }
}

/**
 * Active items in unified z-order (strokes and stickers together), skipping unimplemented web types
 * (`link`, `shape`) without crashing.
 */
fun renderableBoardItems(items: List<JSONObject>): List<JSONObject> =
    sortItemsByZ(items).filter { boardItemRenderKind(it) != BoardItemRenderKind.SKIP }

/** Port of `widgetSize` in `app/src/board-widgets.js`. */
fun widgetSize(item: JSONObject?): String {
    val content = item?.let(::itemContentObj) ?: JSONObject()
    val kind = content.s("kind")
    val allowed = WIDGET_KINDS[kind] ?: listOf("S")
    val curSize = item?.let(::itemStyleObj)?.s("size").orEmpty()
    return if (curSize in allowed) curSize else allowed.first()
}

fun widgetDisplayLabel(kind: String): String = WIDGET_KIND_LABELS[kind] ?: "未知小组件"

fun toWorld(screenPoint: BoardPoint, view: BoardViewport): BoardPoint =
    BoardPoint(
        x = (screenPoint.x - view.x) / view.k,
        y = (screenPoint.y - view.y) / view.k,
    )

fun toScreen(worldPoint: BoardPoint, view: BoardViewport): BoardPoint =
    BoardPoint(
        x = worldPoint.x * view.k + view.x,
        y = worldPoint.y * view.k + view.y,
    )

/** Port of `contentBounds` in `app/src/board.js`. */
fun contentBounds(items: List<JSONObject>): BoardRect? {
    val activeItems = items.filter { it.s("state") != "deleted" }
    if (activeItems.isEmpty()) return null
    var minX = Double.POSITIVE_INFINITY
    var minY = Double.POSITIVE_INFINITY
    var maxX = Double.NEGATIVE_INFINITY
    var maxY = Double.NEGATIVE_INFINITY
    for (it in activeItems) {
        val f = itemFrameRect(it)
        minX = min(minX, f.x)
        minY = min(minY, f.y)
        maxX = max(maxX, f.x + f.w)
        maxY = max(maxY, f.y + f.h)
    }
    return BoardRect(x = minX, y = minY, w = maxX - minX, h = maxY - minY)
}

/** Port of `center` in `app/src/board.js`. */
fun center(
    items: List<JSONObject>,
    viewport: BoardSize = BoardSize(1200.0, 800.0),
    insets: BoardInsets = BoardInsets(),
    maxK: Double = 1.0,
): BoardViewport {
    val vw = max(100.0, viewport.w - insets.left - insets.right)
    val vh = max(100.0, viewport.h - insets.top - insets.bottom)
    val bounds = contentBounds(items)
    if (bounds == null || bounds.w == 0.0 || bounds.h == 0.0) {
        return BoardViewport(
            x = insets.left + vw / 2.0 - 200.0,
            y = insets.top + vh / 2.0 - 150.0,
            k = DEFAULT_ZOOM,
        )
    }
    val pad = if (vw < 640.0) 32.0 else 90.0
    val topPad = 70.0
    val bottomPad = 140.0
    val availW = max(100.0, vw - pad * 2.0)
    val availH = max(100.0, vh - topPad - bottomPad)
    val k = min(maxK, max(0.2, min(availW / bounds.w, availH / bounds.h)))
    val cx = bounds.x + bounds.w / 2.0
    val cy = bounds.y + bounds.h / 2.0
    return BoardViewport(
        x = insets.left + vw / 2.0 - cx * k,
        y = insets.top + topPad + (vh - topPad - bottomPad) / 2.0 - cy * k,
        k = k,
    )
}

/** Port of `visibleArea` in `app/src/board.js`. */
fun visibleArea(stage: BoardSize, insets: BoardInsets = BoardInsets()): BoardRect =
    BoardRect(
        x = insets.left,
        y = insets.top,
        w = max(0.0, stage.w - insets.left - insets.right),
        h = max(0.0, stage.h - insets.top - insets.bottom),
    )

/** Port of `topZ` in `app/src/board.js`. */
fun topZ(items: List<JSONObject>): Double {
    val activeItems = items.filter { it.s("state") != "deleted" }
    if (activeItems.isEmpty()) return 1.0
    return max(0.0, activeItems.maxOf(::itemZ)) + 1.0
}

/** Port of `bottomZ` in `app/src/board.js`. */
fun bottomZ(items: List<JSONObject>): Double {
    val activeItems = items.filter { it.s("state") != "deleted" }
    if (activeItems.isEmpty()) return 0.0
    return min(0.0, activeItems.minOf(::itemZ)) - 1.0
}

/** Port of `noteColor` in `app/src/board.js`. */
fun noteColor(color: String?): String {
    val mapped = NOTE_ALIASES[color] ?: color
    return if (mapped != null && NOTE.containsKey(mapped)) mapped else "yellow"
}

/** Port of `strokeLook` in `app/src/board.js`. */
fun strokeLook(tool: String?, color: String?, size: Double?): StrokeLook =
    if (tool == "highlighter") {
        StrokeLook(
            stroke = HL[color] ?: HL.getValue("yellow"),
            width = HL_WIDTH,
            opacity = HL_OPACITY,
        )
    } else {
        StrokeLook(
            stroke = PEN[color] ?: PEN.getValue("default"),
            width = size ?: 4.0,
            opacity = 1.0,
        )
    }

/**
 * Port of `pathD` in `app/src/board.js` as structured path commands so Compose drawing and
 * SVG-path serialization share the exact same curve geometry.
 */
fun strokeCommands(points: List<Pair<Double, Double>>): List<StrokeCommand> {
    if (points.isEmpty()) return emptyList()
    if (points.size == 1) {
        return listOf(
            StrokeCommand.MoveTo(points[0].first, points[0].second),
            StrokeCommand.RelLineTo(0.01, 0.0),
        )
    }
    if (points.size == 2) {
        return listOf(
            StrokeCommand.MoveTo(points[0].first, points[0].second),
            StrokeCommand.LineTo(points[1].first, points[1].second),
        )
    }
    val commands = ArrayList<StrokeCommand>(points.size + 1)
    commands.add(StrokeCommand.MoveTo(points[0].first, points[0].second))
    for (i in 1 until points.size - 1) {
        val mx = (points[i].first + points[i + 1].first) / 2.0
        val my = (points[i].second + points[i + 1].second) / 2.0
        commands.add(StrokeCommand.QuadTo(points[i].first, points[i].second, mx, my))
    }
    val last = points.last()
    commands.add(StrokeCommand.LineTo(last.first, last.second))
    return commands
}

fun serializeStrokeCommands(commands: List<StrokeCommand>): String {
    if (commands.isEmpty()) return ""
    return buildString {
        for (cmd in commands) {
            when (cmd) {
                is StrokeCommand.MoveTo ->
                    append('M').append(formatSvgNumber(cmd.x)).append(' ').append(formatSvgNumber(cmd.y))
                is StrokeCommand.RelLineTo ->
                    append('l').append(formatSvgNumber(cmd.dx)).append(' ').append(formatSvgNumber(cmd.dy))
                is StrokeCommand.LineTo ->
                    append('L').append(formatSvgNumber(cmd.x)).append(' ').append(formatSvgNumber(cmd.y))
                is StrokeCommand.QuadTo ->
                    append('Q')
                        .append(formatSvgNumber(cmd.cx))
                        .append(' ')
                        .append(formatSvgNumber(cmd.cy))
                        .append(' ')
                        .append(formatSvgNumber(cmd.x))
                        .append(' ')
                        .append(formatSvgNumber(cmd.y))
            }
        }
    }
}

fun pathD(points: List<Pair<Double, Double>>): String = serializeStrokeCommands(strokeCommands(points))

/** Port of `framesFor` in `app/src/board.js`. */
fun framesFor(item: JSONObject?): List<Pair<String, String>>? {
    val type = item?.let(::itemContentObj)?.s("type") ?: return null
    return when (type) {
        "image" -> IMAGE_FRAMES
        "gallery" -> IMAGE_FRAMES.filter { it.first in GALLERY_ALLOWED_FRAME_IDS }
        else -> null
    }
}

/** Port of `variantsFor` in `app/src/board.js`. */
fun variantsFor(item: JSONObject?): List<Pair<String, String>>? {
    val content = item?.let(::itemContentObj) ?: return null
    val type = content.s("type")
    if (type.isEmpty()) return null
    val key = if (type == "widget") content.s("kind") else type
    return STYLE_VARIANTS[key]
}

/** Port of `ratioValue` in `app/src/board.js`. */
fun ratioValue(ratio: String? = "1:1"): Double {
    val parts = (ratio ?: "1:1").split(':')
    if (parts.size < 2) return 1.0
    val a = parts[0].toDoubleOrNull() ?: return 1.0
    val b = parts[1].toDoubleOrNull() ?: return 1.0
    return if (a > 0.0 && b > 0.0) a / b else 1.0
}

/** Port of `galleryFrameSize` in `app/src/board.js`. */
fun galleryFrameSize(w: Double, ratio: String?, frameStyle: String? = "none"): BoardSize {
    val pad = GALLERY_PADDING[frameStyle] ?: GALLERY_PADDING.getValue("none")
    val pt = pad[0]
    val pr = pad[1]
    val pb = pad[2]
    val pl = pad[3]
    val inner = max(40.0, w - pl - pr)
    return BoardSize(w = jsRound(w), h = jsRound(inner / ratioValue(ratio) + pt + pb))
}

/** Port of `itemRotation` in `app/src/board.js`. */
fun itemRotation(item: JSONObject?): Double {
    if (item == null) return 0.0
    val r = itemFrameObj(item)?.dNullable("rotation") ?: 0.0
    if (r != 0.0) return r
    return itemStyleObj(item).dNullable("tilt") ?: 0.0
}

/** Port of `galleryImageBox` in `app/src/components/BoardRichItems.jsx`. */
fun galleryImageBox(
    imgW: Double,
    imgH: Double,
    cropX: Double,
    cropY: Double,
    cropZoom: Double,
    w: Double,
    h: Double,
): GalleryImageBox {
    val iw = if (imgW != 0.0) imgW else 1.0
    val ih = if (imgH != 0.0) imgH else 1.0
    val z = if (cropZoom != 0.0) cropZoom else 1.0
    val s = max(w / iw, h / ih) * z
    val dw = iw * s
    val dh = ih * s
    return GalleryImageBox(
        width = dw,
        height = dh,
        left = (w - dw) / 2.0 - (cropX * (dw - w)) / 2.0,
        top = (h - dh) / 2.0 - (cropY * (dh - h)) / 2.0,
    )
}

/** Zoom around screen point `(sx, sy)` keeping the underlying world coordinate anchored. */
fun zoomAround(
    view: BoardViewport,
    factor: Double,
    screenX: Double,
    screenY: Double,
    minK: Double = BOARD_ZOOM_MIN,
    maxK: Double = BOARD_ZOOM_MAX,
): BoardViewport {
    val nextK = (view.k * factor).coerceIn(minK, maxK)
    val world = toWorld(BoardPoint(screenX, screenY), view)
    return BoardViewport(
        x = screenX - world.x * nextK,
        y = screenY - world.y * nextK,
        k = nextK,
    )
}

fun zoomTo(
    view: BoardViewport,
    targetK: Double,
    screenX: Double,
    screenY: Double,
    minK: Double = BOARD_ZOOM_MIN,
    maxK: Double = BOARD_ZOOM_MAX,
): BoardViewport {
    val safeK = targetK.coerceIn(minK, maxK)
    val factor = if (view.k > 0.0) safeK / view.k else 1.0
    return zoomAround(view, factor, screenX, screenY, minK, maxK)
}

fun applyTransformGesture(
    view: BoardViewport,
    centroid: BoardPoint,
    pan: BoardPoint,
    zoomFactor: Double,
    minK: Double = BOARD_ZOOM_MIN,
    maxK: Double = BOARD_ZOOM_MAX,
): BoardViewport {
    val prevCenter = BoardPoint(centroid.x - pan.x, centroid.y - pan.y)
    val worldUnderCentroid = toWorld(prevCenter, view)
    val nextK = (view.k * zoomFactor).coerceIn(minK, maxK)
    return BoardViewport(
        x = centroid.x - worldUnderCentroid.x * nextK,
        y = centroid.y - worldUnderCentroid.y * nextK,
        k = nextK,
    )
}

/** Unified z-order sort across all active objects (pen/highlighter strokes and stickers share z). */
fun sortItemsByZ(items: List<JSONObject>): List<JSONObject> =
    items
        .filter { it.s("state") != "deleted" }
        .withIndex()
        .sortedWith(compareBy<IndexedValue<JSONObject>> { itemZ(it.value) }.thenBy { it.index })
        .map { it.value }

private fun rotatedFrameBounds(frame: BoardRect, rotationDeg: Double): BoardRect {
    if (rotationDeg == 0.0) return frame
    val rad = Math.toRadians(rotationDeg)
    val cosA = abs(cos(rad))
    val sinA = abs(sin(rad))
    val bw = frame.w * cosA + frame.h * sinA
    val bh = frame.w * sinA + frame.h * cosA
    val cx = frame.x + frame.w / 2.0
    val cy = frame.y + frame.h / 2.0
    return BoardRect(x = cx - bw / 2.0, y = cy - bh / 2.0, w = bw, h = bh)
}

/** Viewport culling with 200 world-unit margin (mirrors `visibleItems` in `Board.jsx`). */
fun filterVisibleItems(
    items: List<JSONObject>,
    view: BoardViewport,
    stage: BoardSize,
    margin: Double = 200.0,
): List<JSONObject> {
    if (stage.w <= 0.0 || stage.h <= 0.0 || view.k <= 0.0) return items
    val minX = -view.x / view.k - margin
    val minY = -view.y / view.k - margin
    val maxX = (stage.w - view.x) / view.k + margin
    val maxY = (stage.h - view.y) / view.k + margin
    return items.filter { it ->
        val raw = itemFrameRect(it)
        val rot = itemRotation(it)
        val box = rotatedFrameBounds(raw, rot)
        // Sections have an external title tab above the top edge (scaled up when zoomed out).
        val titleScale = max(1.0, 0.75 / view.k)
        val extraTop =
            if (boardItemRenderKind(it) == BoardItemRenderKind.SECTION) max(48.0, 6.0 + 30.0 * titleScale)
            else 0.0
        box.x + box.w >= minX && box.x <= maxX && box.y + box.h >= minY && (box.y - extraTop) <= maxY
    }
}

fun isGifContent(mime: String?, animated: Boolean): Boolean =
    animated || mime.equals("image/gif", ignoreCase = true)

fun chooseImageAssetVariant(
    worldW: Double,
    worldH: Double,
    zoom: Double,
    isGif: Boolean,
    shouldPlayGif: Boolean,
    density: Double = 1.0,
): String {
    if (isGif) {
        return if (shouldPlayGif) "full" else "thumb"
    }
    val maxPhysicalPx = max(worldW, worldH) * zoom * density.coerceAtLeast(1.0)
    return if (maxPhysicalPx <= BOARD_THUMB_MAX_PX) "thumb" else "full"
}

/**
 * Selects up to 12 GIF items eligible for playback / manual play control (2026-12-03 ruling):
 * - galleries inspect ONLY the currently displayed photo (`galleryIndices[id] ?: 0`)
 * - item must be in viewport and screen width >= 48dp
 * - sorted by distance to viewport center, capped at [maxConcurrent] (default 12).
 */
fun selectEligibleGifIds(
    visibleItems: List<JSONObject>,
    view: BoardViewport,
    stage: BoardSize,
    galleryIndices: Map<String, Int> = emptyMap(),
    maxConcurrent: Int = 12,
): Set<String> {
    if (stage.w <= 0.0 || stage.h <= 0.0 || view.k <= 0.0) return emptySet()
    val centerX = stage.w / 2.0
    val centerY = stage.h / 2.0
    data class Candidate(val id: String, val distSq: Double)

    val candidates = ArrayList<Candidate>()
    for (it in visibleItems) {
        val id = it.s("id")
        if (id.isEmpty()) continue
        val content = itemContentObj(it)
        val kind = boardItemRenderKind(it)
        val hasGif =
            when (kind) {
                BoardItemRenderKind.IMAGE ->
                    isGifContent(content.s("mime"), content.optBoolean("animated", false))
                BoardItemRenderKind.GALLERY -> {
                    val images = content.a("images").rows()
                    if (images.isEmpty()) false
                    else {
                        val rawIdx = galleryIndices[id] ?: 0
                        val idx = ((rawIdx % images.size) + images.size) % images.size
                        val current = images[idx]
                        isGifContent(current.s("mime"), current.optBoolean("animated", false))
                    }
                }
                else -> false
            }
        if (!hasGif) continue

        val f = itemFrameRect(it)
        val screenW = f.w * view.k
        if (screenW < 48.0) continue
        val box = rotatedFrameBounds(f, itemRotation(it))
        val sx = box.x * view.k + view.x
        val sy = box.y * view.k + view.y
        val sw = box.w * view.k
        val sh = box.h * view.k
        val inViewport = sx + sw >= 0.0 && sx <= stage.w && sy + sh >= 0.0 && sy <= stage.h
        if (!inViewport) continue
        val cx = sx + sw / 2.0
        val cy = sy + sh / 2.0
        val dx = cx - centerX
        val dy = cy - centerY
        candidates.add(Candidate(id, dx * dx + dy * dy))
    }

    return candidates
        .sortedBy { sqrt(it.distSq) }
        .take(maxConcurrent)
        .mapTo(LinkedHashSet()) { it.id }
}

/**
 * Selects up to 12 GIF items to animate simultaneously (docs/设计文档/10-白板.md §3.2 + 2026-12-03 ruling):
 * - only items returned by [selectEligibleGifIds] can animate or show the reduced-motion play button
 * - when [reducedMotion] is enabled, only eligible items in [manualPlayIds] animate.
 */
fun selectPlayingGifIds(
    visibleItems: List<JSONObject>,
    view: BoardViewport,
    stage: BoardSize,
    reducedMotion: Boolean,
    manualPlayIds: Set<String> = emptySet(),
    maxConcurrent: Int = 12,
    galleryIndices: Map<String, Int> = emptyMap(),
): Set<String> {
    val eligible =
        selectEligibleGifIds(
            visibleItems = visibleItems,
            view = view,
            stage = stage,
            galleryIndices = galleryIndices,
            maxConcurrent = maxConcurrent,
        )
    if (!reducedMotion) return eligible
    return eligible.filterTo(LinkedHashSet()) { it in manualPlayIds }
}

/** Scaled layout bounds for text stickers so rotation pivots around the scaled center (BoardItem.jsx:69-77). */
fun scaledTextBoxSize(
    unscaledW: Double,
    unscaledH: Double,
    scale: Double,
    autoWidth: Boolean,
    frameW: Double,
): BoardSize {
    val safeScale = if (scale.isFinite() && scale > 0.0) scale else 1.0
    val w =
        if (autoWidth) max(24.0, ceil(unscaledW * safeScale))
        else max(24.0, frameW)
    val h = max(20.0, ceil(unscaledH * safeScale))
    return BoardSize(w = w, h = h)
}

data class SectionVisualMetrics(
    val cornerRadiusDp: Double,
    val borderWidthDp: Double,
    val dashOnDp: Double,
    val dashOffDp: Double,
    val titleScale: Double,
    val titleMaxWidthDp: Double,
)

/** Zoom-compensated border, corner radius, and title tab metrics matching web `board.css:3008-3086`. */
fun sectionVisualMetrics(frameW: Double, zoom: Double, dashed: Boolean): SectionVisualMetrics {
    val safeZoom = if (zoom.isFinite() && zoom > 0.0) max(BOARD_ZOOM_MIN, zoom) else 1.0
    val invZoom = 1.0 / safeZoom
    return SectionVisualMetrics(
        cornerRadiusDp = 18.0 * min(1.0, invZoom),
        borderWidthDp = (if (dashed) 2.0 else 1.5) * invZoom,
        dashOnDp = 6.0 * invZoom,
        dashOffDp = 4.0 * invZoom,
        titleScale = max(1.0, 0.75 * invZoom),
        titleMaxWidthDp = max(240.0, frameW * 0.6),
    )
}

data class BoardDotGridSpec(
    val sparse: Boolean,
    val stepDp: Double,
    val firstX: Double,
    val firstY: Double,
    val radiusDp: Double,
    val alpha: Float,
)

/** Dot pattern centered in each grid cell to match CSS `radial-gradient` in `board.css:43-57`. */
fun boardDotGridSpec(view: BoardViewport): BoardDotGridSpec {
    val sparse = view.k < 0.4
    val stepDp = (if (sparse) 48.0 else 24.0) * view.k
    fun firstCenter(offset: Double): Double {
        if (stepDp <= 0.0) return 0.0
        val shifted = offset + stepDp / 2.0
        return ((shifted % stepDp) + stepDp) % stepDp
    }
    return BoardDotGridSpec(
        sparse = sparse,
        stepDp = stepDp,
        firstX = firstCenter(view.x),
        firstY = firstCenter(view.y),
        radiusDp = if (sparse) 1.0 else 1.2,
        alpha = if (sparse) 0.10f else 0.18f,
    )
}

fun lockBadgeScale(zoom: Double): Double {
    val safeZoom = if (zoom.isFinite() && zoom > 0.0) max(BOARD_ZOOM_MIN, zoom) else 1.0
    return 1.0 / safeZoom
}

fun resolveGifRepeatCount(decodedRepeatCount: Int, oneShot: Boolean): Int =
    if (oneShot) 0 else decodedRepeatCount

fun textOutlineStrokePx(baseFontSizeDp: Float, density: Float): Float =
    baseFontSizeDp * 0.22f * density.coerceAtLeast(1f)

/** Port of `parseBoardViewport` from saved journey context JSON. */
fun parseBoardViewport(json: JSONObject?): BoardViewport? {
    if (json == null) return null
    val k = json.dNullable("k") ?: return null
    if (!k.isFinite() || k <= 0.0) return null
    return BoardViewport(
        x = json.d("x", 0.0),
        y = json.d("y", 0.0),
        k = k.coerceIn(BOARD_ZOOM_MIN, BOARD_ZOOM_MAX),
    )
}
