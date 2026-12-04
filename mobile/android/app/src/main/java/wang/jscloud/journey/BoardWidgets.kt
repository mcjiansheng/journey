package wang.jscloud.journey

import java.math.BigDecimal
import java.text.DecimalFormat
import java.text.DecimalFormatSymbols
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.temporal.ChronoUnit
import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.log2
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import org.json.JSONArray
import org.json.JSONObject

const val UNSORTED_KEY = "unsorted"
private const val WEB_MERCATOR_TILE_PX = 256.0

val MAP_WIDGET_KINDS = setOf("place", "places", "route")

val WIDGET_OPEN_LABELS: Map<String, String> =
    mapOf(
        "place" to "在地图查看",
        "places" to "在地图查看",
        "activity" to "在行程中查看",
        "day" to "在行程中查看",
        "route" to "在行程中查看",
        "expense" to "打开账本",
    )

private val WIDGET_MODE_NAMES: Map<String, String> =
    mapOf(
        "walking" to "步行",
        "driving" to "驾车",
        "bicycling" to "骑行",
        "transit" to "公共交通",
    )

private val WEEKDAYS_ZH = arrayOf("周日", "周一", "周二", "周三", "周四", "周五", "周六")

val WIDGET_MARK_PATHS: Map<String, String> =
    linkedMapOf(
        "circle" to "M12 3a9 9 0 1 0 0 18 9 9 0 0 0 0-18Z",
        "triangle" to "M12 3 22 21H2Z",
        "square" to "M5 3h14a2 2 0 0 1 2 2v14a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2V5a2 2 0 0 1 2-2Z",
        "diamond" to "m12 2 10 10-10 10L2 12Z",
        "hexagon" to "m12 2 9 5v10l-9 5-9-5V7Z",
        "star" to "m12 2 3.1 6.3L22 9.3l-5 4.9 1.2 6.9L12 17.8l-6.2 3.3L7 14.2 2 9.3l6.9-1Z",
        "heart" to "M12 21 3.2 12.2A5.6 5.6 0 0 1 12 5.4a5.6 5.6 0 0 1 8.8 6.8Z",
        "flag" to "M4 2h2v1c5-3 8 4 15 0v12c-7 4-10-3-15 0v7H4Z",
    )

data class GeoView(val lng: Double, val lat: Double, val zoom: Int)

data class GeoTile(
    val x: Int,
    val y: Int,
    val z: Int,
    val left: Int,
    val top: Int,
    val size: Double,
)

enum class MapSketchMode {
    STATIC,
    TILES,
    SKETCH,
}

data class SketchBlockRect(val x: String, val y: String, val w: String, val h: String)

data class SketchRoadLine(val x1: String, val y1: String, val x2: String, val y2: String)

data class SketchMajorRoad(val x1: String, val y1: String, val cx: String, val cy: String, val x2: String, val y2: String)

data class MapSketchDrawing(
    val w: Double,
    val h: Double,
    val angleDeg: Double,
    val blocks: List<SketchBlockRect>,
    val parkX: String,
    val parkY: String,
    val waterStartY: String,
    val waterC1X: String,
    val waterSpan1X: String,
    val waterSpan3X: String,
    val waterStrokeWidth: String,
    val minorRoads: List<SketchRoadLine>,
    val majorHorizontal: SketchMajorRoad,
    val majorVertical: SketchMajorRoad,
)

fun isMapWidget(item: JSONObject?): Boolean {
    val content = item?.let(::itemContentObj) ?: return false
    return content.s("type") == "widget" && content.s("kind") in MAP_WIDGET_KINDS
}

private fun clamp(v: Double, lo: Double, hi: Double): Double = min(hi, max(lo, v))

private fun fixed0(v: Double): String = String.format(Locale.US, "%.0f", v)

private fun fixed1(v: Double): String = String.format(Locale.US, "%.1f", v)

private fun fixed6(v: Double): String = String.format(Locale.US, "%.6f", v)

/** Port of `project(stops, box)` in `app/src/board.js`. */
fun project(stops: List<Pair<Double, Double>>, box: BoardRect): List<Pair<Double, Double>> {
    if (stops.isEmpty()) return emptyList()
    if (stops.size == 1) {
        return listOf((box.x + box.w / 2.0) to (box.y + box.h / 2.0))
    }
    val avgLat = stops.sumOf { it.second } / stops.size
    val k = cos((avgLat * PI) / 180.0)
    val xy = stops.map { (lng, lat) -> (lng * k) to -lat }
    val x0 = xy.minOf { it.first }
    val x1 = xy.maxOf { it.first }
    val y0 = xy.minOf { it.second }
    val y1 = xy.maxOf { it.second }
    val spanX = x1 - x0
    val spanY = y1 - y0
    val scX = if (spanX > 0.000001) box.w / spanX else Double.POSITIVE_INFINITY
    val scY = if (spanY > 0.000001) box.h / spanY else Double.POSITIVE_INFINITY
    val sc = min(scX, scY)
    val s = if (sc.isFinite()) sc else 0.0
    val midX = (x0 + x1) / 2.0
    val midY = (y0 + y1) / 2.0
    return xy.map { (x, y) ->
        (box.x + box.w / 2.0 + (x - midX) * s) to (box.y + box.h / 2.0 + (y - midY) * s)
    }
}

/** Port of `hourOf(activity)` in `app/src/board.js`. */
fun hourOf(activity: JSONObject?): Double? {
    if (activity == null) return null
    val time = activity.optJSONObject("time") ?: return null
    if (time.s("mode") == "precise" && !time.isNull("start")) {
        val start = time.s("start")
        if (start.isNotEmpty()) {
            val parts = start.split(':')
            val h = parts.getOrNull(0)?.toDoubleOrNull() ?: return null
            val m = parts.getOrNull(1)?.toDoubleOrNull() ?: return null
            return h + m / 60.0
        }
    }
    return when (time.s("period")) {
        "morning" -> 9.5
        "afternoon" -> 15.0
        "evening" -> 20.0
        else -> null
    }
}

/** Port of `sky(h)` in `app/src/board.js`. */
fun sky(h: Double?): JSONObject {
    if (h == null || !h.isFinite()) {
        return obj(
            "a" to "var(--widget-brand-a)",
            "b" to "var(--widget-brand-b)",
            "orb" to "#ffffff",
            "c" to "#9fb3c8",
            "x" to 78,
            "y" to 26,
            "none" to true,
            "night" to false,
        )
    }
    val day = clamp((h - 6.0) / 12.0, 0.0, 1.0)
    val x = 68.0 + 20.0 * day
    val y = 26.0 - 12.0 * sin(day * PI)
    return when {
        h < 5.0 || h >= 21.0 ->
            obj("a" to "#232a5c", "b" to "#0a0e24", "orb" to "#e8ecff", "c" to "#b79cf0", "x" to 74, "y" to 24, "night" to true)
        h < 8.0 ->
            obj("a" to "#a16748", "b" to "#6d5aa8", "orb" to "#fff1c9", "c" to "#ffb86b", "x" to x, "y" to y, "night" to false)
        h < 11.0 ->
            obj("a" to "#3a7ba4", "b" to "#2c6fbe", "orb" to "#fff6cf", "c" to "#ffcf5c", "x" to x, "y" to y, "night" to false)
        h < 14.0 ->
            obj("a" to "#3d92e2", "b" to "#1f5fb4", "orb" to "#fffbe0", "c" to "#5cc0ff", "x" to x, "y" to y, "night" to false)
        h < 17.0 ->
            obj("a" to "#2f7abc", "b" to "#9c6938", "orb" to "#ffe9a8", "c" to "#6fd0c0", "x" to x, "y" to y, "night" to false)
        h < 19.5 ->
            obj("a" to "#b45d40", "b" to "#5d438c", "orb" to "#ffd9a0", "c" to "#ff8a65", "x" to x, "y" to y, "night" to false)
        else ->
            obj("a" to "#453f86", "b" to "#151a42", "orb" to "#eef0ff", "c" to "#b79cf0", "x" to 72, "y" to 26, "night" to true)
    }
}

/** Generates deterministic sketch geometry matching `mapSvg(seed, w, h)` in `app/src/board.js`. */
fun generateMapSketchDrawing(seed: String, w: Double, h: Double): MapSketchDrawing {
    var state = 0u
    for (ch in seed) {
        state = state * 31u + ch.code.toUInt()
    }
    fun nextRand(): Double {
        state = state * 1664525u + 1013904223u
        return state.toDouble() / 4294967296.0
    }

    val ang = (nextRand() - 0.5) * 36.0
    val cx = w / 2.0
    val cy = h / 2.0
    val radius = max(w, h)

    val blocks = ArrayList<SketchBlockRect>(9)
    for (i in 0 until 9) {
        blocks.add(
            SketchBlockRect(
                x = fixed0(nextRand() * w * 1.2 - w * 0.1),
                y = fixed0(nextRand() * h * 1.2 - h * 0.1),
                w = fixed0(26.0 + nextRand() * 40.0),
                h = fixed0(20.0 + nextRand() * 34.0),
            )
        )
    }
    val py = h * (0.15 + nextRand() * 0.2)
    val px = w * (0.55 + nextRand() * 0.25)
    val waterY = h * (0.62 + nextRand() * 0.2)
    val waterWidth = 16.0 + nextRand() * 10.0

    val minorRoads = mutableListOf<SketchRoadLine>()
    var gx = -radius
    while (gx < radius * 2.0) {
        val x1 = fixed0(gx)
        val x2 = fixed0(gx + (nextRand() - 0.5) * 20.0)
        minorRoads.add(SketchRoadLine(x1, fixed0(-radius), x2, fixed0(radius * 2.0)))
        gx += 24.0 + nextRand() * 16.0
    }
    var gy = -radius
    while (gy < radius * 2.0) {
        val y1 = fixed0(gy)
        val y2 = fixed0(gy + (nextRand() - 0.5) * 20.0)
        minorRoads.add(SketchRoadLine(fixed0(-radius), y1, fixed0(radius * 2.0), y2))
        gy += 26.0 + nextRand() * 18.0
    }

    val majH =
        SketchMajorRoad(
            x1 = fixed0(-radius),
            y1 = fixed0(h * (0.3 + nextRand() * 0.2)),
            cx = fixed0(cx),
            cy = fixed0(h * (0.1 + nextRand() * 0.5)),
            x2 = fixed0(radius * 2.0),
            y2 = fixed0(h * (0.4 + nextRand() * 0.2)),
        )
    val majV =
        SketchMajorRoad(
            x1 = fixed0(w * (0.25 + nextRand() * 0.2)),
            y1 = fixed0(-radius),
            cx = fixed0(w * (0.2 + nextRand() * 0.4)),
            cy = fixed0(cy),
            x2 = fixed0(w * (0.4 + nextRand() * 0.3)),
            y2 = fixed0(radius * 2.0),
        )

    return MapSketchDrawing(
        w = w,
        h = h,
        angleDeg = ang,
        blocks = blocks,
        parkX = fixed0(px),
        parkY = fixed0(py),
        waterStartY = fixed0(waterY),
        waterC1X = fixed0(-radius),
        waterSpan1X = fixed0(radius * 0.6),
        waterSpan3X = fixed0(radius * 0.9),
        waterStrokeWidth = fixed0(waterWidth),
        minorRoads = minorRoads,
        majorHorizontal = majH,
        majorVertical = majV,
    )
}

/** Port of `mapSvg(seed, w, h)` in `app/src/board.js`. */
fun mapSvg(seed: String, w: Double, h: Double): String {
    val d = generateMapSketchDrawing(seed, w, h)
    val rStr = fixed0(max(w, h))
    val negR = fixed0(-max(w, h))
    val r2Str = fixed0(max(w, h) * 2.0)
    val r3Str = fixed0(max(w, h) * 3.0)
    val wNum = formatSvgDim(w)
    val hNum = formatSvgDim(h)
    val cxStr = formatSvgDim(w / 2.0)
    val cyStr = formatSvgDim(h / 2.0)
    val sb = StringBuilder()
    sb.append("<svg class=\"map-bg\" viewBox=\"0 0 ").append(wNum).append(' ').append(hNum)
        .append("\" preserveAspectRatio=\"xMidYMid slice\">")
        .append("<rect width=\"").append(wNum).append("\" height=\"").append(hNum)
        .append("\" fill=\"var(--map-land)\"/><g transform=\"rotate(")
        .append(fixed1(d.angleDeg)).append(' ').append(cxStr).append(' ').append(cyStr).append(")\">")
    for (b in d.blocks) {
        sb.append("<rect x=\"").append(b.x).append("\" y=\"").append(b.y)
            .append("\" width=\"").append(b.w).append("\" height=\"").append(b.h)
            .append("\" rx=\"5\" fill=\"var(--map-block)\"/>")
    }
    sb.append("<path d=\"M").append(d.parkX).append(' ').append(d.parkY)
        .append("c20-14 44-6 50 12s-10 34-30 34-36-30-20-46Z\" fill=\"var(--map-park)\"/>")
        .append("<path d=\"M").append(negR).append(' ').append(d.waterStartY)
        .append('c').append(d.waterSpan1X).append("-30 ").append(d.waterSpan3X).append(" 34 ")
        .append(r3Str).append("-10\" stroke=\"var(--map-water)\" stroke-width=\"")
        .append(d.waterStrokeWidth).append("\" fill=\"none\" stroke-linecap=\"round\"/>")
    for (road in d.minorRoads) {
        sb.append("<path d=\"M").append(road.x1).append(' ').append(road.y1)
            .append('L').append(road.x2).append(' ').append(road.y2)
            .append("\" stroke=\"var(--map-road)\" stroke-width=\"3\"/>")
    }
    sb.append("<path d=\"M").append(d.majorHorizontal.x1).append(' ').append(d.majorHorizontal.y1)
        .append('Q').append(d.majorHorizontal.cx).append(' ').append(d.majorHorizontal.cy)
        .append(' ').append(d.majorHorizontal.x2).append(' ').append(d.majorHorizontal.y2)
        .append("\" stroke=\"var(--map-major)\" stroke-width=\"6\" fill=\"none\"/>")
        .append("<path d=\"M").append(d.majorVertical.x1).append(' ').append(d.majorVertical.y1)
        .append('Q').append(d.majorVertical.cx).append(' ').append(d.majorVertical.cy)
        .append(' ').append(d.majorVertical.x2).append(' ').append(d.majorVertical.y2)
        .append("\" stroke=\"var(--map-major)\" stroke-width=\"6\" fill=\"none\"/></g></svg>")
    return sb.toString()
}

private fun formatSvgDim(v: Double): String =
    if (v.isFinite() && floor(v) == v && abs(v) < 9e15) v.toLong().toString() else v.toString()

private fun mercX(lng: Double): Double = (lng + 180.0) / 360.0

private fun mercY(lat: Double): Double {
    val s = sin((clamp(lat, -85.0, 85.0) * PI) / 180.0)
    return 0.5 - ln((1.0 + s) / (1.0 - s)) / (4.0 * PI)
}

private fun invX(x: Double): Double = x * 360.0 - 180.0

private fun invY(y: Double): Double {
    val n = PI - 2.0 * PI * y
    return (180.0 / PI) * atan(0.5 * (exp(n) - exp(-n)))
}

/** Port of `geoFit` in `app/src/board.js`. */
fun geoFit(
    points: List<Pair<Double, Double>>,
    box: BoardRect,
    w: Double,
    h: Double,
    maxZoom: Int = 17,
    singleZoom: Int = 15,
): GeoView? {
    if (points.isEmpty()) return null
    val xs = points.map { mercX(it.first) }
    val ys = points.map { mercY(it.second) }
    val x0 = xs.min()
    val x1 = xs.max()
    val y0 = ys.min()
    val y1 = ys.max()
    var zoom = singleZoom
    if (points.size > 1 && (x1 > x0 || y1 > y0)) {
        val fitX = if (x1 > x0) box.w / ((x1 - x0) * WEB_MERCATOR_TILE_PX) else Double.POSITIVE_INFINITY
        val fitY = if (y1 > y0) box.h / ((y1 - y0) * WEB_MERCATOR_TILE_PX) else Double.POSITIVE_INFINITY
        zoom = floor(log2(min(fitX, fitY))).toInt()
    }
    zoom = zoom.coerceIn(3, maxZoom)
    val world = WEB_MERCATOR_TILE_PX * 2.0.pow(zoom)
    val cx = ((x0 + x1) / 2.0) * world - (box.x + box.w / 2.0 - w / 2.0)
    val cy = ((y0 + y1) / 2.0) * world - (box.y + box.h / 2.0 - h / 2.0)
    return GeoView(lng = invX(cx / world), lat = invY(cy / world), zoom = zoom)
}

/** Port of `geoProject` in `app/src/board.js`. */
fun geoProject(
    points: List<Pair<Double, Double>>,
    view: GeoView,
    w: Double,
    h: Double,
): List<Pair<Double, Double>> {
    val world = WEB_MERCATOR_TILE_PX * 2.0.pow(view.zoom)
    val cx = mercX(view.lng) * world
    val cy = mercY(view.lat) * world
    return points.map { (lng, lat) ->
        (mercX(lng) * world - cx + w / 2.0) to (mercY(lat) * world - cy + h / 2.0)
    }
}

/** Port of `geoTiles` in `app/src/board.js`. */
fun geoTiles(
    view: GeoView,
    w: Double,
    h: Double,
    maxZoom: Int = 18,
): List<GeoTile> {
    val z = min(maxZoom, view.zoom + 1)
    val size = WEB_MERCATOR_TILE_PX / 2.0.pow(z - view.zoom)
    val world = WEB_MERCATOR_TILE_PX * 2.0.pow(view.zoom)
    val left0 = mercX(view.lng) * world - w / 2.0
    val top0 = mercY(view.lat) * world - h / 2.0
    val n = 1 shl z
    val tiles = mutableListOf<GeoTile>()
    var ty = floor(top0 / size).toInt()
    while (ty * size < top0 + h) {
        if (ty in 0 until n) {
            var tx = floor(left0 / size).toInt()
            while (tx * size < left0 + w) {
                val wx = ((tx % n) + n) % n
                tiles.add(
                    GeoTile(
                        x = wx,
                        y = ty,
                        z = z,
                        left = boardJsRound(tx * size - left0).toInt(),
                        top = boardJsRound(ty * size - top0).toInt(),
                        size = size,
                    )
                )
                tx++
            }
        }
        ty++
    }
    return tiles
}

fun resolveMapSketchMode(
    detail: Boolean,
    hasView: Boolean,
    online: Boolean,
    mapStyle: String?,
    staticOk: Boolean,
    failedStatic: Boolean,
    failedTiles: Boolean,
): MapSketchMode {
    val look = mapStyle?.ifBlank { "standard" } ?: "standard"
    val satellite = look == "satellite"
    val real = detail && hasView && online && look != "sketch"
    return when {
        !real -> MapSketchMode.SKETCH
        !satellite && staticOk && !failedStatic -> MapSketchMode.STATIC
        !failedTiles -> MapSketchMode.TILES
        else -> MapSketchMode.SKETCH
    }
}

fun shouldShowMapOfflineBadge(
    detail: Boolean,
    hasView: Boolean,
    mode: MapSketchMode,
    mapStyle: String?,
): Boolean {
    val look = mapStyle?.ifBlank { "standard" } ?: "standard"
    return detail && hasView && mode == MapSketchMode.SKETCH && look != "sketch"
}

fun staticMapUrl(baseUrl: String, view: GeoView, w: Double, h: Double): String {
    val root = baseUrl.trimEnd('/')
    val location = JourneyApi.encode("${fixed6(view.lng)},${fixed6(view.lat)}")
    val zoom = JourneyApi.encode(view.zoom.toString())
    val size = JourneyApi.encode("${boardJsRound(w).toInt()}*${boardJsRound(h).toInt()}")
    return "$root/_AMapService/v3/staticmap?location=$location&zoom=$zoom&size=$size&scale=2"
}

fun rasterTileUrl(tile: GeoTile): String {
    val s = 1 + ((tile.x + tile.y) % 4)
    return "https://webrd0$s.is.autonavi.com/appmaptile?lang=zh_cn&size=1&scale=1&style=8&x=${tile.x}&y=${tile.y}&z=${tile.z}"
}

fun satelliteTileUrl(tile: GeoTile, labels: Boolean = false): String {
    val s = 1 + ((tile.x + tile.y) % 4)
    val style = if (labels) 8 else 6
    return "https://webst0$s.is.autonavi.com/appmaptile?style=$style&x=${tile.x}&y=${tile.y}&z=${tile.z}"
}

private fun sameMark(a: JSONObject?, b: JSONObject?): Boolean =
    a != null && b != null && a.s("icon") == b.s("icon") && a.s("color") == b.s("color")

/** Port of `placeGroups(snapshot)` in `app/src/board-widgets.js`. */
fun placeGroups(snapshot: JSONObject?): List<JSONObject> {
    val objects = snapshot?.a("objects")?.rows().orEmpty()
    val presets =
        objects
            .filter { it.s("kind") == "markPreset" && it.s("state") == "active" }
            .sortedBy { it.o("payload").optDouble("order", 0.0) }
    val favorites = objects.filter { it.s("kind") == "favorite" && it.s("state") == "active" }
    val groups =
        presets.map { p ->
            val payload = p.o("payload")
            val icon = payload.s("icon")
            val color = payload.s("color")
            obj(
                "key" to "$icon:$color",
                "mark" to obj("icon" to icon, "color" to color),
                "name" to payload.s("name"),
                "preset" to true,
                "favorites" to JSONArray(),
            )
        }
    val unsorted =
        obj(
            "key" to UNSORTED_KEY,
            "mark" to null,
            "name" to "未分类",
            "preset" to false,
            "favorites" to JSONArray(),
        )
    for (f in favorites) {
        val mark = effectiveMark(f.o("payload"))
        val g = groups.find { sameMark(it.optJSONObject("mark"), mark) }
        (g ?: unsorted).getJSONArray("favorites").put(f)
    }
    val out = groups.filter { it.getJSONArray("favorites").length() > 0 }.toMutableList()
    if (unsorted.getJSONArray("favorites").length() > 0) out.add(unsorted)
    return out
}

/** Port of `markGroupName(group)` in `app/src/board-widgets.js`. */
fun markGroupName(group: JSONObject?): String {
    if (group != null && group.has("preset") && !group.optBoolean("preset", true)) {
        return "未分类"
    }
    val name = group?.s("name").orEmpty()
    if (name.isNotEmpty()) return name
    val mark = group?.optJSONObject("mark")
    val colorName = markColorNames[mark?.s("color").orEmpty()] ?: ""
    val iconName = markIconNames[mark?.s("icon").orEmpty()] ?: "标记"
    return colorName + iconName
}

/** Port of `pickWidgetSize` in `app/src/board-widgets.js`. */
fun pickWidgetSize(kind: String?, liveW: Double, liveH: Double, prev: String, axis: String): String {
    val allowed = WIDGET_KINDS[kind] ?: listOf("S")
    val r = liveW / max(1.0, liveH)
    if (axis == "x") {
        if (prev == "S" && "M" in allowed && r > 1.65) return "M"
        if (prev == "M" && "S" in allowed && r < 1.35) return "S"
    } else {
        if (prev == "M" && "L" in allowed && r < 1.45) return "L"
        if (prev == "L" && "M" in allowed && r > 1.75) return "M"
    }
    return prev
}

/** Port of `widgetEdgeHandles` in `app/src/board-widgets.js`. */
fun widgetEdgeHandles(item: JSONObject?): List<String> {
    val kind = item?.let(::itemContentObj)?.s("kind")
    val allowed = WIDGET_KINDS[kind] ?: listOf("S")
    val size = widgetSize(item)
    val handles = mutableListOf<String>()
    if ("S" in allowed && "M" in allowed && size != "L") {
        handles.add("e")
        handles.add("w")
    }
    if ("L" in allowed && (size == "M" || size == "L")) {
        handles.add("s")
    }
    return handles
}

private fun formatMd(isoDate: String?): String {
    if (isoDate.isNullOrBlank()) return ""
    val parts = isoDate.split('-')
    if (parts.size < 3) return ""
    val m = parts[1].toIntOrNull() ?: return ""
    val d = parts[2].toIntOrNull() ?: return ""
    return "$m/$d"
}

private fun weekdayZh(isoDate: String): String {
    val ld = LocalDate.parse(isoDate)
    return WEEKDAYS_ZH[ld.dayOfWeek.value % 7]
}

/** Port of `visibleDays(snapshot)` in `app/src/domain.js`. */
fun widgetVisibleDays(snapshot: JSONObject?): List<JSONObject> {
    val trip = snapshot?.optJSONObject("trip") ?: return emptyList()
    val startDate = trip.s("startDate")
    val dayCount = trip.optInt("dayCount", 0)
    val endExclusive =
        if (startDate.isNotEmpty() && dayCount > 0) {
            LocalDate.parse(startDate).plusDays(dayCount.toLong()).toString()
        } else {
            ""
        }
    return snapshot.a("objects").rows()
        .filter { o ->
            o.s("kind") == "day" &&
                o.s("state") == "active" &&
                run {
                    val p = o.o("payload")
                    val d = p.s("date")
                    if (startDate.isNotEmpty()) {
                        d.isNotEmpty() && d >= startDate && d < endExclusive
                    } else {
                        d.isEmpty() && p.optInt("ordinal") in 1..dayCount
                    }
                }
        }
        .sortedWith(
            Comparator { a, b ->
                if (startDate.isNotEmpty()) {
                    a.o("payload").s("date").compareTo(b.o("payload").s("date"))
                } else {
                    a.o("payload").optInt("ordinal") - b.o("payload").optInt("ordinal")
                }
            }
        )
}

/** Port of `outsideDays(snapshot)` in `app/src/domain.js`. */
fun widgetOutsideDays(snapshot: JSONObject?): List<JSONObject> {
    val visibleIds = widgetVisibleDays(snapshot).mapTo(HashSet()) { it.s("id") }
    return snapshot?.a("objects")?.rows().orEmpty()
        .filter { it.s("kind") == "day" && it.s("state") == "active" && it.s("id") !in visibleIds }
}

/** Port of `dayLabel(day, trip)` in `app/src/domain.js`. */
fun widgetDayLabel(day: JSONObject, trip: JSONObject?): String {
    val startDate = trip?.s("startDate").orEmpty()
    val dayDate = day.o("payload").s("date")
    val n =
        if (startDate.isNotEmpty() && dayDate.isNotEmpty()) {
            ChronoUnit.DAYS.between(LocalDate.parse(startDate), LocalDate.parse(dayDate)).toInt() + 1
        } else {
            day.o("payload").optInt("ordinal", 1)
        }
    return "第${n}天"
}

/** Port of `timeLabel(payload)` in `app/src/domain.js`. */
fun widgetTimeLabel(payload: JSONObject?): String {
    val t = payload?.optJSONObject("time") ?: return ""
    if (t.s("mode") != "precise") {
        val period = t.s("period")
        return when (period) {
            "morning" -> "上午"
            "afternoon" -> "下午"
            "evening" -> "晚上"
            "anytime", "unsorted" -> ""
            else -> period
        }
    }
    val start = t.s("start")
    if (start.isEmpty()) return ""
    val end = t.s("end")
    if (end.isEmpty()) return start
    val offset = t.optInt("endDayOffset", 0)
    val prefix =
        when (offset) {
            0 -> ""
            1 -> "次日"
            else -> "${offset}天后"
        }
    return "$start–$prefix$end"
}

private fun parseClockMinutes(value: String?): Int? {
    if (value == null || !Regex("^\\d{2}:\\d{2}$").matches(value)) return null
    val h = value.substring(0, 2).toIntOrNull() ?: return null
    val m = value.substring(3, 5).toIntOrNull() ?: return null
    return h * 60 + m
}

private fun formatClockMinutes(value: Int): String {
    val n = ((value % 1440) + 1440) % 1440
    val hh = (n / 60).toString().padStart(2, '0')
    val mm = (n % 60).toString().padStart(2, '0')
    return "$hh:$mm"
}

private fun widgetTravelAdviceDepart(prev: JSONObject?, target: JSONObject?, route: JSONObject?): String? {
    val t = target?.optJSONObject("payload") ?: target
    val r = route?.optJSONObject("payload") ?: route
    val tTime = t?.optJSONObject("time")
    val ts = if (tTime?.s("mode") == "precise") parseClockMinutes(tTime.s("start")) else null
    val beforeBuf = t?.optJSONObject("buffers")?.let { if (it.isNull("before")) null else it.dNullable("before")?.toInt() } ?: 0
    val arrive = ts?.minus(beforeBuf) ?: return null
    val routeMin = r?.let { if (it.isNull("minutes")) null else it.dNullable("minutes")?.toInt() } ?: return null
    val depart = arrive - routeMin
    val prefix =
        when {
            depart < 0 -> "前一天 "
            depart >= 1440 -> "次日 "
            else -> ""
        }
    return prefix + formatClockMinutes(depart)
}

/** Matches `Intl.NumberFormat('zh-CN', { style: 'currency', currency })` output in `money()`. */
fun formatWebMoney(amountMinor: Long?, currencyCode: String = "CNY"): String {
    if (amountMinor == null) return ""
    val code = currencyCode.ifBlank { "CNY" }
    val digits = currencyScale(code)
    val factor = 10.0.pow(digits)
    val value = amountMinor.toDouble() / factor
    val absVal = abs(value)
    val pattern = if (digits == 0) "#,##0" else "#,##0." + "0".repeat(digits)
    val df = DecimalFormat(pattern, DecimalFormatSymbols(Locale.US))
    val formatted = df.format(absVal)
    val sym = webCurrencySymbol(code)
    return (if (value < 0) "-" else "") + sym + formatted
}

fun formatWebCurrencyParts(totalMinor: Long, currencyCode: String = "CNY"): Pair<String, String> {
    val code = currencyCode.ifBlank { "CNY" }
    val factor = 10.0.pow(currencyScale(code))
    val rounded = boardJsRound(totalMinor.toDouble() / factor).toLong()
    val df = DecimalFormat("#,##0", DecimalFormatSymbols(Locale.US))
    val numStr = df.format(abs(rounded))
    val sym = webCurrencySymbol(code)
    return sym to (if (rounded < 0) "-$numStr" else numStr)
}

private fun webCurrencySymbol(code: String): String =
    when (code.uppercase(Locale.US)) {
        "CNY" -> "¥"
        "USD" -> "US$"
        "JPY" -> "JP¥"
        "EUR" -> "€"
        "GBP" -> "£"
        "HKD" -> "HK$"
        "TWD" -> "NT$"
        "KRW" -> "₩"
        else -> code.uppercase(Locale.US)
    }

private fun findLegRoute(snapshot: JSONObject, prevId: String, targetId: String): JSONObject? {
    val objects = snapshot.a("objects").rows()
    return objects.find {
        it.s("kind") == "route" &&
            it.s("state") == "active" &&
            it.o("payload").s("fromId") == prevId &&
            it.o("payload").s("toId") == targetId
    }
        ?: objects.find {
            it.s("kind") == "route" &&
                it.s("state") != "deleted" &&
                it.o("payload").s("fromId") == prevId &&
                it.o("payload").s("toId") == targetId
        }
}

private fun jsTemplateVal(obj: JSONObject?, key: String): String {
    if (obj == null || !obj.has(key)) return "undefined"
    if (obj.isNull(key)) return "null"
    val v = obj.get(key)
    return when (v) {
        is Double -> {
            if (!v.isFinite()) "NaN"
            else if (floor(v) == v && abs(v) < 9e15) v.toLong().toString()
            else BigDecimal.valueOf(v).stripTrailingZeros().toPlainString()
        }
        is Float -> jsTemplateVal(obj("v" to v.toDouble()), "v")
        else -> v.toString()
    }
}

/** Port of `widgetDeps(snapshot, item)` in `app/src/board-widgets.js`. */
fun widgetDeps(snapshot: JSONObject?, item: JSONObject?): String {
    if (snapshot == null) return ""
    val content = item?.let(::itemContentObj) ?: JSONObject()
    val kind = content.s("kind")
    val objects = snapshot.a("objects").rows()
    val sizePart =
        item?.let(::itemStyleObj)?.let { if (it.has("size")) jsTemplateVal(it, "size") else "undefined" } ?: "undefined"

    return when (kind) {
        "activity" -> {
            val act = objects.find { it.s("id") == content.s("activityId") } ?: return "missing"
            val actDayId = act.optJSONObject("payload")?.s("dayId").orEmpty()
            val dayActs =
                if (actDayId.isNotEmpty()) {
                    orderedActivities(objects, actDayId).joinToString(",") { it.s("id") }
                } else {
                    ""
                }
            val leg =
                objects.find {
                    it.s("kind") == "route" &&
                        it.optJSONObject("payload")?.s("toId") == act.s("id") &&
                        it.s("state") == "active"
                }
            val legGen = leg?.optLong("generation", 0L)?.takeIf { it != 0L } ?: 0L
            "${act.s("id")}:${act.s("state")}:${act.optLong("generation", 0L)}:$dayActs:$legGen:$sizePart"
        }
        "day", "route" -> {
            val dayId = content.s("dayId")
            val day = objects.find { it.s("id") == dayId }
            val dayActs =
                if (dayId.isNotEmpty()) {
                    orderedActivities(objects, dayId).joinToString("|") { a ->
                        val p = a.o("payload")
                        val timeStart = jsTemplateVal(p.optJSONObject("time"), "start")
                        val placeLng = jsTemplateVal(p.optJSONObject("place"), "lng")
                        "${a.s("id")}:${a.s("state")}:${jsTemplateVal(p, "title")}:$timeStart:$placeLng"
                    }
                } else {
                    ""
                }
            val routes =
                objects
                    .filter { it.s("kind") == "route" }
                    .joinToString("|") { r ->
                        "${r.s("id")}:${r.s("state")}:${jsTemplateVal(r.optJSONObject("payload"), "minutes")}"
                    }
            "${jsTemplateVal(day, "id")}:${jsTemplateVal(day, "state")}:$dayActs:$routes:$sizePart"
        }
        "place" -> {
            val favId = content.s("favoriteId")
            val fav = if (favId.isNotEmpty()) objects.find { it.s("id") == favId } else null
            val linkedId = item?.s("linkedActivityId").orEmpty()
            val linked = if (linkedId.isNotEmpty()) objects.find { it.s("id") == linkedId } else null
            val linkedDayId = linked?.optJSONObject("payload")?.s("dayId").orEmpty()
            val linkedDay = if (linkedDayId.isNotEmpty()) objects.find { it.s("id") == linkedDayId } else null
            "${jsTemplateVal(fav, "id")}:${jsTemplateVal(fav, "state")}:${jsTemplateVal(fav, "generation")}:" +
                "${jsTemplateVal(linked, "id")}:${jsTemplateVal(linked, "state")}:" +
                "${jsTemplateVal(linkedDay, "id")}:${jsTemplateVal(linkedDay, "state")}:$sizePart"
        }
        "places" -> {
            val m = content.optJSONObject("mark") ?: JSONObject()
            val favs =
                objects
                    .filter { it.s("kind") == "favorite" && sameMark(effectiveMark(it.o("payload")), m) }
                    .joinToString("|") { o ->
                        val p = o.o("payload")
                        "${o.s("id")}:${o.s("state")}:${jsTemplateVal(o, "generation")}:${jsTemplateVal(p, "lng")}:${jsTemplateVal(p, "name")}"
                    }
            val preset = objects.find { it.s("kind") == "markPreset" && sameMark(it.optJSONObject("payload"), m) }
            "$favs:${jsTemplateVal(preset?.optJSONObject("payload"), "name")}:${jsTemplateVal(preset, "state")}:$sizePart"
        }
        "countdown" -> {
            val trip = snapshot.optJSONObject("trip")
            val actCount = objects.count { it.s("kind") == "activity" && it.s("state") == "active" }
            "${jsTemplateVal(trip, "startDate")}:${jsTemplateVal(trip, "dayCount")}:$actCount:$sizePart"
        }
        "clock" -> {
            val trip = snapshot.optJSONObject("trip")
            "${jsTemplateVal(trip, "timezone")}:${jsTemplateVal(trip, "destination")}:$sizePart"
        }
        "expense" -> {
            val expenses =
                objects
                    .filter { it.s("kind") == "expense" }
                    .joinToString("|") { e ->
                        val pay = e.optJSONObject("payload")?.optJSONObject("payment")
                        "${e.s("id")}:${e.s("state")}:${jsTemplateVal(pay, "status")}:${jsTemplateVal(pay, "amountMinor")}"
                    }
            val memberLen = snapshot.optJSONArray("members")?.length()?.toString() ?: "undefined"
            "$expenses:$memberLen:$sizePart"
        }
        else -> ""
    }
}

/** Port of `widgetModel(snapshot, item, { now, deviceTimeZone })` in `app/src/board-widgets.js`. */
fun widgetModel(
    snapshot: JSONObject,
    item: JSONObject,
    now: Long = System.currentTimeMillis(),
    deviceTimeZone: String? = null,
): JSONObject {
    val content = itemContentObj(item)
    val kind = content.s("kind")
    val size = widgetSize(item)
    val trip = snapshot.optJSONObject("trip") ?: JSONObject()
    val objects = snapshot.a("objects").rows()

    when (kind) {
        "activity" -> {
            val actId = content.s("activityId")
            val target = objects.find { it.s("id") == actId && it.s("kind") == "activity" }
            val day =
                target?.let { t ->
                    val dId = t.o("payload").s("dayId")
                    objects.find { it.s("id") == dId && it.s("kind") == "day" }
                }
            val gone = target == null || target.s("state") == "deleted" || day == null || day.s("state") == "deleted"
            val p =
                target?.optJSONObject("payload")
                    ?: obj(
                        "title" to "日程",
                        "time" to obj("mode" to "flexible", "period" to ""),
                        "place" to null,
                        "buffers" to JSONObject(),
                        "notes" to "",
                    )
            val ordered = if (day != null && day.s("state") == "active") orderedActivities(objects, day.s("id")) else emptyList()
            val idx = if (target != null && !gone) ordered.indexOfFirst { it.s("id") == target.s("id") } + 1 else 0
            val index: Int? = if (idx > 0) idx else null

            val tLabel = widgetTimeLabel(p)
            val parts = if (tLabel.isNotEmpty()) tLabel.split('–', limit = 2) else listOf("", "")
            val t1 = parts.getOrNull(0).orEmpty()
            val t2 = parts.getOrNull(1).orEmpty()
            val timeObj =
                obj(
                    "text" to tLabel.ifEmpty { "时间待定" },
                    "start" to t1.ifEmpty { null },
                    "end" to if (t2.isNotEmpty()) "至 $t2" else null,
                    "precise" to (p.optJSONObject("time")?.s("mode") == "precise"),
                )

            var legText = ""
            if (index != null && index > 1) {
                val prevAct = ordered[index - 2]
                val leg = findLegRoute(snapshot, prevAct.s("id"), target!!.s("id"))
                val mins = leg?.optJSONObject("payload")?.dNullable("minutes")
                if (leg != null && mins != null) {
                    val mode = WIDGET_MODE_NAMES[leg.o("payload").s("mode")] ?: "路上"
                    val depart = widgetTravelAdviceDepart(prevAct, target, leg)
                    legText = "${mode}约 ${mins.toInt()} 分钟" + (if (depart != null) " · 建议 $depart 出发" else "")
                }
            }

            val hour = hourOf(p)
            val bufferBefore = p.optJSONObject("buffers")?.let { if (it.isNull("before")) null else it.opt("before") }
            return obj(
                "kind" to "activity",
                "size" to size,
                "gone" to gone,
                "title" to p.s("title"),
                "dayLabel" to if (day != null) widgetDayLabel(day, trip) else "",
                "dateLabel" to formatMd(day?.optJSONObject("payload")?.s("date")),
                "index" to index,
                "time" to timeObj,
                "placeName" to (p.optJSONObject("place")?.s("name").orEmpty()),
                "bufferBefore" to bufferBefore,
                "legText" to legText,
                "notes" to p.s("notes"),
                "hour" to hour,
                "sky" to sky(hour),
            )
        }
        "day" -> {
            val dayId = content.s("dayId")
            val target = objects.find { it.s("id") == dayId && it.s("kind") == "day" }
            val gone = target == null || target.s("state") == "deleted"
            val dPayload = target?.optJSONObject("payload") ?: obj("ordinal" to 1, "date" to null)
            val acts = if (target != null && target.s("state") == "active") orderedActivities(objects, target.s("id")) else emptyList()

            val dateStr = dPayload.s("date")
            val dateNumber: Int
            val weekday: String
            if (dateStr.isNotEmpty()) {
                val parsed = LocalDate.parse(dateStr)
                dateNumber = parsed.dayOfMonth
                weekday = weekdayZh(dateStr)
            } else {
                dateNumber = dPayload.optInt("ordinal", 1)
                weekday = "未定日期"
            }

            val items =
                JSONArray(
                    acts.mapIndexed { i, a ->
                        val prev = if (i > 0) acts[i - 1] else null
                        var legIn: String? = null
                        if (prev != null) {
                            val r = findLegRoute(snapshot, prev.s("id"), a.s("id"))
                            val mins = r?.optJSONObject("payload")?.dNullable("minutes")
                            if (r != null && mins != null) {
                                val mode = WIDGET_MODE_NAMES[r.o("payload").s("mode")] ?: "路程"
                                legIn = "${mode}约 ${mins.toInt()} 分钟"
                            }
                        }
                        val ap = a.o("payload")
                        val h = hourOf(ap)
                        obj(
                            "id" to a.s("id"),
                            "title" to ap.s("title"),
                            "timeText" to widgetTimeLabel(ap),
                            "placeName" to (ap.optJSONObject("place")?.s("name").orEmpty()),
                            "hour" to h,
                            "sky" to sky(h),
                            "legIn" to legIn,
                        )
                    }
                )
            return obj(
                "kind" to "day",
                "size" to size,
                "gone" to gone,
                "dateNumber" to dateNumber,
                "weekday" to weekday,
                "dayLabel" to if (target != null) widgetDayLabel(target, trip) else "",
                "count" to acts.size,
                "items" to items,
            )
        }
        "places" -> {
            val mark = content.optJSONObject("mark") ?: defaultMark()
            val group =
                placeGroups(snapshot).find {
                    it.optBoolean("preset", false) && sameMark(it.optJSONObject("mark"), mark)
                }
            val favs = group?.a("favorites")?.rows().orEmpty()
            val markColorHex = markColors[mark.s("color")] ?: "#b7791f"
            val markPath = WIDGET_MARK_PATHS[mark.s("icon")] ?: WIDGET_MARK_PATHS.getValue("star")
            val stops =
                favs.mapIndexed { i, f ->
                    val fp = f.o("payload")
                    val lng = fp.dNullable("lng")
                    val lat = fp.dNullable("lat")
                    obj(
                        "id" to f.s("id"),
                        "n" to (i + 1),
                        "title" to fp.s("name"),
                        "address" to fp.s("address"),
                        "lng" to lng,
                        "lat" to lat,
                        "located" to (lng != null && lat != null),
                        "sky" to obj("c" to markColorHex),
                    )
                }
            val title = if (group != null) markGroupName(group) else markGroupName(obj("mark" to mark))
            // Intentionally matches board-widgets.js:370 which omits "kind" on `places` model
            return obj(
                "size" to size,
                "title" to title,
                "mark" to mark,
                "markColorHex" to markColorHex,
                "markPath" to markPath,
                "stops" to JSONArray(stops),
                "located" to stops.count { it.optBoolean("located") },
                "gone" to favs.isEmpty(),
            )
        }
        "place" -> {
            var p = obj("name" to "地点", "address" to "", "lng" to null, "lat" to null, "category" to "")
            var gone = false
            var mark = defaultMark()
            val favId = content.s("favoriteId")
            if (favId.isNotEmpty()) {
                val fav = objects.find { it.s("id") == favId && it.s("kind") == "favorite" }
                gone = fav == null || fav.s("state") == "deleted"
                fav?.optJSONObject("payload")?.let { fp ->
                    p = fp
                    mark = effectiveMark(fp)
                }
            } else if (content.optJSONObject("place") != null) {
                p = content.getJSONObject("place")
                gone = false
            }

            var scheduled: JSONObject? = null
            val linkedId = item.s("linkedActivityId")
            if (linkedId.isNotEmpty()) {
                val act = objects.find { it.s("id") == linkedId && it.s("kind") == "activity" && it.s("state") == "active" }
                val actDay =
                    act?.let { a ->
                        val dId = a.o("payload").s("dayId")
                        objects.find { it.s("id") == dId && it.s("kind") == "day" && it.s("state") == "active" }
                    }
                if (act != null && actDay != null) {
                    scheduled = obj("dayLabel" to widgetDayLabel(actDay, trip))
                }
            }

            return obj(
                "kind" to "place",
                "size" to size,
                "gone" to gone,
                "name" to p.s("name").ifEmpty { "地点" },
                "address" to p.s("address"),
                "category" to p.s("category"),
                "mark" to mark,
                "markColorHex" to (markColors[mark.s("color")] ?: "#ffa000"),
                "markPath" to (WIDGET_MARK_PATHS[mark.s("icon")] ?: WIDGET_MARK_PATHS.getValue("star")),
                "lng" to p.dNullable("lng"),
                "lat" to p.dNullable("lat"),
                "scheduled" to scheduled,
                "favoriteId" to favId.ifEmpty { null },
            )
        }
        "route" -> {
            val dayId = content.s("dayId")
            val day = objects.find { it.s("id") == dayId && it.s("kind") == "day" }
            val gone = day == null || day.s("state") == "deleted"
            val acts = if (day != null && day.s("state") == "active") orderedActivities(objects, day.s("id")) else emptyList()

            val legs = mutableListOf<JSONObject>()
            for (i in 1 until acts.size) {
                val from = acts[i - 1]
                val to = acts[i]
                val r = findLegRoute(snapshot, from.s("id"), to.s("id"))
                val rp = r?.optJSONObject("payload")
                legs.add(
                    obj(
                        "fromId" to from.s("id"),
                        "toId" to to.s("id"),
                        "mode" to (rp?.s("mode")?.ifEmpty { "walking" } ?: "walking"),
                        "minutes" to rp?.let { if (it.isNull("minutes")) null else it.opt("minutes") },
                        "distance" to rp?.let { if (it.isNull("distance")) null else it.opt("distance") },
                        "path" to (rp?.optJSONArray("path") ?: JSONArray()),
                        "hasRoute" to (r != null),
                    )
                )
            }

            val stops =
                acts.mapIndexed { i, a ->
                    val ap = a.o("payload")
                    val place = ap.optJSONObject("place")
                    val lng = place?.dNullable("lng")
                    val lat = place?.dNullable("lat")
                    val h = hourOf(ap)
                    obj(
                        "n" to (i + 1),
                        "id" to a.s("id"),
                        "title" to ap.s("title"),
                        "timeText" to widgetTimeLabel(ap),
                        "located" to (lng != null && lat != null),
                        "lng" to lng,
                        "lat" to lat,
                        "hour" to h,
                        "sky" to sky(h),
                    )
                }

            val knownLegs = legs.filter { !it.isNull("minutes") }
            val totalMinutes = knownLegs.sumOf { it.optInt("minutes", 0) }
            val missing = legs.size - knownLegs.size
            val allDist = legs.isNotEmpty() && legs.all { !it.isNull("distance") }
            val totalDistance: Int? = if (allDist) legs.sumOf { it.optInt("distance", 0) } else null

            return obj(
                "kind" to "route",
                "size" to size,
                "gone" to gone,
                "dayLabel" to if (day != null) widgetDayLabel(day, trip) else "",
                "dateLabel" to formatMd(day?.optJSONObject("payload")?.s("date")),
                "stops" to JSONArray(stops),
                "legs" to JSONArray(legs),
                "minutes" to totalMinutes,
                "missing" to missing,
                "distance" to totalDistance,
            )
        }
        "countdown" -> {
            val tz = trip.s("timezone").ifEmpty { "Asia/Shanghai" }
            val instant = Instant.ofEpochMilli(now)
            val todayDate = ZonedDateTime.ofInstant(instant, ZoneId.of(tz)).toLocalDate()
            val startDateStr = trip.s("startDate")
            val dayCount = trip.optInt("dayCount", 1).coerceAtLeast(1)
            val days = widgetVisibleDays(snapshot)

            val label: String
            val number: Any
            val unit: String
            val progress: Int
            var sub = ""

            if (startDateStr.isEmpty()) {
                label = "出发日期"
                number = "—"
                unit = ""
                progress = 0
                sub = "还没定出发日期"
            } else {
                val diff = ChronoUnit.DAYS.between(todayDate, LocalDate.parse(startDateStr)).toInt()
                when {
                    diff > 0 -> {
                        label = "距出发"
                        number = diff
                        unit = "天"
                        progress = 0
                    }
                    diff > -dayCount -> {
                        label = "旅途中"
                        number = 1 - diff
                        unit = "/ $dayCount 天"
                        progress = 1 - diff
                    }
                    else -> {
                        label = "已结束"
                        number = -diff - dayCount + 1
                        unit = "天前"
                        progress = dayCount
                    }
                }
            }

            val firstDay = days.firstOrNull()
            val lastDay = days.lastOrNull()
            val firstDate = firstDay?.o("payload")?.s("date").orEmpty()
            val lastDate = lastDay?.o("payload")?.s("date").orEmpty()
            val actCount = objects.count { it.s("kind") == "activity" && it.s("state") == "active" }

            return obj(
                "kind" to "countdown",
                "size" to size,
                "gone" to false,
                "label" to label,
                "number" to number,
                "unit" to unit,
                "progress" to progress,
                "destination" to trip.s("destination").ifEmpty { "旅程" },
                "startDateLabel" to if (firstDate.isNotEmpty()) formatMd(firstDate) else "未定日期",
                "startWd" to if (firstDate.isNotEmpty()) weekdayZh(firstDate) else "",
                "endMd" to if (lastDate.isNotEmpty()) formatMd(lastDate) else "",
                "endWd" to if (lastDate.isNotEmpty()) weekdayZh(lastDate) else "",
                "totalDays" to dayCount,
                "activityCount" to actCount,
                "days" to
                    JSONArray(
                        days.map { d ->
                            val dp = d.o("payload")
                            obj(
                                "id" to d.s("id"),
                                "ordinal" to dp.optInt("ordinal"),
                                "date" to if (dp.isNull("date")) null else dp.s("date"),
                            )
                        }
                    ),
                "sub" to sub,
            )
        }
        "clock" -> {
            val tz = trip.s("timezone").ifEmpty { "Asia/Shanghai" }
            val instant = Instant.ofEpochMilli(now)
            val destZdt = ZonedDateTime.ofInstant(instant, ZoneId.of(tz))
            val localZone = deviceTimeZone?.takeIf { it.isNotBlank() }?.let(ZoneId::of) ?: ZoneId.systemDefault()
            val localZdt = ZonedDateTime.ofInstant(instant, localZone)
            val diffMinutes = ChronoUnit.MINUTES.between(localZdt.toLocalDateTime(), destZdt.toLocalDateTime())
            val diffHours = boardJsRound(diffMinutes.toDouble() / 60.0).toInt()
            val diffStr =
                when {
                    diffHours > 0 -> "比你这里快 $diffHours 小时"
                    diffHours < 0 -> "比你这里慢 ${abs(diffHours)} 小时"
                    else -> "与你这里同一时区"
                }
            val h = destZdt.hour
            val m = destZdt.minute
            val s = destZdt.second
            val timeStr = "${h.toString().padStart(2, '0')}:${m.toString().padStart(2, '0')}"
            return obj(
                "kind" to "clock",
                "size" to size,
                "gone" to false,
                "destination" to trip.s("destination").ifEmpty { "当地" },
                "hours" to h,
                "minutes" to m,
                "seconds" to s,
                "timeStr" to timeStr,
                "diffStr" to diffStr,
                "timezone" to tz,
            )
        }
        "expense" -> {
            val cur = trip.s("currency").ifEmpty { "CNY" }
            val list = objects.filter { it.s("kind") == "expense" && it.s("state") == "active" }
            val paid = list.filter { it.o("payload").o("payment").s("status") == "paid" }
            val main = paid.filter { it.o("payload").o("payment").s("currency") == cur }
            val total = main.sumOf { it.o("payload").o("payment").optLong("amountMinor", 0L) }
            val memberLen = snapshot.optJSONArray("members")?.length() ?: 0
            val memberCount = if (memberLen > 0) memberLen else 1
            val per: Long? = if (memberCount > 1) boardJsRound(total.toDouble() / memberCount).toLong() else null
            val est =
                list
                    .filter {
                        val pay = it.o("payload").o("payment")
                        pay.s("status") == "estimated" && pay.s("currency") == cur
                    }
                    .sumOf { it.o("payload").o("payment").optLong("amountMinor", 0L) }
            val others = JSONObject()
            for (e in paid) {
                val pay = e.o("payload").o("payment")
                val c = pay.s("currency")
                if (c.isNotEmpty() && c != cur) {
                    val prev = others.optLong(c, 0L)
                    others.put(c, prev + pay.optLong("amountMinor", 0L))
                }
            }
            val days = widgetVisibleDays(snapshot)
            val perDay =
                days.map { d ->
                    val dayDate = if (d.o("payload").isNull("date")) null else d.o("payload").s("date")
                    main
                        .filter { e ->
                            val eDate = expenseDate(objects, e.o("payload")).ifEmpty { null }
                            eDate == dayDate
                        }
                        .sumOf { it.o("payload").o("payment").optLong("amountMinor", 0L) }
                }
            val tz = trip.s("timezone").ifEmpty { "Asia/Shanghai" }
            val todayIso = ZonedDateTime.ofInstant(Instant.ofEpochMilli(now), ZoneId.of(tz)).toLocalDate().toString()
            val todayIdx = days.indexOfFirst { it.o("payload").s("date") == todayIso }
            val maxVal = max(0L, perDay.maxOrNull() ?: 0L)
            val hi = if (todayIdx >= 0) todayIdx else perDay.indexOf(maxVal)

            val firstDayDate = days.firstOrNull()?.o("payload")?.s("date").orEmpty()
            val lastDayDate = days.lastOrNull()?.o("payload")?.s("date").orEmpty()
            val top =
                main
                    .sortedByDescending { it.o("payload").o("payment").optLong("amountMinor", 0L) }
                    .take(4)
                    .map { e ->
                        val ep = e.o("payload")
                        val eIso = expenseDate(objects, ep)
                        val dObj = days.find { it.o("payload").s("date") == eIso }
                        val dayText =
                            when {
                                dObj != null -> "第 ${dObj.o("payload").optInt("ordinal")} 天"
                                eIso.isNotEmpty() && firstDayDate.isNotEmpty() && eIso < firstDayDate -> "行前"
                                eIso.isNotEmpty() && lastDayDate.isNotEmpty() && eIso > lastDayDate -> "行后"
                                else -> "未记日期"
                            }
                        val minor = ep.o("payment").optLong("amountMinor", 0L)
                        obj(
                            "title" to expenseTitle(objects, ep),
                            "dayText" to dayText,
                            "amount" to minor,
                            "formatted" to formatWebMoney(minor, cur),
                        )
                    }

            return obj(
                "kind" to "expense",
                "size" to size,
                "gone" to false,
                "cur" to cur,
                "total" to total,
                "formattedTotal" to formatWebMoney(total, cur),
                "count" to paid.size,
                "per" to per,
                "formattedPer" to if (per != null) formatWebMoney(per, cur) else null,
                "est" to est,
                "formattedEst" to if (est != 0L) formatWebMoney(est, cur) else null,
                "others" to others,
                "perDay" to JSONArray(perDay),
                "hi" to hi,
                "max" to maxVal,
                "top" to JSONArray(top),
            )
        }
        else -> return obj("kind" to kind, "size" to size, "gone" to false)
    }
}

/** Port of `countdownFraction(model)` in `CountdownWidget.jsx`. */
fun countdownFraction(model: JSONObject): Double {
    val num = (model.opt("number") as? Number)?.toDouble() ?: return 0.0
    return when (model.s("label")) {
        "距出发" -> max(0.0, min(1.0, 1.0 - num / 30.0))
        "旅途中" -> {
            val totalDays = max(1.0, model.optDouble("totalDays", 1.0))
            min(1.0, model.optDouble("progress", 0.0) / totalDays)
        }
        else -> 1.0
    }
}

/** Builds the `create activity` patch when adding a place widget to an itinerary day (`Board.jsx:998-1029`). */
fun buildPlaceScheduleActivityPatch(
    snapshot: JSONObject?,
    item: JSONObject,
    dayId: String,
): JSONObject {
    val content = itemContentObj(item)
    val favId = content.s("favoriteId")
    val fav =
        if (favId.isNotEmpty()) {
            snapshot?.a("objects")?.rows()?.find { it.s("id") == favId }
        } else {
            null
        }
    val source = content.optJSONObject("place") ?: fav?.optJSONObject("payload")
    val placeData =
        if (source != null) {
            obj(
                "name" to source.s("name").ifEmpty { "新地点" },
                "address" to source.s("address"),
                "lng" to source.dNullable("lng"),
                "lat" to source.dNullable("lat"),
                "provider" to if (source.isNull("provider") || source.s("provider").isEmpty()) null else source.s("provider"),
                "providerPlaceId" to if (source.isNull("providerPlaceId") || source.s("providerPlaceId").isEmpty()) null else source.s("providerPlaceId"),
                "category" to source.s("category"),
                "sourceUrl" to source.s("sourceUrl"),
                "fetchedAt" to if (source.isNull("fetchedAt")) null else source.dNullable("fetchedAt")?.toLong(),
                "coordSystem" to source.s("coordSystem").ifEmpty { "GCJ-02" },
            )
        } else {
            null
        }
    val title = placeData?.s("name")?.ifEmpty { "安排" } ?: "安排"
    return obj(
        "dayId" to dayId,
        "order" to 999,
        "title" to title,
    ).apply {
        if (placeData != null) put("place", placeData)
    }
}
