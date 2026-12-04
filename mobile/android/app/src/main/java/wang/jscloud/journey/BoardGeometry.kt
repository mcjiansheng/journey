package wang.jscloud.journey

import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import org.json.JSONArray
import org.json.JSONObject

const val WIDGET_SCALE_MIN = 0.75
const val WIDGET_SCALE_MAX = 1.6

val MIN_SIDE: Map<String, Double> =
    mapOf(
        "text" to 40.0,
        "note" to 100.0,
        "todo" to 160.0,
        "section" to 160.0,
        "gallery" to 60.0,
    )

val MIN_SIDE_H: Map<String, Double> =
    mapOf(
        "note" to 80.0,
        "todo" to 100.0,
        "section" to 100.0,
        "gallery" to 60.0,
    )

val CORNER_HANDLES = listOf("nw", "ne", "se", "sw")

/** Side handles enabled in B3/B5 (`widget` edge form is B7). */
val B3_SIDE_HANDLES: Map<String, List<String>> =
    mapOf(
        "text" to listOf("e", "w"),
        "note" to listOf("n", "e", "s", "w"),
        "todo" to listOf("n", "e", "s", "w"),
        "section" to listOf("n", "e", "s", "w"),
        "gallery" to listOf("n", "e", "s", "w"),
    )

val B3_STYLE_VARIANT_TYPES = setOf("note", "text", "emoji", "todo", "section")

data class BoardFrame(
    val x: Double,
    val y: Double,
    val w: Double,
    val h: Double,
    val rotation: Double = 0.0,
    val scale: Double = 1.0,
) {
    fun toJson(): JSONObject =
        obj(
            "x" to x,
            "y" to y,
            "w" to w,
            "h" to h,
            "rotation" to rotation,
            "scale" to scale,
        )

    fun toRect(): BoardRect = BoardRect(x = x, y = y, w = w, h = h)

    companion object {
        fun fromJson(json: JSONObject?): BoardFrame {
            if (json == null) return BoardFrame(0.0, 0.0, 100.0, 100.0, 0.0, 1.0)
            return BoardFrame(
                x = json.d("x", 0.0),
                y = json.d("y", 0.0),
                w = json.d("w", 0.0),
                h = json.d("h", 0.0),
                rotation = json.dNullable("rotation") ?: 0.0,
                scale = json.dNullable("scale") ?: 1.0,
            )
        }
    }
}

data class SnapGuide(
    val axis: String,
    val pos: Double,
    val from: Double,
    val to: Double,
)

data class SnapResult(
    val dx: Double,
    val dy: Double,
    val guides: List<SnapGuide>,
)

/** Matches JavaScript `Math.round(v)` (round half towards +Infinity). */
internal fun boardJsRound(value: Double): Double {
    val r = floor(value + 0.5)
    return if (r == 0.0) 0.0 else r
}

fun itemBoardFrame(item: JSONObject): BoardFrame = BoardFrame.fromJson(itemFrameObj(item))

fun itemBoardFrameWithRotation(item: JSONObject): BoardFrame {
    val f = itemBoardFrame(item)
    val rot = itemRotation(item)
    return if (rot != 0.0 && f.rotation == 0.0) f.copy(rotation = rot) else f
}

fun rad(deg: Double): Double = (deg * Math.PI) / 180.0

fun normalizeAngle(deg: Double): Double {
    var a = ((((deg + 180.0) % 360.0) + 360.0) % 360.0) - 180.0
    if (a == -180.0) a = 180.0
    val rounded = boardJsRound(a * 10.0) / 10.0
    return if (rounded == 0.0) 0.0 else rounded
}

fun frameCenter(f: BoardFrame): BoardPoint = BoardPoint(f.x + f.w / 2.0, f.y + f.h / 2.0)

fun rotatePoint(p: BoardPoint, c: BoardPoint, deg: Double): BoardPoint {
    if (deg == 0.0) return BoardPoint(p.x, p.y)
    val a = rad(deg)
    val cosA = cos(a)
    val sinA = sin(a)
    val dx = p.x - c.x
    val dy = p.y - c.y
    return BoardPoint(c.x + dx * cosA - dy * sinA, c.y + dx * sinA + dy * cosA)
}

/** World point -> the item's unrotated space (for resizing a rotated item). */
fun toLocal(p: BoardPoint, f: BoardFrame): BoardPoint =
    rotatePoint(p, frameCenter(f), -f.rotation)

fun frameCorners(f: BoardFrame): List<BoardPoint> {
    val c = frameCenter(f)
    return listOf(
            BoardPoint(f.x, f.y),
            BoardPoint(f.x + f.w, f.y),
            BoardPoint(f.x + f.w, f.y + f.h),
            BoardPoint(f.x, f.y + f.h),
        )
        .map { rotatePoint(it, c, f.rotation) }
}

/** Axis-aligned box around a (possibly rotated) frame. */
fun frameBounds(f: BoardFrame): BoardRect {
    if (f.rotation == 0.0) return BoardRect(f.x, f.y, f.w, f.h)
    val pts = frameCorners(f)
    val minX = pts.minOf { it.x }
    val maxX = pts.maxOf { it.x }
    val minY = pts.minOf { it.y }
    val maxY = pts.maxOf { it.y }
    return BoardRect(minX, minY, maxX - minX, maxY - minY)
}

fun unionBounds(boxes: List<BoardRect>): BoardRect? {
    if (boxes.isEmpty()) return null
    var x0 = Double.POSITIVE_INFINITY
    var y0 = Double.POSITIVE_INFINITY
    var x1 = Double.NEGATIVE_INFINITY
    var y1 = Double.NEGATIVE_INFINITY
    for (b in boxes) {
        x0 = min(x0, b.x)
        y0 = min(y0, b.y)
        x1 = max(x1, b.x + b.w)
        y1 = max(y1, b.y + b.h)
    }
    return BoardRect(x0, y0, x1 - x0, y1 - y0)
}

fun groupBounds(frames: List<BoardFrame>): BoardRect? = unionBounds(frames.map(::frameBounds))

fun intersects(a: BoardRect, b: BoardRect): Boolean =
    a.x <= b.x + b.w && b.x <= a.x + a.w && a.y <= b.y + b.h && b.y <= a.y + a.h

fun contains(outer: BoardRect, inner: BoardRect): Boolean =
    inner.x >= outer.x &&
        inner.y >= outer.y &&
        inner.x + inner.w <= outer.x + outer.w &&
        inner.y + inner.h <= outer.y + outer.h

/** Share (0-1) of `inner`'s area lying inside `outer`. */
fun overlapShare(outer: BoardRect, inner: BoardRect): Double {
    val area = inner.w * inner.h
    if (!(area > 0.0)) return if (contains(outer, inner)) 1.0 else 0.0
    val w = min(outer.x + outer.w, inner.x + inner.w) - max(outer.x, inner.x)
    val h = min(outer.y + outer.h, inner.y + inner.h) - max(outer.y, inner.y)
    return if (w > 0.0 && h > 0.0) (w * h) / area else 0.0
}

/**
 * Whether an object belongs to a section: at least half of it (its rotated outline's box)
 * lies inside. Sections nest only when fully inside.
 */
fun inSection(
    sectionFrame: BoardFrame,
    bounds: BoardRect,
    isSection: Boolean = false,
): Boolean {
    val area = frameBounds(sectionFrame)
    return if (isSection) contains(area, bounds) else overlapShare(area, bounds) >= 0.5
}

/** Rectangle from two corner points, in any order. */
fun rectFrom(a: BoardPoint, b: BoardPoint): BoardRect =
    BoardRect(
        x = min(a.x, b.x),
        y = min(a.y, b.y),
        w = abs(a.x - b.x),
        h = abs(a.y - b.y),
    )

private fun fixedPoint(anchor: String, f: BoardFrame): BoardPoint {
    val x =
        when {
            'e' in anchor -> f.x
            'w' in anchor -> f.x + f.w
            else -> f.x + f.w / 2.0
        }
    val y =
        when {
            's' in anchor -> f.y
            'n' in anchor -> f.y + f.h
            else -> f.y + f.h / 2.0
        }
    return BoardPoint(x, y)
}

/**
 * Move `next` (a resized copy of `prev`, computed in unrotated space) so the point opposite
 * the dragged handle stays where it is on screen.
 */
fun keepAnchor(prev: BoardFrame, next: BoardFrame, anchor: String): BoardFrame {
    val r = prev.rotation
    if (r == 0.0) return next
    val before = rotatePoint(fixedPoint(anchor, prev), frameCenter(prev), r)
    val after = rotatePoint(fixedPoint(anchor, next), frameCenter(next), r)
    return next.copy(
        x = boardJsRound((next.x + before.x - after.x) * 10.0) / 10.0,
        y = boardJsRound((next.y + before.y - after.y) * 10.0) / 10.0,
    )
}

/** Angle for the rotation handle (above the item) at world point `p`. */
fun handleAngle(center: BoardPoint, p: BoardPoint): Double =
    (atan2(p.y - center.y, p.x - center.x) * 180.0) / Math.PI + 90.0

/**
 * Step: 15 deg steps. Otherwise the item sticks to the right angles when within 3 deg of them.
 */
fun snapAngle(deg: Double, step: Boolean = false): Double {
    if (step) return normalizeAngle(boardJsRound(deg / 15.0) * 15.0)
    val right = boardJsRound(deg / 90.0) * 90.0
    if (abs(deg - right) <= 3.0) return normalizeAngle(right)
    return normalizeAngle(boardJsRound(deg))
}

/** Rotate a set of frames around `c` by `delta` degrees. */
fun rotateFrames(
    frames: Map<String, BoardFrame>,
    c: BoardPoint,
    delta: Double,
): Map<String, BoardFrame> {
    val out = LinkedHashMap<String, BoardFrame>(frames.size)
    for ((id, f) in frames) {
        val fc = rotatePoint(frameCenter(f), c, delta)
        out[id] =
            f.copy(
                x = boardJsRound((fc.x - f.w / 2.0) * 10.0) / 10.0,
                y = boardJsRound((fc.y - f.h / 2.0) * 10.0) / 10.0,
                rotation = normalizeAngle(f.rotation + delta),
            )
    }
    return out
}

/**
 * Points of a stroke whose frame went from `from` to `to`.
 * Mirrors `scaleStrokePoints` in `app/src/board-geometry.js`.
 */
fun scaleStrokePoints(
    points: List<Pair<Double, Double>>,
    from: BoardFrame,
    to: BoardFrame,
): List<Pair<Double, Double>> {
    val sx = if (from.w > 0.0 && to.w > 0.0) to.w / from.w else 1.0
    val sy = if (from.h > 0.0 && to.h > 0.0) to.h / from.h else 1.0
    if (abs(sx - 1.0) < 1e-6 && abs(sy - 1.0) < 1e-6) return points
    return points.map { (x, y) ->
        (boardJsRound(x * sx * 100.0) / 100.0) to (boardJsRound(y * sy * 100.0) / 100.0)
    }
}

fun scaleStrokePointsArray(
    pointsArray: JSONArray,
    from: BoardFrame,
    to: BoardFrame,
): JSONArray {
    val pts = ArrayList<Pair<Double, Double>>(pointsArray.length())
    for (i in 0 until pointsArray.length()) {
        val pt = pointsArray.optJSONArray(i) ?: continue
        val x = (pt.opt(0) as? Number)?.toDouble() ?: continue
        val y = (pt.opt(1) as? Number)?.toDouble() ?: continue
        if (x.isFinite() && y.isFinite()) pts.add(x to y)
    }
    val scaled = scaleStrokePoints(pts, from, to)
    val out = JSONArray()
    for ((x, y) in scaled) {
        out.put(JSONArray().apply {
            put(x)
            put(y)
        })
    }
    return out
}

private fun edgesX(b: BoardRect): DoubleArray = doubleArrayOf(b.x, b.x + b.w / 2.0, b.x + b.w)

private fun edgesY(b: BoardRect): DoubleArray = doubleArrayOf(b.y, b.y + b.h / 2.0, b.y + b.h)

private fun gapY(a: BoardRect, b: BoardRect): Double =
    max(0.0, max(b.y - (a.y + a.h), a.y - (b.y + b.h)))

private fun gapX(a: BoardRect, b: BoardRect): Double =
    max(0.0, max(b.x - (a.x + a.w), a.x - (b.x + b.w)))

/**
 * Snap a moving box to the edges and centers of nearby boxes.
 * Mirrors `snapToGuides` in `app/src/board-geometry.js`.
 */
fun snapToGuides(
    moving: BoardRect,
    others: List<BoardRect>,
    threshold: Double,
    near: Double = Double.POSITIVE_INFINITY,
): SnapResult {
    data class Candidate(val d: Double, val pos: Double, val other: BoardRect, val gap: Double)

    fun better(cur: Candidate?, d: Double, gap: Double): Boolean =
        cur == null ||
            abs(d) < abs(cur.d) - 0.01 ||
            (abs(d) - abs(cur.d) < 0.01 && gap < cur.gap)

    var bestX: Candidate? = null
    var bestY: Candidate? = null
    val mxList = edgesX(moving)
    val myList = edgesY(moving)

    for (o in others) {
        val gy = gapY(moving, o)
        if (gy <= near) {
            for (mx in mxList) {
                for (ox in edgesX(o)) {
                    val d = ox - mx
                    if (abs(d) <= threshold && better(bestX, d, gy)) {
                        bestX = Candidate(d, ox, o, gy)
                    }
                }
            }
        }
        val gx = gapX(moving, o)
        if (gx <= near) {
            for (my in myList) {
                for (oy in edgesY(o)) {
                    val d = oy - my
                    if (abs(d) <= threshold && better(bestY, d, gx)) {
                        bestY = Candidate(d, oy, o, gx)
                    }
                }
            }
        }
    }

    val dx = bestX?.d ?: 0.0
    val dy = bestY?.d ?: 0.0
    val snapped = moving.copy(x = moving.x + dx, y = moving.y + dy)
    val guides = mutableListOf<SnapGuide>()
    if (bestX != null) {
        val minY = min(min(snapped.y, snapped.y + snapped.h), min(bestX.other.y, bestX.other.y + bestX.other.h))
        val maxY = max(max(snapped.y, snapped.y + snapped.h), max(bestX.other.y, bestX.other.y + bestX.other.h))
        guides.add(SnapGuide(axis = "x", pos = bestX.pos, from = minY, to = maxY))
    }
    if (bestY != null) {
        val minX = min(min(snapped.x, snapped.x + snapped.w), min(bestY.other.x, bestY.other.x + bestY.other.w))
        val maxX = max(max(snapped.x, snapped.x + snapped.w), max(bestY.other.x, bestY.other.x + bestY.other.w))
        guides.add(SnapGuide(axis = "y", pos = bestY.pos, from = minX, to = maxX))
    }
    return SnapResult(dx = dx, dy = dy, guides = guides)
}

/**
 * Align or distribute frames (keyed by id) by their visible bounds.
 * mode: left | hcenter | right | top | vcenter | bottom | hspace | vspace
 */
fun alignFrames(frames: Map<String, BoardFrame>, mode: String): Map<String, BoardFrame> {
    val ids = frames.keys.toList()
    if (ids.isEmpty()) return emptyMap()
    val boxes = ids.associateWith { id -> frameBounds(frames.getValue(id)) }
    val all = unionBounds(boxes.values.toList()) ?: return emptyMap()
    val out = LinkedHashMap<String, BoardFrame>()

    fun move(id: String, dx: Double, dy: Double) {
        val f = frames.getValue(id)
        out[id] = f.copy(x = boardJsRound(f.x + dx), y = boardJsRound(f.y + dy))
    }

    if (mode == "hspace" || mode == "vspace") {
        val horizontal = mode == "hspace"
        val sorted =
            ids.sortedWith(
                compareBy { id ->
                    val b = boxes.getValue(id)
                    if (horizontal) b.x else b.y
                }
            )
        if (sorted.size < 3) return emptyMap()
        val total = sorted.sumOf { id ->
            val b = boxes.getValue(id)
            if (horizontal) b.w else b.h
        }
        val gap = ((if (horizontal) all.w else all.h) - total) / (sorted.size - 1)
        var cursor = if (horizontal) all.x else all.y
        for (id in sorted) {
            val b = boxes.getValue(id)
            if (horizontal) move(id, cursor - b.x, 0.0) else move(id, 0.0, cursor - b.y)
            cursor += (if (horizontal) b.w else b.h) + gap
        }
        return out
    }

    for (id in ids) {
        val b = boxes.getValue(id)
        when (mode) {
            "left" -> move(id, all.x - b.x, 0.0)
            "right" -> move(id, all.x + all.w - (b.x + b.w), 0.0)
            "hcenter" -> move(id, all.x + all.w / 2.0 - (b.x + b.w / 2.0), 0.0)
            "top" -> move(id, 0.0, all.y - b.y)
            "bottom" -> move(id, 0.0, all.y + all.h - (b.y + b.h))
            "vcenter" -> move(id, 0.0, all.y + all.h / 2.0 - (b.y + b.h / 2.0))
        }
    }
    return out
}

private fun pointSegDist(px: Double, py: Double, ax: Double, ay: Double, bx: Double, by: Double): Double {
    val dx = bx - ax
    val dy = by - ay
    val len = dx * dx + dy * dy
    val t = if (len != 0.0) (((px - ax) * dx + (py - ay) * dy) / len).coerceIn(0.0, 1.0) else 0.0
    return hypot(px - (ax + t * dx), py - (ay + t * dy))
}

private fun cross2d(ax: Double, ay: Double, bx: Double, by: Double, cx: Double, cy: Double): Double =
    (bx - ax) * (cy - ay) - (by - ay) * (cx - ax)

/** Shortest distance between segments AB and CD. */
fun segmentDistance(
    ax: Double,
    ay: Double,
    bx: Double,
    by: Double,
    cx: Double,
    cy: Double,
    dx: Double,
    dy: Double,
): Double {
    val d1 = cross2d(ax, ay, bx, by, cx, cy)
    val d2 = cross2d(ax, ay, bx, by, dx, dy)
    val d3 = cross2d(cx, cy, dx, dy, ax, ay)
    val d4 = cross2d(cx, cy, dx, dy, bx, by)
    if (((d1 > 0.0 && d2 < 0.0) || (d1 < 0.0 && d2 > 0.0)) &&
        ((d3 > 0.0 && d4 < 0.0) || (d3 < 0.0 && d4 > 0.0))
    ) {
        return 0.0
    }
    return min(
        min(pointSegDist(ax, ay, cx, cy, dx, dy), pointSegDist(bx, by, cx, cy, dx, dy)),
        min(pointSegDist(cx, cy, ax, ay, bx, by), pointSegDist(dx, dy, ax, ay, bx, by)),
    )
}

/** Whether a stroke hit test segment (`from` -> `to`) with `radius` touches the stroke points. */
fun strokeHit(
    item: JSONObject,
    from: BoardPoint,
    to: BoardPoint,
    radius: Double,
): Boolean {
    if (itemFrameObj(item) == null) return false
    val f = itemBoardFrame(item)
    val pts = itemStrokePoints(itemContentObj(item))
    if (pts.isEmpty()) return false
    val c = frameCenter(f)
    val r = f.rotation

    fun local(p: BoardPoint): Pair<Double, Double> {
        val q = rotatePoint(p, c, -r)
        return (q.x - f.x) to (q.y - f.y)
    }

    val (ax, ay) = local(from)
    val (bx, by) = local(to)
    if (max(ax, bx) < -radius ||
        min(ax, bx) > f.w + radius ||
        max(ay, by) < -radius ||
        min(ay, by) > f.h + radius
    ) {
        val minPx = pts.minOf { it.first }
        val maxPx = pts.maxOf { it.first }
        val minPy = pts.minOf { it.second }
        val maxPy = pts.maxOf { it.second }
        if (max(ax, bx) < minPx - radius ||
            min(ax, bx) > maxPx + radius ||
            max(ay, by) < minPy - radius ||
            min(ay, by) > maxPy + radius
        ) {
            return false
        }
    }
    for (i in pts.indices) {
        val p = pts[i]
        val q = if (i + 1 < pts.size) pts[i + 1] else p
        if (segmentDistance(ax, ay, bx, by, p.first, p.second, q.first, q.second) <= radius) {
            return true
        }
    }
    return false
}

/** Port of `widgetScale` in `app/src/board-widgets.js`. */
fun widgetScale(item: JSONObject?): Double {
    val size = widgetSize(item)
    val baseW = (WIDGET_SIZES[size]?.first ?: 168).toDouble()
    val frameW = item?.let(::itemFrameObj)?.dNullable("w")?.takeIf { it != 0.0 } ?: baseW
    return (frameW / baseW).coerceIn(WIDGET_SCALE_MIN, WIDGET_SCALE_MAX)
}

/** Port of `scaled` in `app/src/board.js`. */
fun scaled(
    item: JSONObject,
    frame0: BoardFrame,
    bbox0: BoardSize,
    sx: Double,
    sy: Double,
    anchor: String = "se",
): BoardFrame {
    val type = itemContentObj(item).s("type")
    var w = bbox0.w
    var h = bbox0.h
    var scale = if (frame0.scale != 0.0) frame0.scale else 1.0
    val s = max(sx, sy)

    when (type) {
        "note" -> {
            w = (bbox0.w * sx).coerceIn(100.0, 900.0)
            h = (bbox0.h * sy).coerceIn(80.0, 900.0)
        }
        "todo" -> {
            w = (bbox0.w * sx).coerceIn(160.0, 900.0)
            h = (bbox0.h * sy).coerceIn(100.0, 1200.0)
        }
        "section" -> {
            w = (bbox0.w * sx).coerceIn(160.0, 8000.0)
            h = (bbox0.h * sy).coerceIn(100.0, 8000.0)
        }
        "widget" -> {
            val size = widgetSize(item)
            val base = WIDGET_SIZES[size] ?: (168 to 168)
            val baseW = base.first.toDouble()
            val baseH = base.second.toDouble()
            w = (bbox0.w * s).coerceIn(baseW * WIDGET_SCALE_MIN, baseW * WIDGET_SCALE_MAX)
            h = (w * baseH) / baseW
        }
        "text" -> {
            val factor = s.coerceIn(0.3 / scale, 8.0 / scale)
            scale *= factor
            w = bbox0.w * factor
            h = bbox0.h * factor
        }
        else -> {
            w = (bbox0.w * s).coerceIn(24.0, 2400.0)
            h = (w * bbox0.h) / (if (bbox0.w != 0.0) bbox0.w else 1.0)
        }
    }

    var fx = frame0.x
    var fy = frame0.y
    if ('w' in anchor) fx = boardJsRound(frame0.x + bbox0.w - w)
    if ('n' in anchor) fy = boardJsRound(frame0.y + bbox0.h - h)
    if (anchor == "c") {
        fx = boardJsRound(frame0.x + (bbox0.w - w) / 2.0)
        fy = boardJsRound(frame0.y + (bbox0.h - h) / 2.0)
    }

    return frame0.copy(
        x = fx,
        y = fy,
        w = boardJsRound(w),
        h = boardJsRound(h),
        scale = if (type == "text") boardJsRound(scale * 1000.0) / 1000.0 else 1.0,
    )
}

val GALLERY_SNAP_RATIOS = listOf("1:2", "9:16", "3:4", "1:1", "4:3", "16:9", "2:1")

/** Port of `ratioNumber` in `app/src/board-geometry.js`. */
fun ratioNumber(ratio: String? = "1:1"): Double {
    val parts = (ratio ?: "1:1").split(':')
    if (parts.size < 2) return 1.0
    val a = parts[0].toDoubleOrNull() ?: return 1.0
    val b = parts[1].toDoubleOrNull() ?: return 1.0
    return if (a > 0.0 && b > 0.0) a / b else 1.0
}

/** Port of `snapRatio` in `app/src/board-geometry.js`. */
fun snapRatio(value: Double): String {
    var best = "1:1"
    var bestD = Double.POSITIVE_INFINITY
    val target = ln(max(0.01, value))
    for (r in GALLERY_SNAP_RATIOS) {
        val d = abs(ln(ratioNumber(r)) - target)
        if (d < bestD) {
            bestD = d
            best = r
        }
    }
    return best
}

data class FinalizedStroke(
    val frame: BoardFrame,
    val points: List<Pair<Double, Double>>,
)

/** Port of `simplify` in `app/src/board.js`. */
fun simplify(
    points: List<Pair<Double, Double>>,
    epsilon: Double = 1.5,
): List<Pair<Double, Double>> {
    if (points.size < 3) return points.toList()
    var maxDist = 0.0
    var index = 0
    val start = points.first()
    val end = points.last()
    val dx = end.first - start.first
    val dy = end.second - start.second
    val rawLen = hypot(dx, dy)
    val len = if (rawLen == 0.0) 1.0 else rawLen

    for (i in 1 until points.size - 1) {
        val pt = points[i]
        val dist = abs(dy * pt.first - dx * pt.second + end.first * start.second - end.second * start.first) / len
        if (dist > maxDist) {
            maxDist = dist
            index = i
        }
    }

    if (maxDist > epsilon) {
        val left = simplify(points.subList(0, index + 1), epsilon)
        val right = simplify(points.subList(index, points.size), epsilon)
        return left.dropLast(1) + right
    }
    return listOf(start, end)
}

/** Port of `finalizeStroke` in `app/src/board-geometry.js`. */
fun finalizeStroke(
    points: List<Pair<Double, Double>>,
    simplifyFn: (List<Pair<Double, Double>>, Double) -> List<Pair<Double, Double>> = ::simplify,
    limit: Int = 1000,
): FinalizedStroke {
    var eps = 0.35
    var pts = simplifyFn(points, eps)
    while (pts.size > limit && eps < 8.0) {
        eps *= 1.6
        pts = simplifyFn(points, eps)
    }
    if (pts.size > limit) {
        val step = ceil(pts.size.toDouble() / limit.toDouble()).toInt().coerceAtLeast(1)
        pts = pts.filterIndexed { i, _ -> i % step == 0 }
    }
    if (pts.isEmpty()) {
        return FinalizedStroke(
            frame = BoardFrame(x = 0.0, y = 0.0, w = 20.0, h = 20.0, rotation = 0.0, scale = 1.0),
            points = emptyList(),
        )
    }
    var minX = Double.POSITIVE_INFINITY
    var minY = Double.POSITIVE_INFINITY
    var maxX = Double.NEGATIVE_INFINITY
    var maxY = Double.NEGATIVE_INFINITY
    for ((px, py) in pts) {
        if (px < minX) minX = px
        if (py < minY) minY = py
        if (px > maxX) maxX = px
        if (py > maxY) maxY = py
    }
    val x = floor(minX)
    val y = floor(minY)
    val w = max(20.0, ceil(maxX - x))
    val h = max(20.0, ceil(maxY - y))
    val relPoints =
        pts.map { (px, py) ->
            (boardJsRound((px - x) * 100.0) / 100.0) to (boardJsRound((py - y) * 100.0) / 100.0)
        }
    return FinalizedStroke(
        frame = BoardFrame(x = x, y = y, w = w, h = h, rotation = 0.0, scale = 1.0),
        points = relPoints,
    )
}
