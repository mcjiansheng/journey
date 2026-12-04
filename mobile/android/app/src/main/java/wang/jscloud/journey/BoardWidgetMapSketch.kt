package wang.jscloud.journey

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject

/** Whether map widgets may load real map imagery (canvas zoom >= 0.4, or sticker panel previews). */
val LocalBoardMapDetail = compositionLocalOf { false }

private object BoardMapTileClient {
    val http: OkHttpClient =
        OkHttpClient.Builder()
            .connectTimeout(6, TimeUnit.SECONDS)
            .readTimeout(8, TimeUnit.SECONDS)
            .callTimeout(10, TimeUnit.SECONDS)
            .build()

    private fun sha256(value: String): String =
        MessageDigest.getInstance("SHA-256")
            .digest(value.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }

    suspend fun fetchTileBitmap(context: Context, url: String): ImageBitmap? =
        withContext(Dispatchers.IO) {
            BoardAssetCache.getBitmap("tile:$url")?.let { return@withContext it.asImageBitmap() }
            val dir = File(context.cacheDir, "board-map-tiles").apply { mkdirs() }
            val file = File(dir, sha256(url))
            if (!file.exists() || file.length() == 0L) {
                val ok =
                    runCatching {
                        val req = Request.Builder().url(url).build()
                        http.newCall(req).execute().use { resp ->
                            if (!resp.isSuccessful) return@runCatching false
                            val ctype = resp.header("Content-Type").orEmpty()
                            if (ctype.isNotEmpty() && !ctype.startsWith("image/", ignoreCase = true)) {
                                return@runCatching false
                            }
                            val bytes = resp.body?.bytes() ?: return@runCatching false
                            if (bytes.isEmpty()) return@runCatching false
                            file.writeBytes(bytes)
                            true
                        }
                    }.getOrDefault(false)
                if (!ok) return@withContext null
            }
            val bmp = BitmapFactory.decodeFile(file.absolutePath) ?: return@withContext null
            BoardAssetCache.putBitmap("tile:$url", bmp)
            bmp.asImageBitmap()
        }

    suspend fun fetchStaticBitmap(
        context: Context,
        store: JourneyStore,
        url: String,
    ): ImageBitmap? {
        BoardAssetCache.getBitmap("static:$url")?.let { return it.asImageBitmap() }
        val file =
            BoardAssetCache.fetchToDisk(
                context = context,
                client = store.api.client,
                baseUrl = store.api.baseUrl,
                url = url,
            ) ?: return null
        return withContext(Dispatchers.IO) {
            val bmp = BoardAssetCache.decodeStaticBitmap(file, "static:$url") ?: return@withContext null
            bmp.asImageBitmap()
        }
    }
}

@Composable
fun rememberBoardOnlineStatus(): Boolean {
    val context = LocalContext.current
    fun checkOnline(): Boolean {
        return runCatching {
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return@runCatching true
            val network = cm.activeNetwork ?: return@runCatching false
            val caps = cm.getNetworkCapabilities(network) ?: return@runCatching false
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        }.getOrDefault(true)
    }

    var online by remember { mutableStateOf(checkOnline()) }
    DisposableEffect(context) {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        if (cm == null) return@DisposableEffect onDispose {}
        val callback =
            object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    online = true
                }

                override fun onLost(network: Network) {
                    online = checkOnline()
                }
            }
        val registered =
            runCatching {
                val req = NetworkRequest.Builder().addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET).build()
                cm.registerNetworkCallback(req, callback)
                true
            }.getOrDefault(false)
        onDispose {
            if (registered) runCatching { cm.unregisterNetworkCallback(callback) }
        }
    }
    return online
}

private data class SketchColors(
    val land: Color,
    val block: Color,
    val road: Color,
    val major: Color,
    val water: Color,
    val park: Color,
    val surface: Color,
    val muted: Color,
)

private fun sketchColorsFor(mapStyle: String, designColors: DesignTokens.Colors): SketchColors =
    when (mapStyle) {
        "light" ->
            SketchColors(
                land = Color(0xFFF3F3F0),
                block = Color(0xFFE8E8E4),
                road = Color(0xFFFFFFFF),
                major = Color(0xFFECEBE4),
                water = Color(0xFFD9E3E9),
                park = Color(0xFFE2E8DF),
                surface = designColors.surface,
                muted = designColors.muted,
            )
        "dark" ->
            SketchColors(
                land = Color(0xFF232F45),
                block = Color(0xFF28364F),
                road = Color(0xFF3B4A66),
                major = Color(0xFF55647F),
                water = Color(0xFF1B3F7C),
                park = Color(0xFF1F4B3C),
                surface = Color(0xFF18212B),
                muted = Color(0xFFA1ADB9),
            )
        else ->
            SketchColors(
                land = designColors.mapLand,
                block = designColors.mapBlock,
                road = designColors.mapRoad,
                major = designColors.mapMajor,
                water = designColors.mapWater,
                park = designColors.mapPark,
                surface = designColors.surface,
                muted = designColors.muted,
            )
    }

private fun buildRealMapColorFilter(mapStyle: String, darkTheme: Boolean): ColorFilter? {
    val cm = ColorMatrix()
    var modified = false
    when (mapStyle) {
        "light" -> {
            // grayscale(0.9) brightness(1.06) contrast(0.9)
            cm.setToSaturation(0.1f)
            applyBrightness(cm, 1.06f)
            applyContrast(cm, 0.9f)
            modified = true
        }
        "dark" -> {
            // invert(0.92) hue-rotate(180deg) saturate(0.6) brightness(0.95) contrast(0.92)
            applyInvert(cm, 0.92f)
            applyHueRotate(cm, 180f)
            applySaturate(cm, 0.6f)
            applyBrightness(cm, 0.95f)
            applyContrast(cm, 0.92f)
            modified = true
        }
    }
    if (darkTheme) {
        // dark-mode dim filter: brightness(0.8) saturate(0.85)
        applyBrightness(cm, 0.8f)
        applySaturate(cm, 0.85f)
        modified = true
    }
    return if (modified) ColorFilter.colorMatrix(cm) else null
}

private fun applyBrightness(target: ColorMatrix, factor: Float) {
    val m =
        ColorMatrix(
            floatArrayOf(
                factor, 0f, 0f, 0f, 0f,
                0f, factor, 0f, 0f, 0f,
                0f, 0f, factor, 0f, 0f,
                0f, 0f, 0f, 1f, 0f,
            )
        )
    target.timesAssign(m)
}

private fun applyContrast(target: ColorMatrix, factor: Float) {
    val t = (1f - factor) * 127.5f
    val m =
        ColorMatrix(
            floatArrayOf(
                factor, 0f, 0f, 0f, t,
                0f, factor, 0f, 0f, t,
                0f, 0f, factor, 0f, t,
                0f, 0f, 0f, 1f, 0f,
            )
        )
    target.timesAssign(m)
}

private fun applySaturate(target: ColorMatrix, sat: Float) {
    val satMat = ColorMatrix().apply { setToSaturation(sat) }
    target.timesAssign(satMat)
}

private fun applyInvert(target: ColorMatrix, amount: Float) {
    val scale = 1f - 2f * amount
    val offset = amount * 255f
    val m =
        ColorMatrix(
            floatArrayOf(
                scale, 0f, 0f, 0f, offset,
                0f, scale, 0f, 0f, offset,
                0f, 0f, scale, 0f, offset,
                0f, 0f, 0f, 1f, 0f,
            )
        )
    target.timesAssign(m)
}

private fun applyHueRotate(target: ColorMatrix, degrees: Float) {
    val r = degrees * (PI / 180.0)
    val c = cos(r).toFloat()
    val s = sin(r).toFloat()
    val lumR = 0.213f
    val lumG = 0.715f
    val lumB = 0.072f
    val m =
        ColorMatrix(
            floatArrayOf(
                lumR + c * (1f - lumR) + s * (-lumR), lumG + c * (-lumG) + s * (-lumG), lumB + c * (-lumB) + s * (1f - lumB), 0f, 0f,
                lumR + c * (-lumR) + s * 0.143f, lumG + c * (1f - lumG) + s * 0.140f, lumB + c * (-lumB) + s * (-0.283f), 0f, 0f,
                lumR + c * (-lumR) + s * (-(1f - lumR)), lumG + c * (-lumG) + s * lumG, lumB + c * (1f - lumB) + s * lumB, 0f, 0f,
                0f, 0f, 0f, 1f, 0f,
            )
        )
    target.timesAssign(m)
}

internal fun parseWidgetColorHex(hex: String?, fallback: Color): Color {
    if (hex.isNullOrBlank()) return fallback
    return runCatching {
        if (hex.startsWith("#")) Color(android.graphics.Color.parseColor(hex))
        else fallback
    }.getOrDefault(fallback)
}

/**
 * Port of `MapSketch.jsx` with 3-stage fallback:
 * authenticated AMap static map -> AMap raster/satellite tiles -> deterministic Canvas sketch.
 */
@Composable
fun BoardMapSketch(
    seed: String,
    w: Double,
    h: Double,
    stops: List<JSONObject> = emptyList(),
    legs: List<JSONObject> = emptyList(),
    box: BoardRect? = null,
    anchor: BoardPoint? = null,
    location: Pair<Double, Double>? = null,
    mapStyle: String = "standard",
    store: JourneyStore,
    designColors: DesignTokens.Colors,
    darkTheme: Boolean,
    isAtlas: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val density = LocalDensity.current.density
    val detail = LocalBoardMapDetail.current
    val online = rememberBoardOnlineStatus()
    val look = mapStyle.ifBlank { "standard" }
    val satellite = look == "satellite"
    val colors = remember(look, designColors) { sketchColorsFor(look, designColors) }
    val routeColor = if (isAtlas) Color(0xFF1F7FA3) else Color(0xFF18786B)

    val located =
        remember(stops) {
            stops.filter { !it.isNull("lng") && !it.isNull("lat") && it.dNullable("lng") != null && it.dNullable("lat") != null }
        }
    val view =
        remember(location, anchor, located, box, w, h) {
            when {
                location != null ->
                    geoFit(
                        points = listOf(location),
                        box = BoardRect(anchor?.x ?: (w / 2.0), anchor?.y ?: (h / 2.0), 0.0, 0.0),
                        w = w,
                        h = h,
                        singleZoom = 16,
                    )
                located.isNotEmpty() && box != null ->
                    geoFit(
                        points = located.map { it.getDouble("lng") to it.getDouble("lat") },
                        box = box,
                        w = w,
                        h = h,
                    )
                else -> null
            }
        }

    var failedStatic by remember(view, w, h, store.staticMapAvailable) { mutableStateOf(false) }
    var failedTiles by remember(view, w, h, satellite) { mutableStateOf(false) }
    var failedLabels by remember(view, w, h) { mutableStateOf(false) }

    val mode =
        resolveMapSketchMode(
            detail = detail,
            hasView = view != null,
            online = online,
            mapStyle = look,
            staticOk = store.staticMapAvailable,
            failedStatic = failedStatic,
            failedTiles = failedTiles,
        )
    val useStatic = mode != MapSketchMode.SKETCH
    val showOfflineBadge = shouldShowMapOfflineBadge(detail, view != null, mode, look)

    var staticBitmap by remember(mode, view, w, h, store.api.baseUrl) { mutableStateOf<ImageBitmap?>(null) }
    if (mode == MapSketchMode.STATIC && view != null) {
        val url = remember(store.api.baseUrl, view, w, h) { staticMapUrl(store.api.baseUrl, view, w, h) }
        LaunchedEffect(url) {
            val loaded = BoardMapTileClient.fetchStaticBitmap(context, store, url)
            if (loaded != null) staticBitmap = loaded else failedStatic = true
        }
    }

    val tiles = remember(mode, view, w, h) { if (mode == MapSketchMode.TILES && view != null) geoTiles(view, w, h) else emptyList() }
    val tileBitmaps = remember(view, w, h, satellite) { mutableStateMapOf<String, ImageBitmap>() }
    val labelBitmaps = remember(view, w, h, satellite) { mutableStateMapOf<String, ImageBitmap>() }

    if (mode == MapSketchMode.TILES && tiles.isNotEmpty()) {
        LaunchedEffect(tiles, satellite) {
            var anyFailed = false
            for (t in tiles) {
                val key = "${if (satellite) "sat" else "vec"}:${t.z}/${t.x}/${t.y}"
                if (tileBitmaps.containsKey(key)) continue
                val url = if (satellite) satelliteTileUrl(t, labels = false) else rasterTileUrl(t)
                val bmp = BoardMapTileClient.fetchTileBitmap(context, url)
                if (bmp != null) tileBitmaps[key] = bmp else anyFailed = true
            }
            if (anyFailed && tileBitmaps.isEmpty()) {
                failedTiles = true
            }
        }
        if (satellite && !failedLabels) {
            LaunchedEffect(tiles, failedLabels) {
                var anyLabelFailed = false
                for (t in tiles) {
                    val key = "lbl:${t.z}/${t.x}/${t.y}"
                    if (labelBitmaps.containsKey(key)) continue
                    val bmp = BoardMapTileClient.fetchTileBitmap(context, satelliteTileUrl(t, labels = true))
                    if (bmp != null) labelBitmaps[key] = bmp else anyLabelFailed = true
                }
                if (anyLabelFailed && labelBitmaps.isEmpty()) {
                    failedLabels = true
                }
            }
        }
    }

    val mapFilter = remember(look, darkTheme) { buildRealMapColorFilter(look, darkTheme) }
    val sketchDrawing = remember(seed, w, h) { generateMapSketchDrawing(seed, w, h) }

    val projectPoints: (List<Pair<Double, Double>>) -> List<Pair<Double, Double>> = { pts ->
        if (useStatic && view != null) geoProject(pts, view, w, h)
        else project(pts, box ?: BoardRect(0.0, 0.0, w, h))
    }

    val projectedStops =
        remember(located, box, useStatic, view, w, h) {
            if (located.isNotEmpty() && box != null) {
                projectPoints(located.map { it.getDouble("lng") to it.getDouble("lat") })
            } else {
                emptyList()
            }
        }

    Box(
        modifier =
            modifier
                .fillMaxSize()
                .background(if (satellite) Color(0xFF2C3A30) else colors.land)
                .clipToBounds()
    ) {
        when {
            mode == MapSketchMode.STATIC && staticBitmap != null -> {
                Image(
                    bitmap = staticBitmap!!,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    colorFilter = mapFilter,
                    modifier = Modifier.fillMaxSize(),
                )
            }
            mode == MapSketchMode.TILES && tileBitmaps.isNotEmpty() -> {
                Box(Modifier.fillMaxSize().clipToBounds()) {
                    for (t in tiles) {
                        val key = "${if (satellite) "sat" else "vec"}:${t.z}/${t.x}/${t.y}"
                        val bmp = tileBitmaps[key] ?: continue
                        Image(
                            bitmap = bmp,
                            contentDescription = null,
                            contentScale = ContentScale.FillBounds,
                            colorFilter = mapFilter,
                            modifier =
                                Modifier.offset {
                                        IntOffset(
                                            (t.left * density).roundToInt(),
                                            (t.top * density).roundToInt(),
                                        )
                                    }
                                    .size((t.size * 1.01).dp),
                        )
                    }
                    if (satellite && !failedLabels) {
                        for (t in tiles) {
                            val bmp = labelBitmaps["lbl:${t.z}/${t.x}/${t.y}"] ?: continue
                            Image(
                                bitmap = bmp,
                                contentDescription = null,
                                contentScale = ContentScale.FillBounds,
                                colorFilter = mapFilter,
                                modifier =
                                    Modifier.offset {
                                            IntOffset(
                                                (t.left * density).roundToInt(),
                                                (t.top * density).roundToInt(),
                                            )
                                        }
                                        .size((t.size * 1.01).dp),
                            )
                        }
                    }
                }
            }
            else -> {
                Canvas(Modifier.fillMaxSize()) {
                    drawRect(colors.land)
                    val cx = (sketchDrawing.w / 2.0).dp.toPx()
                    val cy = (sketchDrawing.h / 2.0).dp.toPx()
                    val radius = kotlin.math.max(sketchDrawing.w, sketchDrawing.h).dp.toPx()
                    withTransform({ rotate(sketchDrawing.angleDeg.toFloat(), pivot = Offset(cx, cy)) }) {
                        for (b in sketchDrawing.blocks) {
                            val rx = 5.dp.toPx()
                            drawRoundRect(
                                color = colors.block,
                                topLeft = Offset(b.x.toFloat().dp.toPx(), b.y.toFloat().dp.toPx()),
                                size = Size(b.w.toFloat().dp.toPx(), b.h.toFloat().dp.toPx()),
                                cornerRadius = CornerRadius(rx, rx),
                            )
                        }
                        // Park blob: M px py c20-14 44-6 50 12 s-10 34-30 34 -36-30-20-46 Z
                        val px0 = sketchDrawing.parkX.toFloat().dp.toPx()
                        val py0 = sketchDrawing.parkY.toFloat().dp.toPx()
                        val dScale = 1.dp.toPx()
                        val parkPath =
                            Path().apply {
                                moveTo(px0, py0)
                                relativeCubicTo(20f * dScale, -14f * dScale, 44f * dScale, -6f * dScale, 50f * dScale, 12f * dScale)
                                relativeCubicTo(-10f * dScale, 18f * dScale, -10f * dScale, 34f * dScale, -30f * dScale, 34f * dScale)
                                relativeCubicTo(-20f * dScale, 0f, -36f * dScale, -30f * dScale, -20f * dScale, -46f * dScale)
                                close()
                            }
                        drawPath(parkPath, colors.park)

                        // River cubic curve
                        val waterPath =
                            Path().apply {
                                moveTo(-radius, sketchDrawing.waterStartY.toFloat().dp.toPx())
                                relativeCubicTo(
                                    sketchDrawing.waterSpan1X.toFloat().dp.toPx(),
                                    -30f * dScale,
                                    sketchDrawing.waterSpan3X.toFloat().dp.toPx(),
                                    34f * dScale,
                                    3f * radius,
                                    -10f * dScale,
                                )
                            }
                        drawPath(
                            waterPath,
                            colors.water,
                            style = Stroke(width = sketchDrawing.waterStrokeWidth.toFloat().dp.toPx(), cap = StrokeCap.Round),
                        )

                        // Minor road grid
                        val minorStroke = 3.dp.toPx()
                        for (road in sketchDrawing.minorRoads) {
                            drawLine(
                                color = colors.road,
                                start = Offset(road.x1.toFloat().dp.toPx(), road.y1.toFloat().dp.toPx()),
                                end = Offset(road.x2.toFloat().dp.toPx(), road.y2.toFloat().dp.toPx()),
                                strokeWidth = minorStroke,
                            )
                        }

                        // Major quadratic roads
                        val majorStroke = 6.dp.toPx()
                        for (mj in listOf(sketchDrawing.majorHorizontal, sketchDrawing.majorVertical)) {
                            val p =
                                Path().apply {
                                    moveTo(mj.x1.toFloat().dp.toPx(), mj.y1.toFloat().dp.toPx())
                                    quadraticTo(
                                        mj.cx.toFloat().dp.toPx(),
                                        mj.cy.toFloat().dp.toPx(),
                                        mj.x2.toFloat().dp.toPx(),
                                        mj.y2.toFloat().dp.toPx(),
                                    )
                                }
                            drawPath(p, colors.major, style = Stroke(width = majorStroke))
                        }
                    }
                }
            }
        }

        // Route legs & stops overlay
        if (located.isNotEmpty() && box != null && projectedStops.isNotEmpty()) {
            val posMap = LinkedHashMap<String, Pair<Double, Double>>(located.size)
            located.forEachIndexed { i, s -> posMap[s.s("id")] = projectedStops[i] }

            if (legs.isNotEmpty()) {
                Canvas(Modifier.fillMaxSize()) {
                    val haloStroke = Stroke(width = 7.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
                    val routeStroke = Stroke(width = 3.5.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
                    val dashedEffect = PathEffect.dashPathEffect(floatArrayOf(1.dp.toPx(), 7.dp.toPx()))
                    val dashedHalo =
                        Stroke(width = 7.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round, pathEffect = dashedEffect)
                    val dashedRoute =
                        Stroke(width = 3.5.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round, pathEffect = dashedEffect)

                    for (leg in legs) {
                        val p = posMap[leg.s("fromId")] ?: continue
                        val q = posMap[leg.s("toId")] ?: continue
                        val pathArr = leg.optJSONArray("path")
                        val legPath = Path()
                        if (pathArr != null && pathArr.length() > 1) {
                            val rawPts = mutableListOf<Pair<Double, Double>>()
                            for (k in 0 until pathArr.length()) {
                                val pair = pathArr.optJSONArray(k) ?: continue
                                val lng = (pair.opt(0) as? Number)?.toDouble() ?: continue
                                val lat = (pair.opt(1) as? Number)?.toDouble() ?: continue
                                rawPts.add(lng to lat)
                            }
                            if (rawPts.size > 1) {
                                val projected = projectPoints(rawPts)
                                legPath.moveTo(projected[0].first.dp.toPx(), projected[0].second.dp.toPx())
                                for (k in 1 until projected.size) {
                                    legPath.lineTo(projected[k].first.dp.toPx(), projected[k].second.dp.toPx())
                                }
                            }
                        } else {
                            val mx = (p.first + q.first) / 2.0 + (q.second - p.second) * 0.18
                            val my = (p.second + q.second) / 2.0 - (q.first - p.first) * 0.18
                            legPath.moveTo(p.first.dp.toPx(), p.second.dp.toPx())
                            legPath.quadraticTo(mx.dp.toPx(), my.dp.toPx(), q.first.dp.toPx(), q.second.dp.toPx())
                        }
                        val hasRoute = leg.optBoolean("hasRoute", false)
                        drawPath(legPath, Color.White.copy(alpha = 0.9f), style = if (hasRoute) haloStroke else dashedHalo)
                        drawPath(legPath, routeColor, style = if (hasRoute) routeStroke else dashedRoute)
                    }
                }
            }

            // Numbered stop circles
            for (i in located.indices) {
                val stop = located[i]
                val pt = projectedStops[i]
                val skyHex = stop.optJSONObject("sky")?.s("c")
                val stopColor = parseWidgetColorHex(skyHex, routeColor)
                Box(
                    modifier =
                        Modifier.offset {
                                IntOffset(
                                    ((pt.first - 11.0) * density).roundToInt(),
                                    ((pt.second - 11.0) * density).roundToInt(),
                                )
                            }
                            .size(22.dp)
                            .shadow(2.dp, CircleShape)
                            .clip(CircleShape)
                            .background(stopColor)
                            .border(2.5.dp, Color.White, CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = stop.optInt("n", i + 1).toString(),
                        color = Color(0xFF10151A),
                        fontSize = 11.sp,
                        fontWeight = FontWeight.ExtraBold,
                    )
                }
            }
        }

        if (showOfflineBadge) {
            Box(
                modifier =
                    Modifier.align(Alignment.BottomEnd)
                        .padding(end = 8.dp, bottom = 8.dp)
                        .clip(RoundedCornerShape(999.dp))
                        .background(colors.surface.copy(alpha = 0.86f))
                        .padding(horizontal = 7.dp, vertical = 2.dp)
            ) {
                Text(
                    text = if (!online) "离线" else "地图未载入",
                    color = colors.muted,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                )
            }
        }
    }
}
