package wang.jscloud.journey

import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import android.graphics.RenderEffect
import android.graphics.Shader
import android.os.Build
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AccountBalanceWallet
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Flight
import androidx.compose.material.icons.outlined.LocationOn
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Route
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.Locale
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlinx.coroutines.delay
import org.json.JSONObject

private data class WidgetUiTheme(
    val surface: Color,
    val text: Color,
    val muted: Color,
    val selected: Color,
    val accent: Color,
    val border: Color,
    val mapLand: Color,
)

private fun resolveWidgetUiTheme(
    mapStyle: String,
    designColors: DesignTokens.Colors,
): WidgetUiTheme =
    when (mapStyle) {
        "dark" ->
            WidgetUiTheme(
                surface = Color(0xFF18212B),
                text = Color(0xFFE6ECF1),
                muted = Color(0xFFA1ADB9),
                selected = Color(0xFF263844),
                accent = Color(0xFF8FCBB0),
                border = Color(0x33FFFFFF),
                mapLand = Color(0xFF232F45),
            )
        "light" ->
            WidgetUiTheme(
                surface = Color(0xFFFFFFFF),
                text = Color(0xFF22302A),
                muted = Color(0xFF5E6A63),
                selected = Color(0xFFDCEBDD),
                accent = Color(0xFF2F6B57),
                border = Color(0xFFDCE2D9),
                mapLand = Color(0xFFF3F3F0),
            )
        else ->
            WidgetUiTheme(
                surface = designColors.surface,
                text = designColors.text,
                muted = designColors.muted,
                selected = designColors.selected,
                accent = designColors.primary,
                border = designColors.border,
                mapLand = designColors.mapLand,
            )
    }

@Composable
fun BoardWidgetView(
    item: JSONObject,
    snapshot: JSONObject?,
    store: JourneyStore,
    designColors: DesignTokens.Colors,
    palette: JourneyPalette,
    dark: Boolean,
    modifier: Modifier = Modifier,
) {
    val content = itemContentObj(item)
    val style = itemStyleObj(item)
    val kind = content.s("kind")
    val sizeCode = widgetSize(item)
    val (baseW, baseH) = WIDGET_SIZES[sizeCode] ?: (168 to 168)
    val frame = itemFrameRect(item)
    val fw = if (frame.w > 0.0) frame.w else baseW.toDouble()
    val fh = if (frame.h > 0.0) frame.h else baseH.toDouble()
    val wk = (fw / baseW.toDouble()).toFloat()

    // Minute bucket keeps time-dependent models (countdown, clock, today highlight) fresh
    var minuteBucket by remember { mutableLongStateOf(System.currentTimeMillis() / 60000L) }
    val timeSensitive = kind in setOf("countdown", "clock", "expense", "day", "activity")
    LaunchedEffect(timeSensitive) {
        if (!timeSensitive) return@LaunchedEffect
        while (true) {
            val nowMs = System.currentTimeMillis()
            val nextMinuteDelay = 60000L - (nowMs % 60000L) + 50L
            delay(nextMinuteDelay)
            minuteBucket = System.currentTimeMillis() / 60000L
        }
    }

    val safeSnapshot = snapshot ?: JSONObject()
    val deps = remember(safeSnapshot, item, sizeCode, item.s("linkedActivityId")) {
        widgetDeps(safeSnapshot, item)
    }
    val model =
        remember(deps, kind, sizeCode, item.s("linkedActivityId"), minuteBucket) {
            widgetModel(safeSnapshot, item, now = System.currentTimeMillis())
        }

    val isGone = model.optBoolean("gone", false)
    val variant = style.s("variant").ifBlank { "plain" }
    val mapStyle = style.s("mapStyle").ifBlank { "standard" }
    val isMap = kind in MAP_WIDGET_KINDS
    val isAtlas = store.user?.o("preferences")?.s("palette") == "atlas"
    val cornerRadius =
        when {
            isMap && variant == "flat" -> 14.dp
            isMap && variant == "polaroid" -> 6.dp
            else -> 30.dp
        }
    val shape = RoundedCornerShape(cornerRadius)
    val isReceipt = kind == "expense" && variant == "receipt"
    val uiTheme = resolveWidgetUiTheme(if (isMap) mapStyle else "standard", designColors)

    val grayscaleEffect =
        remember(isGone) {
            if (isGone && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val cm = android.graphics.ColorMatrix().apply { setSaturation(0.05f) }
                RenderEffect.createColorFilterEffect(ColorMatrixColorFilter(cm)).asComposeRenderEffect()
            } else {
                null
            }
        }

    Box(modifier = modifier.size(fw.dp, fh.dp), contentAlignment = Alignment.TopStart) {
        if (isGone) {
            val outerCorner = (cornerRadius.value * wk + 3f * wk).dp
            Canvas(Modifier.fillMaxSize()) {
                val offsetPx = (3.dp.toPx() * wk)
                val dashPx = floatArrayOf(5.dp.toPx() * wk, 4.dp.toPx() * wk)
                drawRoundRect(
                    color = designColors.muted,
                    topLeft = Offset(-offsetPx, -offsetPx),
                    size = Size(size.width + offsetPx * 2f, size.height + offsetPx * 2f),
                    cornerRadius = CornerRadius(outerCorner.toPx(), outerCorner.toPx()),
                    style = Stroke(width = (2.dp.toPx() * wk), pathEffect = PathEffect.dashPathEffect(dashPx)),
                )
            }
        }

        Box(
            modifier =
                Modifier.wrapContentSize(Alignment.TopStart, unbounded = true)
                    .size(baseW.dp, baseH.dp)
                    .graphicsLayer {
                        transformOrigin = TransformOrigin(0f, 0f)
                        scaleX = wk
                        scaleY = wk
                        if (grayscaleEffect != null) {
                            renderEffect = grayscaleEffect
                        }
                        if (isGone) alpha = 0.86f
                    }
                    .then(if (isReceipt) Modifier else Modifier.shadow(if (isMap && variant == "flat") 0.dp else 8.dp, shape).clip(shape))
        ) {
            when (kind) {
                "activity" -> ActivityWidgetContent(model, isGone, designColors)
                "day" -> DayWidgetContent(model, isGone, designColors)
                "place" -> PlaceWidgetContent(model, isGone, mapStyle, store, designColors, uiTheme, dark, isAtlas)
                "places" -> PlacesWidgetContent(model, isGone, mapStyle, store, designColors, uiTheme, dark, isAtlas)
                "route" -> RouteWidgetContent(item, model, isGone, mapStyle, store, designColors, uiTheme, dark, isAtlas)
                "countdown" -> CountdownWidgetContent(model, variant, designColors)
                "clock" -> ClockWidgetContent(model, variant)
                "expense" -> ExpenseWidgetContent(model, variant, designColors, uiTheme)
                else -> UnknownWidgetContent(uiTheme)
            }

            // Map card variant border overlay (polaroid / outline / flat)
            if (isMap) {
                val borderColor =
                    when (variant) {
                        "polaroid" -> Color(0xFFFFFDF7)
                        "outline" -> parseWidgetColorHex(model.s("markColorHex"), designColors.primary)
                        "flat" -> uiTheme.text.copy(alpha = 0.16f)
                        else -> null
                    }
                val borderWidth =
                    when (variant) {
                        "polaroid" -> 9.dp
                        "outline" -> 3.dp
                        "flat" -> 1.dp
                        else -> 0.dp
                    }
                if (borderColor != null && borderWidth > 0.dp) {
                    Box(Modifier.fillMaxSize().border(borderWidth, borderColor, shape))
                }
            }

            if (isGone) {
                Box(
                    modifier =
                        Modifier.align(Alignment.TopEnd)
                            .padding(top = 12.dp, end = 12.dp)
                            .clip(RoundedCornerShape(999.dp))
                            .background(Color(0xAA000000))
                            .padding(horizontal = 9.dp, vertical = 3.dp)
                            .semantics { testTag = "widget-gone-pill" }
                ) {
                    Text(
                        text = "已移除",
                        color = Color.White,
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }
        }
    }
}

@Composable
private fun WidgetGlassPill(
    text: String,
    bgColor: Color = Color(0x2EFFFFFF),
    textColor: Color = Color.White,
    modifier: Modifier = Modifier,
    leadingIcon: @Composable (() -> Unit)? = null,
) {
    Row(
        modifier =
            modifier
                .height(22.dp)
                .clip(RoundedCornerShape(999.dp))
                .background(bgColor)
                .padding(horizontal = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        if (leadingIcon != null) leadingIcon()
        Text(
            text = text,
            color = textColor,
            fontSize = 11.5.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun UnknownWidgetContent(uiTheme: WidgetUiTheme) {
    Box(
        Modifier.fillMaxSize().background(uiTheme.surface).padding(16.dp),
        contentAlignment = Alignment.CenterStart,
    ) {
        Text("未知小组件", color = uiTheme.text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
    }
}

// ============================================================================
// 1. Activity Widget (S 168x168, M 352x168)
// ============================================================================

@Composable
private fun ActivityWidgetContent(
    model: JSONObject,
    isGone: Boolean,
    designColors: DesignTokens.Colors,
) {
    val size = model.s("size").ifEmpty { "S" }
    val skyObj = model.optJSONObject("sky") ?: JSONObject()
    val aColor =
        if (skyObj.optBoolean("none", false) || !skyObj.s("a").startsWith("#")) designColors.widgetBrandA
        else parseWidgetColorHex(skyObj.s("a"), designColors.widgetBrandA)
    val bColor =
        if (skyObj.optBoolean("none", false) || !skyObj.s("b").startsWith("#")) designColors.widgetBrandB
        else parseWidgetColorHex(skyObj.s("b"), designColors.widgetBrandB)
    val orbColor = parseWidgetColorHex(skyObj.s("orb"), Color.White)
    val orbX = skyObj.d("x", 78.0).toFloat() / 100f
    val orbY = skyObj.d("y", 26.0).toFloat() / 100f
    val isNight = skyObj.optBoolean("night", false)

    val dayText = model.s("dayLabel") + if (model.s("dateLabel").isNotEmpty()) " · ${model.s("dateLabel")}" else ""
    val indexNum = if (!model.isNull("index") && model.has("index")) model.optInt("index") else null
    val timeObj = model.optJSONObject("time") ?: JSONObject()
    val isPrecise = timeObj.optBoolean("precise", false)
    val mainTime = if (!timeObj.isNull("start") && timeObj.s("start").isNotEmpty()) timeObj.s("start") else timeObj.s("text").ifEmpty { "时间待定" }
    val endTime = if (!timeObj.isNull("end")) timeObj.s("end") else ""
    val title = model.s("title").ifEmpty { "日程" }
    val placeName = model.s("placeName")
    val bufferBefore = if (!model.isNull("bufferBefore") && model.has("bufferBefore")) model.optInt("bufferBefore") else null
    val legText = model.s("legText")
    val notes = model.s("notes")
    val strikeDeco = if (isGone) TextDecoration.LineThrough else TextDecoration.None

    Box(
        Modifier.fillMaxSize()
            .background(Brush.linearGradient(listOf(aColor, bColor), start = Offset(0f, 0f), end = Offset(180f, 500f)))
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val ox = sizeWidthPx(orbX)
            val oy = sizeHeightPx(orbY)
            val orbR = 75.dp.toPx()
            drawCircle(
                brush =
                    Brush.radialGradient(
                        0f to orbColor,
                        0.18f to orbColor,
                        0.34f to orbColor.copy(alpha = 0.45f),
                        0.62f to Color.Transparent,
                        center = Offset(ox, oy),
                        radius = orbR,
                    ),
                center = Offset(ox, oy),
                radius = orbR,
            )
            if (isNight) {
                val starCoords = listOf(0.20f to 0.30f, 0.70f to 0.18f, 0.85f to 0.55f, 0.40f to 0.62f, 0.55f to 0.35f, 0.10f to 0.75f)
                starCoords.forEachIndexed { idx, (sx, sy) ->
                    drawCircle(
                        color = Color.White.copy(alpha = 0.48f),
                        radius = (if (idx % 2 == 0) 1.2f else 1.0f).dp.toPx(),
                        center = Offset(this.size.width * sx, this.size.height * sy),
                    )
                }
            }
            // Soft hills at bottom
            drawOval(
                color = Color(0x2E000000),
                topLeft = Offset(-this.size.width * 0.1f, this.size.height - 64.dp.toPx()),
                size = Size(this.size.width * 1.2f, 110.dp.toPx()),
            )
            drawOval(
                color = Color(0x24000000),
                topLeft = Offset(this.size.width * 0.3f, this.size.height - 48.dp.toPx()),
                size = Size(this.size.width * 1.1f, 110.dp.toPx()),
            )
        }

        if (size == "S") {
            Column(Modifier.fillMaxSize().padding(start = 16.dp, top = 14.dp, end = 16.dp, bottom = 15.dp)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    if (dayText.isNotEmpty()) WidgetGlassPill(dayText) else Spacer(Modifier.width(1.dp))
                    if (indexNum != null) {
                        Box(
                            Modifier.size(24.dp).clip(CircleShape).background(Color.White),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(indexNum.toString(), color = bColor, fontSize = 12.5.sp, fontWeight = FontWeight.ExtraBold)
                        }
                    }
                }
                Spacer(Modifier.weight(1f))
                Text(
                    text = mainTime,
                    color = Color.White,
                    fontSize = if (isPrecise) 32.sp else 24.sp,
                    fontWeight = FontWeight.Bold,
                    lineHeight = 32.sp,
                    maxLines = 1,
                )
                if (endTime.isNotEmpty()) {
                    Text(
                        text = endTime,
                        color = Color.White.copy(alpha = 0.88f),
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
                Text(
                    text = title,
                    color = Color.White.copy(alpha = if (isGone) 0.75f else 1f),
                    fontSize = 15.5.sp,
                    fontWeight = FontWeight.Bold,
                    lineHeight = 19.sp,
                    textDecoration = strikeDeco,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 5.dp),
                )
                if (placeName.isNotEmpty()) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        modifier = Modifier.padding(top = 3.dp),
                    ) {
                        Icon(Icons.Outlined.LocationOn, contentDescription = null, tint = Color.White.copy(alpha = 0.92f), modifier = Modifier.size(13.dp))
                        Text(placeName, color = Color.White.copy(alpha = 0.92f), fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        } else {
            Row(
                Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 14.dp),
                horizontalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Column(Modifier.width(132.dp).fillMaxHeight()) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        if (dayText.isNotEmpty()) WidgetGlassPill(dayText) else Spacer(Modifier.width(1.dp))
                        if (indexNum != null) {
                            Box(
                                Modifier.size(24.dp).clip(CircleShape).background(Color.White),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(indexNum.toString(), color = bColor, fontSize = 12.5.sp, fontWeight = FontWeight.ExtraBold)
                            }
                        }
                    }
                    Spacer(Modifier.weight(1f))
                    Text(
                        text = mainTime,
                        color = Color.White,
                        fontSize = if (isPrecise) 32.sp else 24.sp,
                        fontWeight = FontWeight.Bold,
                        lineHeight = 32.sp,
                        maxLines = 1,
                    )
                    if (endTime.isNotEmpty()) {
                        Text(endTime, color = Color.White.copy(alpha = 0.88f), fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold)
                    }
                    if (isPrecise) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                            modifier = Modifier.padding(top = 4.dp),
                        ) {
                            Icon(Icons.Outlined.Lock, contentDescription = null, tint = Color.White.copy(alpha = 0.8f), modifier = Modifier.size(12.dp))
                            Text("按具体时间", color = Color.White.copy(alpha = 0.8f), fontSize = 11.5.sp)
                        }
                    }
                }

                Column(
                    modifier =
                        Modifier.weight(1f)
                            .fillMaxHeight()
                            .clip(RoundedCornerShape(20.dp))
                            .background(Color(0x26FFFFFF))
                            .border(1.dp, Color(0x40FFFFFF), RoundedCornerShape(20.dp))
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(5.dp, Alignment.CenterVertically),
                ) {
                    Text(
                        text = title,
                        color = Color.White.copy(alpha = if (isGone) 0.75f else 1f),
                        fontSize = 17.sp,
                        fontWeight = FontWeight.Bold,
                        lineHeight = 21.sp,
                        textDecoration = strikeDeco,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (placeName.isNotEmpty()) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Icon(Icons.Outlined.LocationOn, contentDescription = null, tint = Color.White.copy(alpha = 0.95f), modifier = Modifier.size(13.dp))
                            Text(placeName, color = Color.White.copy(alpha = 0.95f), fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                    if (bufferBefore != null) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Icon(Icons.Outlined.Schedule, contentDescription = null, tint = Color.White.copy(alpha = 0.95f), modifier = Modifier.size(13.dp))
                            Text("提前 $bufferBefore 分钟到场", color = Color.White.copy(alpha = 0.95f), fontSize = 12.sp, maxLines = 1)
                        }
                    }
                    if (legText.isNotEmpty()) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Icon(Icons.Outlined.Route, contentDescription = null, tint = Color.White.copy(alpha = 0.95f), modifier = Modifier.size(13.dp))
                            Text(legText, color = Color.White.copy(alpha = 0.95f), fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    } else if (notes.isNotEmpty()) {
                        Text(notes, color = Color.White.copy(alpha = 0.8f), fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    if (isGone) {
                        Text("已从行程移除，恢复后这里会复原", color = Color.White.copy(alpha = 0.9f), fontSize = 11.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
    }
}

private fun androidx.compose.ui.graphics.drawscope.DrawScope.sizeWidthPx(frac: Float) = size.width * frac
private fun androidx.compose.ui.graphics.drawscope.DrawScope.sizeHeightPx(frac: Float) = size.height * frac

// ============================================================================
// 2. Day Widget (S 168x168, M 352x168, L 352x352)
// ============================================================================

@Composable
private fun DayWidgetContent(
    model: JSONObject,
    isGone: Boolean,
    designColors: DesignTokens.Colors,
) {
    val size = model.s("size").ifEmpty { "S" }
    val dateNumber = if (!model.isNull("dateNumber")) model.optInt("dateNumber").toString() else "–"
    val weekday = model.s("weekday")
    val dayLabel = model.s("dayLabel")
    val count = model.optInt("count", 0)
    val items = model.a("items").rows()
    val bgBrush = Brush.verticalGradient(listOf(designColors.widgetInkA, designColors.widgetInkB))

    Box(Modifier.fillMaxSize().background(bgBrush).padding(horizontal = 15.dp, vertical = 14.dp)) {
        when (size) {
            "S" -> {
                Column(Modifier.fillMaxSize()) {
                    Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                        Text(dateNumber, color = Color.White, fontSize = 40.sp, fontWeight = FontWeight.Light, lineHeight = 38.sp)
                        Column(Modifier.padding(bottom = 2.dp)) {
                            Text(weekday, color = designColors.widgetBrandHi, fontSize = 11.5.sp, fontWeight = FontWeight.Bold)
                            Text(dayLabel, color = Color.White.copy(alpha = 0.6f), fontSize = 11.5.sp)
                        }
                    }
                    Spacer(Modifier.height(10.dp))
                    DayEventsList(items, limit = 2, isGone = isGone)
                }
            }
            "M" -> {
                Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    Column(Modifier.width(92.dp).fillMaxHeight()) {
                        Text(dateNumber, color = Color.White, fontSize = 52.sp, fontWeight = FontWeight.Light, lineHeight = 50.sp)
                        Spacer(Modifier.height(6.dp))
                        Text(weekday, color = designColors.widgetBrandHi, fontSize = 11.5.sp, fontWeight = FontWeight.Bold)
                        Text(dayLabel, color = Color.White.copy(alpha = 0.6f), fontSize = 11.5.sp)
                        Spacer(Modifier.weight(1f))
                        if (count > 0) {
                            Text("$count 项安排", color = Color.White.copy(alpha = 0.55f), fontSize = 11.sp)
                        }
                    }
                    Box(Modifier.weight(1f).fillMaxHeight(), contentAlignment = Alignment.CenterStart) {
                        DayEventsList(items, limit = 3, isGone = isGone)
                    }
                }
            }
            else -> {
                Column(Modifier.fillMaxSize()) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                        Text(dateNumber, color = Color.White, fontSize = 42.sp, fontWeight = FontWeight.Light, lineHeight = 38.sp)
                        Column(Modifier.padding(bottom = 2.dp)) {
                            Text(weekday, color = designColors.widgetBrandHi, fontSize = 11.5.sp, fontWeight = FontWeight.Bold)
                            Text(dayLabel, color = Color.White.copy(alpha = 0.6f), fontSize = 11.5.sp)
                        }
                        Spacer(Modifier.weight(1f))
                        if (count > 0) {
                            Text("$count 项安排", color = Color.White.copy(alpha = 0.55f), fontSize = 11.sp, modifier = Modifier.padding(bottom = 3.dp))
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    if (items.isEmpty()) {
                        Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.CenterStart) {
                            Text("这天还没有安排", color = Color.White.copy(alpha = 0.5f), fontSize = 13.sp)
                        }
                    } else {
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            val shown = items.take(4)
                            shown.forEachIndexed { idx, a ->
                                val skyColor = parseWidgetColorHex(a.optJSONObject("sky")?.s("c"), Color(0xFF9FB3C8))
                                val legIn = a.s("legIn")
                                if (idx > 0) {
                                    Row(
                                        modifier =
                                            Modifier.padding(start = 10.dp)
                                                .border(0.dp, Color.Transparent)
                                                .padding(start = 21.dp, top = 2.dp, bottom = 3.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                                    ) {
                                        if (legIn.isNotEmpty()) {
                                            Icon(Icons.Outlined.Route, contentDescription = null, tint = Color.White.copy(alpha = 0.6f), modifier = Modifier.size(11.dp))
                                            Text(legIn, color = Color.White.copy(alpha = 0.6f), fontSize = 10.5.sp)
                                        }
                                    }
                                }
                                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.Top) {
                                    Box(Modifier.size(22.dp).clip(CircleShape).background(skyColor), contentAlignment = Alignment.Center) {
                                        Text((idx + 1).toString(), color = Color(0xFF10151A), fontSize = 11.5.sp, fontWeight = FontWeight.ExtraBold)
                                    }
                                    Column(Modifier.weight(1f)) {
                                        val meta = listOf(a.s("timeText").ifEmpty { "时间待定" }, a.s("placeName")).filter { it.isNotEmpty() }.joinToString(" · ")
                                        Text(meta, color = lerpWidgetColor(skyColor, Color.White, 0.55f), fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        Text(
                                            a.s("title"),
                                            color = Color.White,
                                            fontSize = 14.sp,
                                            fontWeight = FontWeight.Bold,
                                            textDecoration = if (isGone) TextDecoration.LineThrough else TextDecoration.None,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                }
                            }
                            if (items.size > 4) {
                                Text("还有 ${items.size - 4} 项", color = Color.White.copy(alpha = 0.5f), fontSize = 11.sp, modifier = Modifier.padding(top = 4.dp, start = 4.dp))
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DayEventsList(items: List<JSONObject>, limit: Int, isGone: Boolean) {
    if (items.isEmpty()) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.CenterStart) {
            Text("这天还没有安排", color = Color.White.copy(alpha = 0.5f), fontSize = 13.sp)
        }
        return
    }
    Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
        items.take(limit).forEach { a ->
            val accent = parseWidgetColorHex(a.optJSONObject("sky")?.s("c"), Color(0xFF9FB3C8))
            Row(
                modifier =
                    Modifier.fillMaxWidth()
                        .clip(RoundedCornerShape(7.dp))
                        .background(accent.copy(alpha = 0.26f))
                        .padding(horizontal = 6.dp, vertical = 5.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                Box(Modifier.width(3.dp).height(26.dp).clip(RoundedCornerShape(2.dp)).background(accent))
                Column(Modifier.weight(1f)) {
                    Text(
                        text = a.s("title"),
                        color = lerpWidgetColor(accent, Color.White, 0.55f),
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold,
                        textDecoration = if (isGone) TextDecoration.LineThrough else TextDecoration.None,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    val meta = listOf(a.s("timeText"), a.s("placeName")).filter { it.isNotEmpty() }.joinToString(" · ").ifEmpty { "时间地点未定" }
                    Text(
                        text = meta,
                        color = lerpWidgetColor(accent, Color.White, 0.40f).copy(alpha = 0.85f),
                        fontSize = 11.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
        if (items.size > limit) {
            Text("还有 ${items.size - limit} 项", color = Color.White.copy(alpha = 0.5f), fontSize = 11.sp, modifier = Modifier.padding(start = 4.dp))
        }
    }
}

private fun lerpWidgetColor(a: Color, b: Color, t: Float): Color =
    Color(
        red = a.red + (b.red - a.red) * t,
        green = a.green + (b.green - a.green) * t,
        blue = a.blue + (b.blue - a.blue) * t,
        alpha = a.alpha + (b.alpha - a.alpha) * t,
    )

// ============================================================================
// 3. Place Widget (S 168x168, M 352x168)
// ============================================================================

@Composable
private fun PlaceWidgetContent(
    model: JSONObject,
    isGone: Boolean,
    mapStyle: String,
    store: JourneyStore,
    designColors: DesignTokens.Colors,
    uiTheme: WidgetUiTheme,
    dark: Boolean,
    isAtlas: Boolean,
) {
    val size = model.s("size").ifEmpty { "S" }
    val mc = parseWidgetColorHex(model.s("markColorHex"), Color(0xFFFFA000))
    val markPath = model.s("markPath").ifEmpty { WIDGET_MARK_PATHS.getValue("star") }
    val lng = model.dNullable("lng")
    val lat = model.dNullable("lat")
    val loc = if (lng != null && lat != null) lng to lat else null
    val scheduled = model.optJSONObject("scheduled")
    val ok = !isGone && scheduled != null
    val seed = model.s("favoriteId").ifEmpty { model.s("name").ifEmpty { "place" } }
    val name = model.s("name").ifEmpty { "地点" }
    val address = model.s("address")
    val category = model.s("category")
    val strikeDeco = if (isGone) TextDecoration.LineThrough else TextDecoration.None

    val pinX = 84.dp
    val pinY = if (size == "S") 67.dp else 91.dp
    val mapW = if (size == "S") 168.0 else 168.0

    Box(Modifier.fillMaxSize().background(uiTheme.mapLand)) {
        Box(Modifier.size(mapW.dp, 168.dp)) {
            BoardMapSketch(
                seed = seed,
                w = mapW,
                h = 168.0,
                location = loc,
                anchor = BoardPoint(84.0, if (size == "S") 67.0 else 91.0),
                mapStyle = mapStyle,
                store = store,
                designColors = designColors,
                darkTheme = dark,
                isAtlas = isAtlas,
            )
            // Pulse shadow + Teardrop SVG Pin centered at (pinX, pinY)
            Canvas(
                modifier =
                    Modifier.offset(x = pinX - 27.dp, y = pinY - 11.dp)
                        .size(width = 54.dp, height = 22.dp)
            ) {
                drawOval(
                    brush = Brush.radialGradient(listOf(mc.copy(alpha = 0.45f), Color.Transparent)),
                )
            }
            PlacePinMarker(
                color = mc,
                markPathData = markPath,
                modifier = Modifier.offset(x = pinX - 19.dp, y = pinY - 48.dp).size(38.dp, 48.dp),
            )
        }

        if (size == "S") {
            if (category.isNotEmpty() && !isGone) {
                WidgetGlassPill(
                    text = category,
                    bgColor = uiTheme.surface.copy(alpha = 0.82f),
                    textColor = uiTheme.text,
                    modifier = Modifier.align(Alignment.TopStart).padding(start = 12.dp, top = 12.dp),
                )
            }
            if (ok && scheduled != null) {
                WidgetGlassPill(
                    text = scheduled.s("dayLabel"),
                    bgColor = mc,
                    textColor = Color.White,
                    modifier = Modifier.align(Alignment.TopEnd).padding(end = 12.dp, top = 12.dp),
                    leadingIcon = { Icon(Icons.Outlined.Check, contentDescription = null, tint = Color.White, modifier = Modifier.size(12.dp)) },
                )
            }
            Column(
                modifier =
                    Modifier.align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .background(Brush.verticalGradient(listOf(Color.Transparent, uiTheme.mapLand.copy(alpha = 0.92f))))
                        .padding(start = 14.dp, end = 14.dp, top = 26.dp, bottom = 12.dp),
            ) {
                Text(
                    text = name,
                    color = uiTheme.text,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold,
                    textDecoration = strikeDeco,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                val subAddr = if (isGone) "已从收藏移除" else address
                if (subAddr.isNotEmpty()) {
                    Text(
                        text = subAddr,
                        color = uiTheme.muted,
                        fontSize = 11.5.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(top = 2.dp),
                    )
                }
            }
        } else {
            Column(
                modifier =
                    Modifier.padding(start = 168.dp)
                        .fillMaxSize()
                        .background(uiTheme.surface)
                        .padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 14.dp),
                verticalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                Text(category.ifEmpty { "收藏地点" }, color = mc, fontSize = 11.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                Text(
                    text = name,
                    color = uiTheme.text,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold,
                    lineHeight = 22.sp,
                    textDecoration = strikeDeco,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                if (address.isNotEmpty()) {
                    Text(address, color = uiTheme.muted, fontSize = 11.5.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
                Spacer(Modifier.weight(1f))
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (isGone) {
                        Text("已从收藏移除，恢复后这里会复原", color = uiTheme.muted, fontSize = 11.5.sp, maxLines = 2)
                    } else if (ok && scheduled != null) {
                        Icon(Icons.Outlined.Check, contentDescription = null, tint = mc, modifier = Modifier.size(13.dp))
                        Text("已安排 · ${scheduled.s("dayLabel")}", color = mc, fontSize = 12.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                    } else {
                        Icon(Icons.Outlined.Route, contentDescription = null, tint = uiTheme.muted, modifier = Modifier.size(13.dp))
                        Text("还没排进行程", color = uiTheme.muted, fontSize = 12.sp, maxLines = 1)
                    }
                }
            }
        }
    }
}

@Composable
private fun PlacePinMarker(color: Color, markPathData: String, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier) {
        val sx = size.width / 38f
        val sy = size.height / 48f
        val androidPin = androidx.core.graphics.PathParser.createPathFromPathData("M19 47C19 47 3 30 3 18a16 16 0 0 1 32 0c0 12-16 29-16 29Z")
        val androidIcon = runCatching { androidx.core.graphics.PathParser.createPathFromPathData(markPathData) }.getOrNull()
        val c = drawContext.canvas.nativeCanvas
        c.save()
        c.scale(sx, sy)
        val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color.toArgb(); style = Paint.Style.FILL }
        val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = android.graphics.Color.WHITE; style = Paint.Style.STROKE; strokeWidth = 2.5f }
        c.drawPath(androidPin, fillPaint)
        c.drawPath(androidPin, strokePaint)
        if (androidIcon != null) {
            c.translate(9.5f, 8.5f)
            c.scale(0.79f, 0.79f)
            val iconPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = android.graphics.Color.WHITE; style = Paint.Style.FILL }
            c.drawPath(androidIcon, iconPaint)
        }
        c.restore()
    }
}

@Composable
private fun MarkVectorIcon(pathData: String, tint: Color, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier) {
        val androidPath = runCatching { androidx.core.graphics.PathParser.createPathFromPathData(pathData) }.getOrNull() ?: return@Canvas
        val c = drawContext.canvas.nativeCanvas
        c.save()
        c.scale(size.width / 24f, size.height / 24f)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = tint.toArgb(); style = Paint.Style.FILL }
        c.drawPath(androidPath, paint)
        c.restore()
    }
}

// ============================================================================
// 4. Places Widget (M 352x168, L 352x352)
// ============================================================================

@Composable
private fun PlacesWidgetContent(
    model: JSONObject,
    isGone: Boolean,
    mapStyle: String,
    store: JourneyStore,
    designColors: DesignTokens.Colors,
    uiTheme: WidgetUiTheme,
    dark: Boolean,
    isAtlas: Boolean,
) {
    val size = model.s("size").ifEmpty { "M" }
    val mc = parseWidgetColorHex(model.s("markColorHex"), Color(0xFFB7791F))
    val markPath = model.s("markPath").ifEmpty { WIDGET_MARK_PATHS.getValue("star") }
    val stops = model.a("stops").rows()
    val locatedCount = model.optInt("located", 0)
    val mark = model.optJSONObject("mark") ?: JSONObject()
    val seed = "places-${mark.s("icon")}-${mark.s("color")}"
    val title = model.s("title")
    val emptyText = if (stops.isNotEmpty()) "这类地点还没有坐标" else "这类收藏已全部移除"

    Box(Modifier.fillMaxSize().background(uiTheme.mapLand)) {
        if (size == "M") {
            BoardMapSketch(
                seed = seed,
                w = 352.0,
                h = 168.0,
                stops = stops,
                box = BoardRect(168.0, 22.0, 162.0, 124.0),
                mapStyle = mapStyle,
                store = store,
                designColors = designColors,
                darkTheme = dark,
                isAtlas = isAtlas,
            )
            if (locatedCount == 0) {
                Box(
                    Modifier.padding(start = 170.dp, end = 12.dp).fillMaxSize(),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(emptyText, color = uiTheme.muted, fontSize = 12.sp, textAlign = TextAlign.Center)
                }
            }
            Column(
                modifier =
                    Modifier.padding(start = 10.dp, top = 10.dp, bottom = 10.dp)
                        .width(148.dp)
                        .fillMaxHeight()
                        .shadow(4.dp, RoundedCornerShape(21.dp))
                        .clip(RoundedCornerShape(21.dp))
                        .background(uiTheme.surface.copy(alpha = 0.88f))
                        .padding(horizontal = 12.dp, vertical = 11.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                WidgetGlassPill(
                    text = title,
                    bgColor = uiTheme.selected,
                    textColor = uiTheme.text,
                    leadingIcon = { MarkVectorIcon(markPath, mc, Modifier.size(13.dp)) },
                )
                Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(stops.size.toString(), color = uiTheme.text, fontSize = 28.sp, fontWeight = FontWeight.ExtraBold, lineHeight = 28.sp)
                    Text("个地点", color = uiTheme.text, fontSize = 12.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(bottom = 3.dp))
                }
                stops.take(3).forEach { s ->
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        Box(Modifier.size(15.dp).clip(CircleShape).background(mc), contentAlignment = Alignment.Center) {
                            Text(s.optInt("n").toString(), color = Color.White, fontSize = 9.sp, fontWeight = FontWeight.ExtraBold)
                        }
                        Text(s.s("title"), color = uiTheme.text, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                if (stops.size > 3) {
                    Text("还有 ${stops.size - 3} 个", color = uiTheme.muted, fontSize = 10.sp)
                }
            }
        } else {
            Column(Modifier.fillMaxSize()) {
                Box(Modifier.fillMaxWidth().height(200.dp)) {
                    BoardMapSketch(
                        seed = seed,
                        w = 352.0,
                        h = 200.0,
                        stops = stops,
                        box = BoardRect(26.0, 40.0, 300.0, 140.0),
                        mapStyle = mapStyle,
                        store = store,
                        designColors = designColors,
                        darkTheme = dark,
                        isAtlas = isAtlas,
                    )
                    if (locatedCount == 0) {
                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            Text(emptyText, color = uiTheme.muted, fontSize = 12.sp, textAlign = TextAlign.Center)
                        }
                    }
                    WidgetGlassPill(
                        text = "$title · ${stops.size}",
                        bgColor = uiTheme.surface.copy(alpha = 0.88f),
                        textColor = uiTheme.text,
                        modifier = Modifier.align(Alignment.TopStart).padding(start = 12.dp, top = 12.dp),
                        leadingIcon = { MarkVectorIcon(markPath, mc, Modifier.size(13.dp)) },
                    )
                }
                Column(
                    modifier = Modifier.fillMaxWidth().weight(1f).background(uiTheme.surface).padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    stops.take(6).forEach { s ->
                        val located = s.optBoolean("located", false)
                        Row(
                            modifier = Modifier.fillMaxWidth().height(20.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Box(Modifier.size(15.dp).clip(CircleShape).background(mc), contentAlignment = Alignment.Center) {
                                Text(s.optInt("n").toString(), color = Color.White, fontSize = 9.sp, fontWeight = FontWeight.ExtraBold)
                            }
                            Text(
                                text = s.s("title"),
                                color = if (located) uiTheme.text else uiTheme.muted,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false),
                            )
                            Text(
                                text = if (located) s.s("address") else "未定位",
                                color = uiTheme.muted,
                                fontSize = 10.5.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    if (stops.size > 6) {
                        Text("还有 ${stops.size - 6} 个地点", color = uiTheme.muted, fontSize = 10.5.sp)
                    }
                }
            }
        }
    }
}

// ============================================================================
// 5. Route Widget (M 352x168, L 352x352)
// ============================================================================

@Composable
private fun RouteWidgetContent(
    item: JSONObject,
    model: JSONObject,
    isGone: Boolean,
    mapStyle: String,
    store: JourneyStore,
    designColors: DesignTokens.Colors,
    uiTheme: WidgetUiTheme,
    dark: Boolean,
    isAtlas: Boolean,
) {
    val size = model.s("size").ifEmpty { "M" }
    val stops = model.a("stops").rows()
    val legs = model.a("legs").rows()
    val dayTxt = model.s("dayLabel") + if (model.s("dateLabel").isNotEmpty()) " · ${model.s("dateLabel")}" else ""
    val minutes = model.optInt("minutes", 0)
    val missing = model.optInt("missing", 0)
    val distance = if (!model.isNull("distance") && model.has("distance")) model.optInt("distance") else null
    val timeTxt =
        when {
            legs.isEmpty() -> "只有一站"
            minutes > 0 -> "路上约 $minutes 分钟"
            else -> "路程未估算"
        }
    val hasLocated = stops.any { it.optBoolean("located", false) }
    val emptyText = if (stops.isNotEmpty()) "这天的安排还没有地点" else "这天还没有安排"
    val seed = "route-${itemContentObj(item).s("dayId").ifEmpty { "x" }}"
    val strikeDeco = if (isGone) TextDecoration.LineThrough else TextDecoration.None

    Box(Modifier.fillMaxSize().background(uiTheme.mapLand)) {
        if (size == "M") {
            BoardMapSketch(
                seed = seed,
                w = 352.0,
                h = 168.0,
                stops = stops,
                legs = legs,
                box = BoardRect(182.0, 26.0, 146.0, 116.0),
                mapStyle = mapStyle,
                store = store,
                designColors = designColors,
                darkTheme = dark,
                isAtlas = isAtlas,
            )
            if (!hasLocated) {
                Box(Modifier.padding(start = 170.dp, end = 12.dp).fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text(emptyText, color = uiTheme.muted, fontSize = 12.sp, textAlign = TextAlign.Center)
                }
            }
            Column(
                modifier =
                    Modifier.padding(start = 10.dp, top = 10.dp, bottom = 10.dp)
                        .width(148.dp)
                        .fillMaxHeight()
                        .shadow(4.dp, RoundedCornerShape(21.dp))
                        .clip(RoundedCornerShape(21.dp))
                        .background(uiTheme.surface.copy(alpha = 0.84f))
                        .padding(horizontal = 13.dp, vertical = 12.dp),
            ) {
                WidgetGlassPill(dayTxt, bgColor = uiTheme.selected, textColor = uiTheme.accent)
                Spacer(Modifier.weight(1f))
                Row(verticalAlignment = Alignment.Bottom) {
                    Text(stops.size.toString(), color = uiTheme.text, fontSize = 38.sp, fontWeight = FontWeight.ExtraBold, lineHeight = 36.sp)
                    Text("站", color = uiTheme.text, fontSize = 14.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(start = 3.dp, bottom = 3.dp))
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.padding(top = 6.dp)) {
                    Icon(Icons.Outlined.Route, contentDescription = null, tint = uiTheme.accent, modifier = Modifier.size(13.dp))
                    Text(timeTxt, color = uiTheme.accent, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                }
                val summaryLine =
                    when {
                        stops.size > 1 -> "${stops.first().s("title")} → ${stops.last().s("title")}"
                        stops.size == 1 -> stops.first().s("title")
                        else -> ""
                    }
                if (summaryLine.isNotEmpty()) {
                    Text(
                        summaryLine,
                        color = uiTheme.muted,
                        fontSize = 11.sp,
                        textDecoration = strikeDeco,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(top = 3.dp),
                    )
                }
            }
        } else {
            Column(Modifier.fillMaxSize()) {
                Box(Modifier.fillMaxWidth().height(168.dp)) {
                    BoardMapSketch(
                        seed = seed,
                        w = 352.0,
                        h = 168.0,
                        stops = stops,
                        legs = legs,
                        box = BoardRect(34.0, 46.0, 284.0, 100.0),
                        mapStyle = mapStyle,
                        store = store,
                        designColors = designColors,
                        darkTheme = dark,
                        isAtlas = isAtlas,
                    )
                    if (!hasLocated) {
                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            Text(emptyText, color = uiTheme.muted, fontSize = 12.sp, textAlign = TextAlign.Center)
                        }
                    }
                    WidgetGlassPill(
                        text = "$dayTxt · 路线",
                        bgColor = uiTheme.surface.copy(alpha = 0.86f),
                        textColor = uiTheme.text,
                        modifier = Modifier.align(Alignment.TopStart).padding(start = 12.dp, top = 12.dp),
                    )
                }
                Column(
                    modifier = Modifier.fillMaxWidth().weight(1f).background(uiTheme.surface).padding(horizontal = 16.dp, vertical = 11.dp),
                ) {
                    if (stops.isNotEmpty()) {
                        stops.take(4).forEachIndexed { i, st ->
                            if (i > 0) {
                                val leg = legs.getOrNull(i - 1)
                                val legMin = leg?.let { if (it.isNull("minutes")) null else it.optInt("minutes") }
                                Row(
                                    modifier = Modifier.height(14.dp).padding(start = 28.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                ) {
                                    Icon(Icons.Outlined.Route, contentDescription = null, tint = uiTheme.muted, modifier = Modifier.size(11.dp))
                                    Text(if (legMin != null) "约 $legMin 分钟" else "路程未估算", color = uiTheme.muted, fontSize = 10.5.sp)
                                }
                            }
                            val off = !st.optBoolean("located", false)
                            val stColor = parseWidgetColorHex(st.optJSONObject("sky")?.s("c"), Color(0xFF5CC0FF))
                            Row(
                                modifier = Modifier.fillMaxWidth().height(22.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(9.dp),
                            ) {
                                Box(Modifier.size(20.dp).clip(CircleShape).background(stColor), contentAlignment = Alignment.Center) {
                                    Text((i + 1).toString(), color = Color(0xFF10151A), fontSize = 11.sp, fontWeight = FontWeight.ExtraBold)
                                }
                                Text(
                                    st.s("title"),
                                    color = if (off) uiTheme.muted else uiTheme.text,
                                    fontSize = 13.5.sp,
                                    fontWeight = if (off) FontWeight.SemiBold else FontWeight.Bold,
                                    textDecoration = strikeDeco,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f),
                                )
                                Text(if (off) "未定位" else st.s("timeText"), color = uiTheme.muted, fontSize = 11.sp)
                            }
                        }
                    } else {
                        Text("这天还没有安排", color = uiTheme.muted, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                    }

                    Spacer(Modifier.weight(1f))
                    HorizontalDivider(color = uiTheme.border)
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.Bottom,
                    ) {
                        Text("${stops.size} 站", color = uiTheme.muted, fontSize = 11.5.sp)
                        if (stops.size > 4) {
                            Text("还有 ${stops.size - 4} 站未列出", color = uiTheme.muted, fontSize = 11.sp)
                        }
                        val extraDist = if (distance != null) String.format(Locale.US, " · %.1f 公里", distance / 1000.0) else ""
                        val extraMiss = if (missing > 0 && minutes > 0) " · $missing 段未估算" else ""
                        Text("$timeTxt$extraDist$extraMiss", color = uiTheme.muted, fontSize = 11.5.sp)
                    }
                }
            }
        }
    }
}

// ============================================================================
// 6. Countdown Widget (S 168x168, M 352x168)
// ============================================================================

@Composable
private fun CountdownWidgetContent(
    model: JSONObject,
    variant: String,
    designColors: DesignTokens.Colors,
) {
    val sizeCode = model.s("size").ifEmpty { "S" }
    val label = model.s("label")
    val numVal = model.opt("number")
    val numStr = numVal?.toString() ?: "—"
    val unit = model.s("unit")
    val dest = model.s("destination")
    val startLabel = model.s("startDateLabel")
    val days = model.a("days").rows()
    val progress = model.optInt("progress", 0)
    val totalDays = model.optInt("totalDays", 1)
    val actCount = model.optInt("activityCount", 0)
    val subText = model.s("sub").ifEmpty { "共 $totalDays 天 · 已排 $actCount 项安排" }

    val bgModifier =
        when (variant) {
            "flip" -> Modifier.background(Brush.linearGradient(listOf(Color(0xFF26292F), Color(0xFF121418))))
            "calendar" -> Modifier.background(Color(0xFFF6F2EA))
            "ring" -> Modifier.background(Brush.radialGradient(listOf(Color(0xFF2B5C4C), Color(0xFF13342B)), center = Offset(0f, 0f), radius = 420f))
            else -> Modifier.background(Brush.radialGradient(listOf(designColors.widgetBrandA, designColors.widgetBrandB), center = Offset(340f, 0f), radius = 420f))
        }
    val rangeTextColor = if (variant == "calendar") Color(0xFF2B2621) else Color.White

    Box(Modifier.fillMaxSize().then(bgModifier)) {
        if (variant == "plain") {
            Canvas(Modifier.fillMaxSize()) {
                val center = Offset(this@Canvas.size.width + 10.dp.toPx(), -10.dp.toPx())
                for (r in 18..140 step 18) {
                    drawCircle(color = Color(0x14FFFFFF), radius = r.dp.toPx(), center = center, style = Stroke(width = 1.dp.toPx()))
                }
            }
        }

        val faceContent: @Composable () -> Unit = {
            when (variant) {
                "flip" -> {
                    Column(Modifier.fillMaxHeight(), verticalArrangement = Arrangement.SpaceBetween) {
                        Text(label, color = Color.White.copy(alpha = 0.85f), fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold)
                        Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            numStr.forEach { ch ->
                                Box(
                                    modifier =
                                        Modifier.size(width = 40.dp, height = 58.dp)
                                            .shadow(4.dp, RoundedCornerShape(8.dp))
                                            .clip(RoundedCornerShape(8.dp))
                                            .background(Brush.verticalGradient(0f to Color(0xFF3A3E46), 0.5f to Color(0xFF3A3E46), 0.51f to Color(0xFF30343B), 1f to Color(0xFF30343B))),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text(ch.toString(), color = Color(0xFFFDF6E3), fontSize = 38.sp, fontWeight = FontWeight.ExtraBold)
                                    Box(Modifier.fillMaxWidth().height(1.dp).background(Color(0x99000000)).align(Alignment.Center))
                                }
                            }
                            if (unit.isNotEmpty()) {
                                Text(unit, color = Color.White.copy(alpha = 0.8f), fontSize = 13.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(start = 4.dp, bottom = 6.dp))
                            }
                        }
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                            Icon(Icons.Outlined.Flight, contentDescription = null, tint = Color.White.copy(alpha = 0.9f), modifier = Modifier.size(13.dp))
                            Text(dest, color = Color.White.copy(alpha = 0.9f), fontSize = 12.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
                "calendar" -> {
                    Column(Modifier.width(168.dp).fillMaxHeight(), horizontalAlignment = Alignment.CenterHorizontally) {
                        Box(
                            Modifier.fillMaxWidth()
                                .height(42.dp)
                                .background(Brush.verticalGradient(listOf(Color(0xFFE0533E), Color(0xFFC6402C)))),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(label, color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                        }
                        Spacer(Modifier.height(10.dp))
                        Text(numStr, color = Color(0xFF2B2621), fontSize = 64.sp, fontWeight = FontWeight.ExtraBold, lineHeight = 64.sp)
                        val calUnit = listOf(unit.ifEmpty { null }, dest).filterNotNull().joinToString(" · ")
                        Text(calUnit, color = Color(0xFF7A7064), fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 6.dp, start = 8.dp, end = 8.dp))
                    }
                }
                "ring" -> {
                    val frac = countdownFraction(model).toFloat()
                    Box(Modifier.size(138.dp), contentAlignment = Alignment.Center) {
                        Canvas(Modifier.fillMaxSize()) {
                            val strokeW = 9.dp.toPx()
                            val inset = strokeW / 2f + 2.dp.toPx()
                            val arcSize = Size(this@Canvas.size.width - inset * 2f, this@Canvas.size.height - inset * 2f)
                            drawArc(Color(0x22FFFFFF), startAngle = -90f, sweepAngle = 360f, useCenter = false, topLeft = Offset(inset, inset), size = arcSize, style = Stroke(strokeW, cap = StrokeCap.Round))
                            drawArc(Color(0xFF9BE3B8), startAngle = -90f, sweepAngle = 360f * frac, useCenter = false, topLeft = Offset(inset, inset), size = arcSize, style = Stroke(strokeW, cap = StrokeCap.Round))
                        }
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(label, color = Color.White.copy(alpha = 0.8f), fontSize = 11.sp)
                            Text(numStr, color = Color.White, fontSize = 38.sp, fontWeight = FontWeight.ExtraBold, lineHeight = 38.sp)
                            if (unit.isNotEmpty()) Text(unit, color = Color.White.copy(alpha = 0.8f), fontSize = 11.sp)
                        }
                    }
                }
                else -> {
                    Column(Modifier.fillMaxHeight()) {
                        Text(label, color = Color.White.copy(alpha = 0.85f), fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold)
                        Spacer(Modifier.weight(1f))
                        Row(verticalAlignment = Alignment.Bottom) {
                            Text(numStr, color = Color.White, fontSize = 62.sp, fontWeight = FontWeight.ExtraBold, lineHeight = 60.sp)
                            if (unit.isNotEmpty()) {
                                Text(unit, color = Color.White.copy(alpha = 0.9f), fontSize = 16.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(start = 4.dp, bottom = 6.dp))
                            }
                        }
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                            modifier = Modifier.padding(top = 4.dp),
                        ) {
                            Icon(Icons.Outlined.Flight, contentDescription = null, tint = Color.White.copy(alpha = 0.9f), modifier = Modifier.size(13.dp))
                            val destLine =
                                if (sizeCode == "S" && startLabel.isNotEmpty()) "$dest · $startLabel 出发"
                                else dest
                            Text(destLine, color = Color.White.copy(alpha = 0.9f), fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
        }

        if (sizeCode == "S") {
            Box(
                modifier = if (variant == "calendar") Modifier.fillMaxSize() else Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 15.dp),
                contentAlignment = Alignment.Center,
            ) {
                faceContent()
            }
        } else {
            val padModifier =
                if (variant == "calendar") Modifier.fillMaxSize().padding(end = 16.dp)
                else Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 15.dp)
            Row(modifier = padModifier, horizontalArrangement = Arrangement.spacedBy(if (variant == "calendar") 14.dp else 18.dp)) {
                Box(Modifier.width(if (variant == "calendar") 168.dp else 136.dp).fillMaxHeight(), contentAlignment = Alignment.Center) {
                    faceContent()
                }
                Column(Modifier.weight(1f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(9.dp, Alignment.CenterVertically)) {
                    val rangeStr = "$startLabel ${model.s("startWd")} – ${model.s("endMd")} ${model.s("endWd")}".trim()
                    Text(rangeStr, color = rangeTextColor, fontSize = 14.5.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (days.isNotEmpty()) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            days.forEach { d ->
                                val on = d.optInt("ordinal", 0) <= progress
                                val dotColor =
                                    if (variant == "calendar") {
                                        if (on) Color(0xFFC6402C) else Color(0x222B2621)
                                    } else {
                                        if (on) Color.White else Color(0x38FFFFFF)
                                    }
                                Box(Modifier.weight(1f).height(7.dp).clip(RoundedCornerShape(4.dp)).background(dotColor))
                            }
                        }
                    }
                    Text(subText, color = rangeTextColor.copy(alpha = 0.78f), fontSize = 11.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}

// ============================================================================
// 7. Clock Widget (S 168x168, M 352x168)
// ============================================================================

@Composable
private fun ClockWidgetContent(
    model: JSONObject,
    variant: String,
) {
    val sizeCode = model.s("size").ifEmpty { "S" }
    val tz = model.s("timezone").ifEmpty { "Asia/Shanghai" }
    val dest = model.s("destination").ifEmpty { "当地" }
    val diffStr = model.s("diffStr")

    var nowMs by remember(tz) { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(tz) {
        while (true) {
            nowMs = System.currentTimeMillis()
            delay(1000L)
        }
    }

    val zdt = remember(nowMs, tz) {
        runCatching { ZonedDateTime.ofInstant(Instant.ofEpochMilli(nowMs), ZoneId.of(tz)) }
            .getOrElse { ZonedDateTime.now() }
    }
    val hh = zdt.hour
    val mm = zdt.minute
    val ss = zdt.second
    val digiStr = "${hh.toString().padStart(2, '0')}:${mm.toString().padStart(2, '0')}"
    val ssStr = ss.toString().padStart(2, '0')
    val hDeg = (hh % 12) * 30f + mm / 2f
    val mDeg = mm * 6f + ss / 10f
    val sDeg = ss * 6f

    when (variant) {
        "digital" -> {
            Column(
                modifier =
                    Modifier.fillMaxSize()
                        .background(Brush.linearGradient(listOf(Color(0xFF1D2A3A), Color(0xFF0D141D))))
                        .padding(horizontal = 18.dp, vertical = 16.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterVertically),
            ) {
                Text(dest, color = Color(0xFF7FD1FF), fontSize = 12.5.sp, fontWeight = FontWeight.Bold)
                Row(verticalAlignment = Alignment.Bottom) {
                    Text(
                        text = digiStr,
                        color = Color.White,
                        fontSize = if (sizeCode == "M") 62.sp else 44.sp,
                        fontWeight = FontWeight.ExtraLight,
                        lineHeight = if (sizeCode == "M") 62.sp else 44.sp,
                    )
                    Text(
                        text = ssStr,
                        color = Color.White.copy(alpha = 0.55f),
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.padding(start = 4.dp, bottom = 6.dp),
                    )
                }
                Text(diffStr, color = Color.White.copy(alpha = 0.6f), fontSize = 11.5.sp)
            }
        }
        "sky" -> {
            val hourDecimal = hh + mm / 60.0
            val sk = remember(hourDecimal) { sky(hourDecimal) }
            val skyA = parseWidgetColorHex(sk.s("a"), Color(0xFF3D92E2))
            val skyB = parseWidgetColorHex(sk.s("b"), Color(0xFF1F5FB4))
            val orbC = parseWidgetColorHex(sk.s("orb"), Color.White)
            val ox = sk.d("x", 75.0).toFloat() / 100f
            val oy = sk.d("y", 25.0).toFloat() / 100f
            val periodLabel =
                when {
                    sk.optBoolean("night", false) -> "夜晚"
                    hourDecimal < 11.0 -> "早上"
                    hourDecimal < 17.0 -> "白天"
                    else -> "傍晚"
                }

            Box(
                Modifier.fillMaxSize()
                    .background(Brush.verticalGradient(listOf(skyA, skyB)))
                    .padding(horizontal = 18.dp, vertical = 16.dp)
            ) {
                Canvas(Modifier.fillMaxSize()) {
                    val center = Offset(size.width * ox, size.height * oy)
                    drawCircle(Color.White.copy(alpha = 0.25f), radius = 32.dp.toPx(), center = center)
                    drawCircle(orbC, radius = 17.dp.toPx(), center = center)
                }
                Column(Modifier.align(Alignment.BottomStart)) {
                    Text(
                        digiStr,
                        color = Color.White,
                        fontSize = if (sizeCode == "M") 58.sp else 42.sp,
                        fontWeight = FontWeight.Bold,
                        lineHeight = if (sizeCode == "M") 58.sp else 42.sp,
                    )
                    Text(
                        "$periodLabel · $dest",
                        color = Color.White.copy(alpha = 0.9f),
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(top = 6.dp),
                    )
                }
            }
        }
        "minimal" -> {
            Box(Modifier.fillMaxSize().background(Color(0xFFF4F3EF))) {
                Box(Modifier.offset(10.dp, 10.dp).size(148.dp)) {
                    Canvas(Modifier.fillMaxSize()) {
                        val r = size.minDimension / 2f
                        val c = Offset(r, r)
                        drawCircle(Color.White, radius = r * 0.96f, center = c)
                        drawCircle(Color(0x0F000000), radius = r * 0.96f, center = c, style = Stroke(1.dp.toPx()))
                        for (i in 0 until 12) {
                            val major = i % 3 == 0
                            rotate(i * 30f, pivot = c) {
                                drawLine(
                                    color = if (major) Color(0xFF22252A) else Color(0x6622252A),
                                    start = Offset(c.x, size.height * (if (major) 0.07f else 0.08f)),
                                    end = Offset(c.x, size.height * (if (major) 0.15f else 0.12f)),
                                    strokeWidth = (if (major) 2f else 1.2f).dp.toPx(),
                                    cap = StrokeCap.Round,
                                )
                            }
                        }
                        rotate(hDeg, pivot = c) {
                            drawLine(Color(0xFF22252A), Offset(c.x, size.height * 0.54f), Offset(c.x, size.height * 0.28f), strokeWidth = 3.6.dp.toPx(), cap = StrokeCap.Round)
                        }
                        rotate(mDeg, pivot = c) {
                            drawLine(Color(0xFF22252A), Offset(c.x, size.height * 0.55f), Offset(c.x, size.height * 0.16f), strokeWidth = 2.4.dp.toPx(), cap = StrokeCap.Round)
                        }
                        rotate(sDeg, pivot = c) {
                            drawLine(Color(0xFFE0533E), Offset(c.x, size.height * 0.58f), Offset(c.x, size.height * 0.13f), strokeWidth = 1.dp.toPx(), cap = StrokeCap.Round)
                        }
                        drawCircle(Color(0xFFE0533E), radius = 3.dp.toPx(), center = c)
                    }
                }
                if (sizeCode == "M") {
                    ClockMSide(dest, digiStr, diffStr, cityColor = Color(0xFFE0533E), mainColor = Color(0xFF22252A))
                }
            }
        }
        else -> {
            Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color(0xFF2A2D33), Color(0xFF111316))))) {
                Box(Modifier.offset(10.dp, 10.dp).size(148.dp)) {
                    Canvas(Modifier.fillMaxSize()) {
                        val r = size.minDimension / 2f
                        val c = Offset(r, r)
                        drawCircle(Color(0xFF1B1D21), radius = r * 0.98f, center = c)
                        drawCircle(Color(0x22FFFFFF), radius = r * 0.98f, center = c, style = Stroke(1.dp.toPx()))
                        for (i in 0 until 60) {
                            val major = i % 5 == 0
                            rotate(i * 6f, pivot = c) {
                                drawLine(
                                    color = Color.White.copy(alpha = if (major) 0.9f else 0.35f),
                                    start = Offset(c.x, size.height * (if (major) 0.03f else 0.045f)),
                                    end = Offset(c.x, size.height * (if (major) 0.08f else 0.065f)),
                                    strokeWidth = (if (major) 1.4f else 0.7f).dp.toPx(),
                                )
                            }
                        }
                    }
                    // Dial numbers 1..12 + city
                    val density = LocalDensity.current.density
                    for (i in 1..12) {
                        val rad = (i * PI) / 6.0
                        val lx = (0.5 + 0.335 * sin(rad)) * 148.0
                        val ly = (0.5 - 0.335 * cos(rad)) * 148.0
                        Box(
                            Modifier.offset { IntOffset(((lx - 10.0) * density).roundToInt(), ((ly - 9.0) * density).roundToInt()) }
                                .size(20.dp, 18.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(i.toString(), color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }
                    Text(
                        text = dest,
                        color = Color.White.copy(alpha = 0.5f),
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        modifier = Modifier.align(Alignment.TopCenter).padding(top = 42.dp),
                    )
                    // Hands
                    Canvas(Modifier.fillMaxSize()) {
                        val c = Offset(size.width / 2f, size.height / 2f)
                        rotate(hDeg, pivot = c) {
                            drawLine(Color.White, Offset(c.x, size.height * 0.52f), Offset(c.x, size.height * 0.27f), strokeWidth = 3.4.dp.toPx(), cap = StrokeCap.Round)
                        }
                        rotate(mDeg, pivot = c) {
                            drawLine(Color.White, Offset(c.x, size.height * 0.53f), Offset(c.x, size.height * 0.13f), strokeWidth = 2.4.dp.toPx(), cap = StrokeCap.Round)
                        }
                        rotate(sDeg, pivot = c) {
                            drawLine(Color(0xFFFFA62B), Offset(c.x, size.height * 0.59f), Offset(c.x, size.height * 0.10f), strokeWidth = 1.dp.toPx(), cap = StrokeCap.Round)
                        }
                        drawCircle(Color(0xFFFFA62B), radius = 2.5.dp.toPx(), center = c)
                        drawCircle(Color(0xFF1B1D21), radius = 1.dp.toPx(), center = c)
                    }
                }
                if (sizeCode == "M") {
                    ClockMSide(dest, digiStr, diffStr, cityColor = Color(0xFFFFB648), mainColor = Color.White)
                }
            }
        }
    }
}

@Composable
private fun ClockMSide(dest: String, digiStr: String, diffStr: String, cityColor: Color, mainColor: Color) {
    Column(
        modifier = Modifier.padding(start = 176.dp, end = 16.dp).fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(2.dp, Alignment.CenterVertically),
    ) {
        Text("$dest 当地时间", color = cityColor, fontSize = 12.5.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(digiStr, color = mainColor, fontSize = 44.sp, fontWeight = FontWeight.Light, lineHeight = 44.sp)
        Text(diffStr, color = mainColor.copy(alpha = 0.6f), fontSize = 11.5.sp, modifier = Modifier.padding(top = 5.dp), maxLines = 1)
    }
}

// ============================================================================
// 8. Expense Widget (S 168x168, M 352x168)
// ============================================================================

@Composable
private fun ExpenseWidgetContent(
    model: JSONObject,
    variant: String,
    designColors: DesignTokens.Colors,
    uiTheme: WidgetUiTheme,
) {
    val size = model.s("size").ifEmpty { "S" }
    val cur = model.s("cur").ifEmpty { "CNY" }
    val total = model.optLong("total", 0L)
    val count = model.optInt("count", 0)
    val est = model.optLong("est", 0L)
    val (sym, num) = remember(total, cur) { formatWebCurrencyParts(total, cur) }
    val formattedPer = if (!model.isNull("formattedPer")) model.s("formattedPer") else ""
    val formattedEst = if (!model.isNull("formattedEst")) model.s("formattedEst") else ""
    val formattedTotal = model.s("formattedTotal")
    val topList = model.a("top").rows()
    val perDayArr = model.a("perDay")
    val perDay = (0 until perDayArr.length()).map { perDayArr.optLong(it, 0L) }
    val hi = model.optInt("hi", 0)
    val maxVal = model.optLong("max", 0L)
    val othersObj = model.optJSONObject("others") ?: JSONObject()
    val otherCurrencies = othersObj.keys().asSequence().toList()

    val sub =
        if (count > 0) {
            listOfNotNull(if (formattedPer.isNotEmpty()) "人均 $formattedPer" else null, "$count 笔").joinToString(" · ")
        } else {
            "还没有记账"
        }

    when (variant) {
        "receipt" -> {
            val lines = topList.take(if (size == "S") 2 else 4)
            Box(Modifier.fillMaxSize().padding(horizontal = 6.dp)) {
                Canvas(Modifier.fillMaxSize()) {
                    val path = Path().apply {
                        moveTo(0f, 0f)
                        lineTo(this@Canvas.size.width, 0f)
                        lineTo(this@Canvas.size.width, this@Canvas.size.height - 6.dp.toPx())
                        val step = 12.dp.toPx()
                        var x = this@Canvas.size.width
                        while (x > 0f) {
                            val nextX = max(0f, x - step / 2f)
                            lineTo(nextX, this@Canvas.size.height)
                            val prevX = max(0f, nextX - step / 2f)
                            lineTo(prevX, this@Canvas.size.height - 6.dp.toPx())
                            x -= step
                        }
                        close()
                    }
                    drawPath(path, Color(0xFFFFFDF7))
                }
                Column(Modifier.fillMaxSize().padding(start = 14.dp, end = 14.dp, top = 14.dp, bottom = 20.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        "旅途小票 · $count 笔",
                        color = Color(0xFF7A7468),
                        fontSize = 11.sp,
                        fontFamily = FontFamily.Monospace,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    DashedRule(Color(0x402A2722))
                    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        if (lines.isEmpty()) {
                            Text("还没有记账", color = Color(0xFF7A7468), fontSize = 11.5.sp, fontFamily = FontFamily.Monospace)
                        } else {
                            lines.forEach { e ->
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Text(e.s("title"), color = Color(0xFF2A2722), fontSize = 11.5.sp, fontFamily = FontFamily.Monospace, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                                    Text(e.s("formatted"), color = Color(0xFF2A2722), fontSize = 11.5.sp, fontFamily = FontFamily.Monospace)
                                }
                            }
                        }
                    }
                    Spacer(Modifier.weight(1f))
                    DashedRule(Color(0x402A2722))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.Bottom) {
                        Text("合计", color = Color(0xFF2A2722), fontSize = 12.sp, fontFamily = FontFamily.Monospace)
                        Text("$sym$num", color = Color(0xFF2A2722), fontSize = 20.sp, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace)
                    }
                    if (size == "M" && formattedPer.isNotEmpty()) {
                        Text("人均 $formattedPer", color = Color(0xFF7A7468), fontSize = 10.5.sp, fontFamily = FontFamily.Monospace, textAlign = TextAlign.End, modifier = Modifier.fillMaxWidth())
                    }
                }
            }
        }
        "ring", "minimal" -> {
            val isRing = variant == "ring"
            val planned = (total + est).toDouble()
            val frac = if (planned > 0.0) (total.toDouble() / planned).toFloat().coerceIn(0f, 1f) else 0f
            val bg =
                if (isRing) Brush.linearGradient(listOf(Color(0xFFFFF7EC), Color(0xFFFDE9D2)))
                else Brush.linearGradient(listOf(designColors.primary, lerpWidgetColor(designColors.primary, Color.Black, 0.4f)))
            val fg = if (isRing) Color(0xFF3A2A17) else Color.White

            Row(
                modifier = Modifier.fillMaxSize().background(bg).padding(horizontal = 14.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Box(Modifier.size(140.dp), contentAlignment = Alignment.Center) {
                    if (isRing) {
                        Canvas(Modifier.fillMaxSize()) {
                            val strokeW = 9.dp.toPx()
                            val inset = strokeW / 2f + 4.dp.toPx()
                            val arcSize = Size(this@Canvas.size.width - inset * 2f, this@Canvas.size.height - inset * 2f)
                            drawArc(Color(0x203A2A17), -90f, 360f, false, Offset(inset, inset), arcSize, style = Stroke(strokeW, cap = StrokeCap.Round))
                            drawArc(Color(0xFFE08A2E), -90f, 360f * frac, false, Offset(inset, inset), arcSize, style = Stroke(strokeW, cap = StrokeCap.Round))
                        }
                    }
                    Column(
                        horizontalAlignment = if (isRing) Alignment.CenterHorizontally else Alignment.Start,
                        modifier = Modifier.fillMaxWidth().padding(horizontal = if (isRing) 6.dp else 4.dp),
                    ) {
                        Text("已支付", color = fg.copy(alpha = 0.7f), fontSize = 10.5.sp)
                        Row(verticalAlignment = Alignment.Bottom) {
                            Text(sym, color = fg, fontSize = if (isRing) 14.sp else 18.sp, fontWeight = FontWeight.Bold)
                            Text(num, color = fg, fontSize = if (isRing) 24.sp else 32.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1)
                        }
                        Text(sub, color = fg.copy(alpha = 0.7f), fontSize = 10.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                if (size == "M") {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        ExpenseSideStat("已付", formattedTotal, fg)
                        ExpenseSideStat("预计", formattedEst.ifEmpty { "—" }, fg)
                        if (formattedPer.isNotEmpty()) ExpenseSideStat("人均", formattedPer, fg)
                    }
                }
            }
        }
        else -> {
            val leftBlock: @Composable BoxScope.() -> Unit = {
                Column(Modifier.fillMaxSize()) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Text("已支付", color = uiTheme.muted, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                        Box(Modifier.size(26.dp).clip(CircleShape).background(uiTheme.selected), contentAlignment = Alignment.Center) {
                            Icon(Icons.Outlined.AccountBalanceWallet, contentDescription = null, tint = uiTheme.accent, modifier = Modifier.size(14.dp))
                        }
                    }
                    Row(verticalAlignment = Alignment.Bottom, modifier = Modifier.padding(top = 7.dp)) {
                        Text(sym, color = uiTheme.text, fontSize = 17.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(bottom = 2.dp))
                        Text(num, color = uiTheme.text, fontSize = 30.sp, fontWeight = FontWeight.ExtraBold, lineHeight = 30.sp, maxLines = 1)
                    }
                    Text(sub, color = uiTheme.muted, fontSize = 11.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 4.dp))
                    Spacer(Modifier.weight(1f))
                    if (perDay.isNotEmpty()) {
                        Row(Modifier.fillMaxWidth().height(44.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.Bottom) {
                            perDay.forEachIndexed { idx, v ->
                                val hDp = if (maxVal > 0L) (3.0 + 27.0 * v / maxVal.toDouble()).dp else 3.dp
                                val on = idx == hi && v > 0L
                                Column(Modifier.weight(1f).fillMaxHeight(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Bottom) {
                                    Box(
                                        Modifier.fillMaxWidth()
                                            .height(hDp)
                                            .clip(RoundedCornerShape(topStart = 4.dp, topEnd = 4.dp, bottomStart = 2.dp, bottomEnd = 2.dp))
                                            .background(if (on) uiTheme.accent else uiTheme.accent.copy(alpha = 0.28f))
                                    )
                                    Text((idx + 1).toString(), color = uiTheme.muted, fontSize = 9.5.sp, lineHeight = 11.sp)
                                }
                            }
                        }
                    }
                }
            }

            Box(Modifier.fillMaxSize().background(uiTheme.surface).padding(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 13.dp)) {
                if (size == "S") {
                    leftBlock()
                } else {
                    Row(Modifier.fillMaxSize()) {
                        Box(Modifier.width(150.dp).fillMaxHeight().padding(end = 14.dp)) {
                            leftBlock()
                        }
                        VerticalDivider(color = uiTheme.border)
                        Column(Modifier.weight(1f).fillMaxHeight().padding(start = 14.dp)) {
                            Text("花得最多", color = uiTheme.muted, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(bottom = 3.dp))
                            if (topList.isEmpty()) {
                                Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                                    Text("还没有已支付的记录", color = uiTheme.muted, fontSize = 12.sp)
                                }
                            } else {
                                Column(Modifier.weight(1f)) {
                                    topList.take(3).forEach { e ->
                                        Row(Modifier.fillMaxWidth().height(23.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                            Text(e.s("title"), color = uiTheme.text, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                                            Text(e.s("dayText"), color = uiTheme.muted, fontSize = 10.sp)
                                            Text(e.s("formatted"), color = uiTheme.text, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                        }
                                    }
                                }
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                                if (formattedEst.isNotEmpty()) {
                                    Text(
                                        "预计还有 $formattedEst",
                                        color = uiTheme.muted,
                                        fontSize = 10.5.sp,
                                        modifier =
                                            Modifier.border(1.dp, uiTheme.muted.copy(alpha = 0.6f), RoundedCornerShape(999.dp))
                                                .padding(horizontal = 7.dp, vertical = 1.dp),
                                        maxLines = 1,
                                    )
                                }
                                if (otherCurrencies.isNotEmpty()) {
                                    Text("另有 ${otherCurrencies.joinToString("、")}", color = uiTheme.muted, fontSize = 10.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ExpenseSideStat(label: String, value: String, color: Color) {
    Column {
        Text(label, color = color.copy(alpha = 0.65f), fontSize = 10.5.sp, fontWeight = FontWeight.SemiBold)
        Text(value, color = color, fontSize = 13.sp, fontWeight = FontWeight.Bold, maxLines = 1)
    }
}

@Composable
private fun DashedRule(color: Color) {
    Canvas(Modifier.fillMaxWidth().height(1.dp)) {
        drawLine(
            color = color,
            start = Offset.Zero,
            end = Offset(size.width, 0f),
            strokeWidth = 1.dp.toPx(),
            pathEffect = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 3.dp.toPx())),
        )
    }
}
