package wang.jscloud.journey

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.GenericShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.ChevronLeft
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.PathOperation
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import org.json.JSONObject

private val TornNoteShape: Shape =
    GenericShape { size, _ ->
        val toothW = (size.width / max(4, (size.width / 28f).toInt()))
        val toothH = min(16f, size.height * 0.08f)
        val r = min(8f, size.width * 0.05f)
        moveTo(0f, r)
        quadraticTo(0f, 0f, r, 0f)
        lineTo(size.width - r, 0f)
        quadraticTo(size.width, 0f, size.width, r)
        lineTo(size.width, size.height - toothH)
        var x = size.width
        while (x > 0.5f) {
            val nextX = max(0f, x - toothW)
            val midX = (x + nextX) / 2f
            lineTo(midX, size.height)
            lineTo(nextX, size.height - toothH)
            x = nextX
        }
        close()
    }

private fun stampShape(notchRadiusPx: Float, stepPx: Float): Shape =
    GenericShape { size, _ ->
        val base = Path().apply { addRect(Rect(0f, 0f, size.width, size.height)) }
        val holes = Path()
        var x = stepPx / 2f
        while (x < size.width) {
            holes.addOval(Rect(x - notchRadiusPx, -notchRadiusPx, x + notchRadiusPx, notchRadiusPx))
            holes.addOval(
                Rect(
                    x - notchRadiusPx,
                    size.height - notchRadiusPx,
                    x + notchRadiusPx,
                    size.height + notchRadiusPx,
                )
            )
            x += stepPx
        }
        var y = stepPx / 2f
        while (y < size.height) {
            holes.addOval(Rect(-notchRadiusPx, y - notchRadiusPx, notchRadiusPx, y + notchRadiusPx))
            holes.addOval(
                Rect(
                    size.width - notchRadiusPx,
                    y - notchRadiusPx,
                    size.width + notchRadiusPx,
                    y + notchRadiusPx,
                )
            )
            y += stepPx
        }
        op(base, holes, PathOperation.Difference)
    }

@Composable
fun BoardItemView(
    item: JSONObject,
    store: JourneyStore,
    snapshot: JSONObject? = store.snapshot,
    tripId: String,
    zoom: Float,
    designColors: DesignTokens.Colors,
    playingGifIds: Set<String>,
    eligibleGifIds: Set<String> = playingGifIds,
    reducedMotion: Boolean,
    onManualPlayGif: (String) -> Unit,
    onOneShotGifComplete: (String) -> Unit,
    galleryIndex: Int = 0,
    onGalleryIndexChange: (Int) -> Unit = {},
    onGalleryAddImages: () -> Unit = {},
    selected: Boolean = false,
    peerSelection: PeerSelectionBadge? = null,
    marqueeActive: Boolean = false,
    exportMode: Boolean = false,
    onTodoToggle: ((JSONObject) -> Unit)? = null,
    onNoteChecklistToggle: ((Int) -> Unit)? = null,
    onTextMeasure: ((BoardSize) -> Unit)? = null,
    a11yActions: List<CustomAccessibilityAction> = emptyList(),
    onA11yClick: (() -> Unit)? = null,
) {
    val renderKind = boardItemRenderKind(item)
    if (renderKind == BoardItemRenderKind.SKIP) return

    val id = item.s("id")
    val f = itemFrameRect(item)
    val content = itemContentObj(item)
    val style = itemStyleObj(item)
    val rotation = itemRotation(item).toFloat()
    val locked = itemLocked(item)
    val palette = LocalJourneyPalette.current
    val a11yLabel = remember(item.toString(), selected, peerSelection, snapshot?.optLong("cursor")) {
        val base = boardItemAccessibilityLabel(item, selected, snapshot)
        if (peerSelection != null) {
            val action = if (peerSelection.editing) "正在编辑" else "已选中"
            "${peerSelection.name} $action，$base"
        } else {
            base
        }
    }

    val sizeModifier =
        if (renderKind == BoardItemRenderKind.TEXT) {
            Modifier.defaultMinSize(minWidth = 24.dp, minHeight = 20.dp)
        } else {
            Modifier.requiredSize(width = f.w.coerceAtLeast(1.0).dp, height = f.h.coerceAtLeast(1.0).dp)
        }

    Box(
        modifier =
            sizeModifier
                .graphicsLayer {
                    rotationZ = rotation
                    transformOrigin = TransformOrigin.Center
                }
                .semantics {
                    testTag = "board-item-$id"
                    contentDescription = a11yLabel
                    if (renderKind == BoardItemRenderKind.IMAGE) {
                        val fs =
                            style.s("frameStyle").ifBlank {
                                if (jsTruthy(style.opt("polaroid"))) "polaroid" else "none"
                            }
                        stateDescription = "相框:$fs"
                    } else if (renderKind == BoardItemRenderKind.GALLERY) {
                        val fs = style.s("frameStyle").ifBlank { "none" }
                        val ratio = style.s("ratio").ifBlank { "4:3" }
                        val cnt = content.a("images").length()
                        stateDescription = "图库:${cnt}张,$ratio,$fs"
                    } else if (renderKind == BoardItemRenderKind.STROKE) {
                        val strokeTool =
                            if (content.s("tool") == "highlighter" || style.s("tool") == "highlighter") "highlighter"
                            else "pen"
                        val strokeColor = style.s("color").ifBlank { if (strokeTool == "highlighter") "yellow" else "default" }
                        val strokeSz = style.optInt("size", if (strokeTool == "highlighter") 16 else 4)
                        stateDescription = "笔迹:$strokeTool,$strokeColor,$strokeSz"
                    }
                    if (a11yActions.isNotEmpty()) {
                        customActions = a11yActions
                    }
                    if (onA11yClick != null) {
                        onClick(label = "选中或打开操作菜单") {
                            onA11yClick()
                            true
                        }
                    }
                }
    ) {
        when (renderKind) {
            BoardItemRenderKind.NOTE ->
                NoteItemView(
                    itemId = id,
                    f = f,
                    content = content,
                    style = style,
                    designColors = designColors,
                    palette = palette,
                    locked = locked,
                    marqueeActive = marqueeActive,
                    onChecklistToggle = onNoteChecklistToggle,
                )
            BoardItemRenderKind.TEXT -> {
                val textScale = (itemFrameObj(item)?.d("scale", 1.0) ?: 1.0).toFloat().coerceAtLeast(0.1f)
                TextItemView(f, textScale, content, style, designColors, palette, onTextMeasure)
            }
            BoardItemRenderKind.EMOJI -> EmojiItemView(f, content, style)
            BoardItemRenderKind.IMAGE ->
                ImageItemView(
                    itemId = id,
                    f = f,
                    content = content,
                    style = style,
                    store = store,
                    tripId = tripId,
                    zoom = zoom,
                    designColors = designColors,
                    palette = palette,
                    shouldPlayGif = id in playingGifIds,
                    showGifPlayButton = id in eligibleGifIds,
                    reducedMotion = reducedMotion,
                    onManualPlayGif = { onManualPlayGif(id) },
                    onOneShotGifComplete = { onOneShotGifComplete(id) },
                )
            BoardItemRenderKind.GALLERY ->
                GalleryItemView(
                    itemId = id,
                    f = f,
                    content = content,
                    style = style,
                    store = store,
                    tripId = tripId,
                    zoom = zoom,
                    designColors = designColors,
                    palette = palette,
                    shouldPlayGif = id in playingGifIds,
                    showGifPlayButton = id in eligibleGifIds,
                    reducedMotion = reducedMotion,
                    index = galleryIndex,
                    marqueeActive = marqueeActive,
                    exportMode = exportMode,
                    onIndexChange = onGalleryIndexChange,
                    onAddImages = onGalleryAddImages,
                    onManualPlayGif = { onManualPlayGif(id) },
                    onOneShotGifComplete = { onOneShotGifComplete(id) },
                )
            BoardItemRenderKind.TODO ->
                TodoItemView(
                    content = content,
                    style = style,
                    designColors = designColors,
                    palette = palette,
                    locked = locked,
                    marqueeActive = marqueeActive,
                    onTodoToggle = onTodoToggle,
                )
            BoardItemRenderKind.SECTION -> SectionItemView(f, zoom, content, style, designColors, palette)
            BoardItemRenderKind.STROKE -> StrokeItemView(content, style, designColors, palette.dark)
            BoardItemRenderKind.WIDGET ->
                BoardWidgetView(
                    item = item,
                    snapshot = snapshot,
                    store = store,
                    designColors = designColors,
                    palette = palette,
                    dark = palette.dark,
                )
            BoardItemRenderKind.UNKNOWN -> UnknownItemPlaceholderView(content, designColors, palette)
            BoardItemRenderKind.SKIP -> Unit
        }
        if (peerSelection != null && !exportMode) {
            val pColor = peerColor(designColors, peerSelection.colorIndex)
            val invScale = (1f / zoom.coerceAtLeast(0.2f)).coerceIn(0.35f, 4f)
            Canvas(
                modifier =
                    Modifier.matchParentSize().semantics {
                        testTag = "board-peer-ring-$id"
                        stateDescription = if (peerSelection.editing) "正在编辑" else "已选中"
                        contentDescription =
                            "${peerSelection.name} ${if (peerSelection.editing) "正在编辑" else "已选中"}"
                    },
            ) {
                val strokePx = 2.dp.toPx() * invScale
                val dashPx = 6.dp.toPx() * invScale
                val effect =
                    if (peerSelection.editing) PathEffect.dashPathEffect(floatArrayOf(dashPx, dashPx), 0f)
                    else null
                drawRect(
                    color = pColor,
                    style = Stroke(width = strokePx, pathEffect = effect),
                )
            }
            Box(
                modifier =
                    Modifier.align(Alignment.TopStart)
                        .layout { measurable, constraints ->
                            val placeable = measurable.measure(constraints.copy(minWidth = 0, minHeight = 0))
                            val gapPx = (3.dp.roundToPx())
                            layout(0, 0) {
                                placeable.place(0, -(placeable.height * invScale).roundToInt() - gapPx)
                            }
                        }
                        .graphicsLayer {
                            scaleX = invScale
                            scaleY = invScale
                            transformOrigin = TransformOrigin(0f, 1f)
                        }
                        .background(
                            color = pColor,
                            shape = RoundedCornerShape(topStart = 6.dp, topEnd = 6.dp, bottomEnd = 6.dp, bottomStart = 0.dp),
                        )
                        .padding(horizontal = 7.dp, vertical = 3.dp)
                        .then(
                            if (peerSelection.editing) {
                                Modifier.semantics { testTag = "board-peer-editing-$id" }
                            } else {
                                Modifier
                            }
                        ),
            ) {
                Text(
                    text = peerSelection.name,
                    color = Color.White,
                    fontSize = 11.sp,
                    lineHeight = 12.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun NoteItemView(
    itemId: String,
    f: BoardRect,
    content: JSONObject,
    style: JSONObject,
    designColors: DesignTokens.Colors,
    palette: JourneyPalette,
    locked: Boolean,
    marqueeActive: Boolean,
    onChecklistToggle: ((Int) -> Unit)?,
) {
    val variant = style.s("variant").ifBlank { "plain" }
    val isKraft = variant == "kraft"
    val bg =
        if (isKraft) BOARD_KRAFT_BG
        else resolveNoteCardColor(style.s("color").ifBlank { null }, designColors)
    val ink = if (isKraft) BOARD_KRAFT_INK else palette.text
    val fontSizeSp = noteFontSizeSp(style.s("fontSize"))
    val shape =
        when (variant) {
            "kraft" -> RoundedCornerShape(3.dp)
            "tape" -> RoundedCornerShape(2.dp)
            "torn" -> TornNoteShape
            else -> RoundedCornerShape(topStart = 6.dp, topEnd = 6.dp, bottomEnd = 20.dp, bottomStart = 6.dp)
        }
    val topPad = if (variant == "tape") 24.dp else 16.dp
    val bottomPad = if (variant == "torn") 22.dp else 16.dp

    Box(Modifier.fillMaxSize()) {
        Box(
            Modifier.fillMaxSize()
                .shadow(if (variant == "torn") 4.dp else 6.dp, shape, clip = false)
                .clip(shape)
                .background(bg)
        ) {
            Canvas(Modifier.fillMaxSize()) {
                when (variant) {
                    "lined" -> {
                        val stepPx = (fontSizeSp * 1.45f).sp.toPx()
                        val startY = 16.dp.toPx() + stepPx
                        var y = startY
                        val lineColor = ink.copy(alpha = 0.16f)
                        while (y < size.height) {
                            drawLine(lineColor, Offset(0f, y), Offset(size.width, y), strokeWidth = 1.dp.toPx())
                            y += stepPx
                        }
                        drawLine(
                            designColors.inkRed.copy(alpha = 0.45f),
                            Offset(10.dp.toPx(), 0f),
                            Offset(10.dp.toPx(), size.height),
                            strokeWidth = 1.dp.toPx(),
                        )
                    }
                    "grid" -> {
                        val step = 18.dp.toPx()
                        val offset = 7.dp.toPx()
                        val lineColor = ink.copy(alpha = 0.10f)
                        var x = offset
                        while (x < size.width) {
                            drawLine(lineColor, Offset(x, 0f), Offset(x, size.height), strokeWidth = 1.dp.toPx())
                            x += step
                        }
                        var y = offset
                        while (y < size.height) {
                            drawLine(lineColor, Offset(0f, y), Offset(size.width, y), strokeWidth = 1.dp.toPx())
                            y += step
                        }
                    }
                    "kraft" -> {
                        drawRect(
                            Brush.linearGradient(
                                listOf(Color(0x1FFFFFFF), Color.Transparent, Color(0x1A000000)),
                                start = Offset.Zero,
                                end = Offset(size.width, size.height),
                            )
                        )
                    }
                    else -> {
                        drawRect(
                            Brush.linearGradient(
                                listOf(Color(0x40FFFFFF), Color.Transparent, Color(0x10000000)),
                                start = Offset.Zero,
                                end = Offset(size.width * 0.6f, size.height),
                            )
                        )
                    }
                }
            }

            RichNoteContentView(
                itemId = itemId,
                content = content,
                style = style,
                defaultInk = ink,
                designColors = designColors,
                locked = locked,
                marqueeActive = marqueeActive,
                onChecklistToggle = onChecklistToggle,
                modifier =
                    Modifier.fillMaxSize()
                        .padding(start = 16.dp, end = 16.dp, top = topPad, bottom = bottomPad),
            )
        }

        if (variant == "tape") {
            Box(
                Modifier.align(Alignment.TopCenter)
                    .offset(y = (-10).dp)
                    .size(width = 72.dp, height = 22.dp)
                    .graphicsLayer { rotationZ = -3f }
                    .shadow(1.dp, RoundedCornerShape(1.dp))
                    .background(boardTapeColor(palette.dark), RoundedCornerShape(1.dp))
            )
        }
    }
}

@Composable
private fun TextItemView(
    f: BoardRect,
    scale: Float,
    content: JSONObject,
    style: JSONObject,
    designColors: DesignTokens.Colors,
    palette: JourneyPalette,
    onTextMeasure: ((BoardSize) -> Unit)? = null,
) {
    val sizeKey = style.s("size").ifBlank { "body" }
    val variant = style.s("variant").ifBlank { "plain" }
    val autoWidth = style.opt("autoWidth") != false
    val text = content.s("text")
    val display = text.ifEmpty { "输入文字" }

    val baseFontSize =
        when (sizeKey) {
            "title" -> 28f
            "small", "meta" -> 14f
            else -> 18f
        }
    val baseWeight =
        when {
            variant == "outline" -> FontWeight.ExtraBold
            variant == "hand" -> FontWeight.Normal
            sizeKey == "title" -> FontWeight.Bold
            sizeKey == "small" || sizeKey == "meta" -> FontWeight.Medium
            else -> FontWeight.SemiBold
        }
    val baseColor =
        when {
            text.isEmpty() -> palette.muted
            variant == "label" -> designColors.onPrimary
            sizeKey == "small" || sizeKey == "meta" -> palette.muted
            else -> palette.text
        }
    val fontFamily = if (variant == "hand") FontFamily.Cursive else FontFamily.Default

    val markerColor = lerp(designColors.noteYellow, designColors.primary, 0.30f)
    val currentDensity = LocalDensity.current

    Box(
        modifier =
            Modifier.layout { measurable, _ ->
                    val childConstraints =
                        if (autoWidth) Constraints()
                        else Constraints.fixedWidth(max(24.0, f.w / scale).dp.roundToPx())
                    val placeable = measurable.measure(childConstraints)
                    val scaledDp =
                        scaledTextBoxSize(
                            unscaledW = (placeable.width / density).toDouble(),
                            unscaledH = (placeable.height / density).toDouble(),
                            scale = scale.toDouble(),
                            autoWidth = autoWidth,
                            frameW = f.w,
                        )
                    val scaledW = scaledDp.w.dp.roundToPx()
                    val scaledH = scaledDp.h.dp.roundToPx()
                    layout(scaledW, scaledH) {
                        placeable.place(0, 0)
                    }
                }
                .onGloballyPositioned { coords ->
                    val measuredW = coords.size.width / currentDensity.density.toDouble()
                    val measuredH = coords.size.height / currentDensity.density.toDouble()
                    onTextMeasure?.invoke(BoardSize(measuredW, measuredH))
                }
    ) {
        Box(
            modifier =
                Modifier.graphicsLayer {
                    transformOrigin = TransformOrigin(0f, 0f)
                    scaleX = scale
                    scaleY = scale
                }
                    .then(
                        if (variant == "label") {
                            Modifier.shadow(4.dp, RoundedCornerShape(999.dp))
                                .background(designColors.primary, RoundedCornerShape(999.dp))
                                .padding(horizontal = 12.dp, vertical = 4.dp)
                        } else {
                            Modifier.padding(4.dp)
                        }
                    )
        ) {
            val textModifier =
                if (variant == "marker") {
                    Modifier.padding(horizontal = 2.dp)
                } else {
                    Modifier
                }
            val lineHeightSp = (baseFontSize * 1.35f).sp
            Box {
                if (variant == "marker") {
                    Box(
                        Modifier.matchParentSize()
                            .padding(top = (baseFontSize * 0.55f).dp, bottom = (baseFontSize * 0.08f).dp)
                            .background(markerColor, RoundedCornerShape(3.dp))
                    )
                }
                if (variant == "outline") {
                    Text(
                        text = display,
                        style =
                            TextStyle(
                                color = designColors.surface,
                                fontSize = baseFontSize.sp,
                                lineHeight = lineHeightSp,
                                fontWeight = baseWeight,
                                fontFamily = fontFamily,
                                drawStyle =
                                    Stroke(
                                        width = textOutlineStrokePx(baseFontSize, currentDensity.density),
                                        join = StrokeJoin.Round,
                                    ),
                                shadow =
                                    Shadow(
                                        Color(0x4D000000),
                                        Offset(0f, with(currentDensity) { 3.dp.toPx() }),
                                        with(currentDensity) { 4.dp.toPx() },
                                    ),
                            ),
                        modifier = textModifier,
                    )
                }
                Text(
                    text = display,
                    color = baseColor,
                    fontSize = baseFontSize.sp,
                    lineHeight = lineHeightSp,
                    fontWeight = baseWeight,
                    fontFamily = fontFamily,
                    modifier = textModifier,
                )
            }
        }
    }
}

@Composable
private fun EmojiItemView(
    f: BoardRect,
    content: JSONObject,
    style: JSONObject,
) {
    val ch = content.s("char").ifBlank { content.s("emoji").ifBlank { "✨" } }
    val variant = style.s("variant").ifBlank { "plain" }
    val fontSize = (min(f.w, f.h) * 0.72).coerceAtLeast(12.0).sp
    val shadow =
        when (variant) {
            "sticker" -> Shadow(Color.White, Offset.Zero, 6f)
            "shadow" -> Shadow(Color(0x4D000000), Offset(0f, 6f), 10f)
            else -> null
        }

    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        if (variant == "sticker") {
            val haloStyle = TextStyle(fontSize = fontSize, color = Color.White, shadow = Shadow(Color(0x44000000), Offset(0f, 4f), 6f))
            Text(ch, style = haloStyle, modifier = Modifier.offset(x = 2.dp))
            Text(ch, style = haloStyle, modifier = Modifier.offset(x = (-2).dp))
            Text(ch, style = haloStyle, modifier = Modifier.offset(y = 2.dp))
            Text(ch, style = haloStyle, modifier = Modifier.offset(y = (-2).dp))
        }
        Text(
            text = ch,
            style = TextStyle(fontSize = fontSize, shadow = shadow),
        )
    }
}

@Composable
private fun ImageItemView(
    itemId: String,
    f: BoardRect,
    content: JSONObject,
    style: JSONObject,
    store: JourneyStore,
    tripId: String,
    zoom: Float,
    designColors: DesignTokens.Colors,
    palette: JourneyPalette,
    shouldPlayGif: Boolean,
    showGifPlayButton: Boolean,
    reducedMotion: Boolean,
    onManualPlayGif: () -> Unit,
    onOneShotGifComplete: () -> Unit,
) {
    val frameStyle =
        style.s("frameStyle").ifBlank {
            if (jsTruthy(style.opt("polaroid"))) "polaroid" else "none"
        }
    val assetId = content.s("assetId")
    val src = content.s("src")
    val density = LocalDensity.current
    val isGif = isGifContent(content.s("mime"), content.optBoolean("animated", false))
    val variant =
        chooseImageAssetVariant(
            worldW = f.w,
            worldH = f.h,
            zoom = zoom.toDouble(),
            isGif = isGif,
            shouldPlayGif = shouldPlayGif,
            density = density.density.toDouble(),
        )
    val oneShot = isGif && reducedMotion && shouldPlayGif
    val caption = content.s("caption")

    val contentScale = if (frameStyle == "sticker") ContentScale.Fit else ContentScale.Crop
    val outerShape: Shape? =
        when (frameStyle) {
            "polaroid" -> RoundedCornerShape(4.dp)
            "tape" -> RoundedCornerShape(2.dp)
            "stamp" -> with(density) { stampShape(5.dp.toPx(), 12.dp.toPx()) }
            "circle" -> CircleShape
            "card" -> RoundedCornerShape(16.dp)
            "sticker" -> null
            else -> RoundedCornerShape(12.dp)
        }

    Box(Modifier.fillMaxSize()) {
        val frameMod =
            when (frameStyle) {
                "sticker" -> Modifier.fillMaxSize()
                "circle" ->
                    Modifier.fillMaxSize()
                        .shadow(6.dp, CircleShape)
                        .clip(CircleShape)
                        .border(4.dp, designColors.surface, CircleShape)
                "card" ->
                    Modifier.fillMaxSize()
                        .shadow(8.dp, RoundedCornerShape(16.dp))
                        .background(designColors.surface, RoundedCornerShape(16.dp))
                        .padding(6.dp)
                "polaroid" ->
                    Modifier.fillMaxSize()
                        .shadow(6.dp, RoundedCornerShape(4.dp))
                        .background(designColors.surface, RoundedCornerShape(4.dp))
                "stamp" ->
                    Modifier.fillMaxSize()
                        .clip(outerShape!!)
                        .background(designColors.surface)
                        .padding(9.dp)
                "tape" ->
                    Modifier.fillMaxSize()
                        .shadow(5.dp, RoundedCornerShape(2.dp))
                        .clip(RoundedCornerShape(2.dp))
                else ->
                    Modifier.fillMaxSize()
                        .shadow(5.dp, RoundedCornerShape(12.dp))
                        .clip(RoundedCornerShape(12.dp))
            }

        Box(frameMod) {
            if (frameStyle == "polaroid") {
                Column(Modifier.fillMaxSize().padding(start = 8.dp, end = 8.dp, top = 8.dp, bottom = 6.dp)) {
                    BoardAssetImage(
                        store = store,
                        tripId = tripId,
                        assetId = assetId,
                        src = src,
                        variant = variant,
                        isGif = isGif,
                        playAnimated = shouldPlayGif,
                        oneShot = oneShot,
                        reducedMotion = reducedMotion,
                        onManualPlay = onManualPlayGif,
                        onOneShotComplete = onOneShotGifComplete,
                        contentScale = ContentScale.Crop,
                        showPlayButton = showGifPlayButton,
                        playButtonTag = "board-gif-play-$itemId",
                        modifier = Modifier.weight(1f).fillMaxWidth().clip(RoundedCornerShape(2.dp)),
                    )
                    Box(
                        Modifier.height(26.dp).fillMaxWidth(),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (caption.isNotEmpty()) {
                            Text(
                                text = caption,
                                color = palette.muted,
                                fontSize = 12.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            } else {
                val innerClip =
                    when (frameStyle) {
                        "card" -> RoundedCornerShape(11.dp)
                        "circle" -> CircleShape
                        else -> null
                    }
                BoardAssetImage(
                    store = store,
                    tripId = tripId,
                    assetId = assetId,
                    src = src,
                    variant = variant,
                    isGif = isGif,
                    playAnimated = shouldPlayGif,
                    oneShot = oneShot,
                    reducedMotion = reducedMotion,
                    onManualPlay = onManualPlayGif,
                    onOneShotComplete = onOneShotGifComplete,
                    contentScale = contentScale,
                    showPlayButton = showGifPlayButton,
                    playButtonTag = "board-gif-play-$itemId",
                    modifier = Modifier.fillMaxSize().let { if (innerClip != null) it.clip(innerClip) else it },
                )
            }
        }

        if (frameStyle == "tape") {
            val tape = boardTapeColor(palette.dark)
            Box(
                Modifier.align(Alignment.TopStart)
                    .offset(x = (-18).dp, y = (-6).dp)
                    .size(width = 64.dp, height = 20.dp)
                    .graphicsLayer { rotationZ = -38f }
                    .background(tape, RoundedCornerShape(1.dp))
            )
            Box(
                Modifier.align(Alignment.BottomEnd)
                    .offset(x = 18.dp, y = 6.dp)
                    .size(width = 64.dp, height = 20.dp)
                    .graphicsLayer { rotationZ = -38f }
                    .background(tape, RoundedCornerShape(1.dp))
            )
        }
    }
}

@Composable
private fun GalleryItemView(
    itemId: String,
    f: BoardRect,
    content: JSONObject,
    style: JSONObject,
    store: JourneyStore,
    tripId: String,
    zoom: Float,
    designColors: DesignTokens.Colors,
    palette: JourneyPalette,
    shouldPlayGif: Boolean,
    showGifPlayButton: Boolean,
    reducedMotion: Boolean,
    index: Int,
    marqueeActive: Boolean = false,
    exportMode: Boolean = false,
    onIndexChange: (Int) -> Unit,
    onAddImages: () -> Unit,
    onManualPlayGif: () -> Unit,
    onOneShotGifComplete: () -> Unit,
) {
    val images = content.a("images").rows()
    val frameStyle = style.s("frameStyle").ifBlank { "none" }
    val pad = GALLERY_PADDING[frameStyle] ?: GALLERY_PADDING.getValue("none")
    val pt = pad[0].dp
    val pr = pad[1].dp
    val pb = pad[2].dp
    val pl = pad[3].dp
    val winW = max(1.0, f.w - pad[3] - pad[1])
    val winH = max(1.0, f.h - pad[0] - pad[2])

    val count = images.size
    val safeIndex = if (count > 0) ((index % count) + count) % count else 0
    val current = images.getOrNull(safeIndex)

    val outerRadius =
        when (frameStyle) {
            "tape" -> 2.dp
            "polaroid" -> 4.dp
            "card" -> 18.dp
            else -> 14.dp
        }
    val innerRadius = if (frameStyle == "polaroid" || frameStyle == "tape") 2.dp else 12.dp
    val outerBg =
        if (frameStyle == "card" || frameStyle == "polaroid") designColors.surface
        else palette.elevated

    Box(Modifier.fillMaxSize()) {
        Box(
            Modifier.fillMaxSize()
                .shadow(5.dp, RoundedCornerShape(outerRadius))
                .background(outerBg, RoundedCornerShape(outerRadius))
                .padding(start = pl, top = pt, end = pr, bottom = pb)
        ) {
            Box(
                Modifier.fillMaxSize()
                    .clip(RoundedCornerShape(innerRadius))
                    .background(palette.text.copy(alpha = 0.06f))
            ) {
                if (current == null) {
                    if (!exportMode) {
                        Box(
                            Modifier.fillMaxSize()
                                .padding(10.dp)
                                .border(1.5.dp, palette.border, RoundedCornerShape(10.dp))
                                .clip(RoundedCornerShape(10.dp))
                                .clickable(enabled = !marqueeActive, onClick = onAddImages)
                                .semantics {
                                    testTag = "board-gallery-empty-add-$itemId"
                                    contentDescription = "添加图片"
                                },
                            contentAlignment = Alignment.Center,
                        ) {
                            Text("＋ 添加图片", color = palette.primary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }
                } else {
                    val crop = current.optJSONObject("crop")
                    val box =
                        galleryImageBox(
                            imgW = current.d("width", 1.0),
                            imgH = current.d("height", 1.0),
                            cropX = crop?.d("x", 0.0) ?: 0.0,
                            cropY = crop?.d("y", 0.0) ?: 0.0,
                            cropZoom = crop?.d("zoom", 1.0) ?: 1.0,
                            w = winW,
                            h = winH,
                        )
                    val density = LocalDensity.current
                    val isGif = isGifContent(current.s("mime"), current.optBoolean("animated", false))
                    val variant =
                        chooseImageAssetVariant(
                            worldW = winW,
                            worldH = winH,
                            zoom = zoom.toDouble(),
                            isGif = isGif,
                            shouldPlayGif = shouldPlayGif,
                            density = density.density.toDouble(),
                        )
                    val oneShot = isGif && reducedMotion && shouldPlayGif
                    Layout(
                        content = {
                            BoardAssetImage(
                                store = store,
                                tripId = tripId,
                                assetId = current.s("assetId"),
                                src = current.s("src"),
                                variant = variant,
                                isGif = isGif,
                                playAnimated = shouldPlayGif,
                                oneShot = oneShot,
                                reducedMotion = reducedMotion,
                                onManualPlay = onManualPlayGif,
                                onOneShotComplete = onOneShotGifComplete,
                                contentScale = ContentScale.Crop,
                                showPlayButton = showGifPlayButton,
                                playButtonTag = "board-gif-play-$itemId",
                                modifier = Modifier.fillMaxSize(),
                            )
                        },
                    ) { measurables, constraints ->
                        val pw = max(1, box.width.dp.roundToPx())
                        val ph = max(1, box.height.dp.roundToPx())
                        val placeable = measurables.first().measure(Constraints.fixed(pw, ph))
                        layout(constraints.maxWidth, constraints.maxHeight) {
                            placeable.place(box.left.dp.roundToPx(), box.top.dp.roundToPx())
                        }
                    }
                }

                if (count > 1 && !exportMode) {
                    Surface(
                        modifier =
                            Modifier.align(Alignment.CenterStart)
                                .padding(start = 10.dp)
                                .size(28.dp)
                                .clickable(enabled = !marqueeActive) { onIndexChange((safeIndex - 1 + count) % count) }
                                .semantics { testTag = "board-gallery-prev-$itemId" },
                        shape = CircleShape,
                        color = designColors.surface.copy(alpha = 0.85f),
                        shadowElevation = 2.dp,
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(Icons.Outlined.ChevronLeft, contentDescription = "上一张", tint = palette.text, modifier = Modifier.size(18.dp))
                        }
                    }
                    Surface(
                        modifier =
                            Modifier.align(Alignment.CenterEnd)
                                .padding(end = 10.dp)
                                .size(28.dp)
                                .clickable(enabled = !marqueeActive) { onIndexChange((safeIndex + 1) % count) }
                                .semantics { testTag = "board-gallery-next-$itemId" },
                        shape = CircleShape,
                        color = designColors.surface.copy(alpha = 0.85f),
                        shadowElevation = 2.dp,
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(Icons.Outlined.ChevronRight, contentDescription = "下一张", tint = palette.text, modifier = Modifier.size(18.dp))
                        }
                    }
                    Row(
                        modifier =
                            Modifier.align(Alignment.BottomCenter)
                                .padding(bottom = 8.dp)
                                .background(Color(0x2E000000), RoundedCornerShape(999.dp))
                                .padding(horizontal = 6.dp, vertical = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        for (k in 0 until count) {
                            Box(
                                Modifier.height(6.dp)
                                    .width(if (k == safeIndex) 16.dp else 6.dp)
                                    .background(
                                        if (k == safeIndex) Color.White else Color(0x8CFFFFFF),
                                        RoundedCornerShape(3.dp),
                                    )
                            )
                        }
                    }
                }
            }
        }

        if (frameStyle == "tape") {
            val tape = boardTapeColor(palette.dark)
            Box(
                Modifier.align(Alignment.TopStart)
                    .offset(x = (-18).dp, y = (-6).dp)
                    .size(width = 64.dp, height = 20.dp)
                    .graphicsLayer { rotationZ = -38f }
                    .background(tape, RoundedCornerShape(1.dp))
            )
            Box(
                Modifier.align(Alignment.BottomEnd)
                    .offset(x = 18.dp, y = 6.dp)
                    .size(width = 64.dp, height = 20.dp)
                    .graphicsLayer { rotationZ = -38f }
                    .background(tape, RoundedCornerShape(1.dp))
            )
        }
    }
}

@Composable
private fun TodoItemView(
    content: JSONObject,
    style: JSONObject,
    designColors: DesignTokens.Colors,
    palette: JourneyPalette,
    locked: Boolean = false,
    marqueeActive: Boolean = false,
    onTodoToggle: ((JSONObject) -> Unit)? = null,
) {
    val colorKey = noteColor(style.s("color").ifBlank { "gray" })
    val variant = style.s("variant").ifBlank { "plain" }
    val bg =
        when {
            variant == "glass" -> palette.elevated.copy(alpha = 0.85f)
            colorKey == "gray" -> designColors.surface
            else -> resolveNoteCardColor(colorKey, designColors)
        }
    val shape = RoundedCornerShape(if (variant == "paper") 3.dp else 14.dp)
    val todoItems = content.a("items").rows()
    val doneCount = todoItems.count { it.optBoolean("done", false) }
    val title = content.s("title").ifBlank { "待办" }

    Box(
        Modifier.fillMaxSize()
            .shadow(5.dp, shape)
            .clip(shape)
            .background(bg)
            .then(if (variant == "glass") Modifier.border(1.dp, palette.border, shape) else Modifier)
    ) {
        if (variant == "paper") {
            Canvas(Modifier.fillMaxSize()) {
                val step = 30.dp.toPx()
                var y = 48.dp.toPx()
                val lineColor = palette.text.copy(alpha = 0.12f)
                while (y < size.height) {
                    drawLine(lineColor, Offset(0f, y), Offset(size.width, y), strokeWidth = 1.dp.toPx())
                    y += step
                }
            }
        }

        Column(
            modifier = Modifier.fillMaxSize().padding(start = 12.dp, end = 12.dp, top = 12.dp, bottom = 10.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = title,
                    color = palette.text,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = "$doneCount/${todoItems.size}",
                    color = palette.muted,
                    fontSize = 12.sp,
                )
            }
            if (todoItems.isNotEmpty()) {
                val fraction = doneCount.toFloat() / todoItems.size.toFloat()
                Box(
                    Modifier.fillMaxWidth()
                        .height(4.dp)
                        .clip(RoundedCornerShape(2.dp))
                        .background(palette.text.copy(alpha = 0.10f))
                ) {
                    Box(
                        Modifier.fillMaxHeight()
                            .fillMaxWidth(fraction)
                            .background(designColors.primary, RoundedCornerShape(2.dp))
                    )
                }
            }
            if (todoItems.isEmpty()) {
                Text("暂无待办事项", color = palette.muted, fontSize = 13.sp)
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    todoItems.forEach { row ->
                        val isDone = row.optBoolean("done", false)
                        val rowId = row.s("id")
                        val rowText = row.s("text")
                        val canToggle = !locked && !marqueeActive && onTodoToggle != null && rowId.isNotEmpty()
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Box(
                                modifier =
                                    Modifier.size(22.dp)
                                        .clip(RoundedCornerShape(6.dp))
                                        .then(
                                            if (canToggle) {
                                                Modifier.clickable {
                                                    onTodoToggle?.invoke(toggleTodoItem(content, rowId))
                                                }
                                            } else {
                                                Modifier
                                            }
                                        )
                                        .semantics {
                                            role = Role.Checkbox
                                            stateDescription = if (isDone) "已完成" else "未完成"
                                            contentDescription = rowText.ifEmpty { "待办项" }
                                        },
                                contentAlignment = Alignment.Center,
                            ) {
                                Box(
                                    modifier =
                                        Modifier.size(18.dp)
                                            .clip(RoundedCornerShape(6.dp))
                                            .background(if (isDone) designColors.primary else designColors.surface)
                                            .border(
                                                1.5.dp,
                                                if (isDone) designColors.primary else palette.text.copy(alpha = 0.45f),
                                                RoundedCornerShape(6.dp),
                                            ),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    if (isDone) {
                                        Icon(
                                            Icons.Outlined.Check,
                                            contentDescription = null,
                                            tint = designColors.onPrimary,
                                            modifier = Modifier.size(12.dp),
                                        )
                                    }
                                }
                            }
                            Text(
                                text = rowText,
                                color = if (isDone) palette.muted else palette.text,
                                fontSize = 14.sp,
                                lineHeight = 19.sp,
                                textDecoration = if (isDone) TextDecoration.LineThrough else TextDecoration.None,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SectionItemView(
    f: BoardRect,
    zoom: Float,
    content: JSONObject,
    style: JSONObject,
    designColors: DesignTokens.Colors,
    palette: JourneyPalette,
) {
    val colorKey = noteColor(style.s("color").ifBlank { "blue" })
    val variant = style.s("variant").ifBlank { "plain" }
    val dashed = variant == "dashed"
    val metrics = sectionVisualMetrics(f.w, zoom.toDouble(), dashed)
    val sc = resolveNoteCardColor(colorKey, designColors)
    val fill =
        when (variant) {
            "dashed" -> sc.copy(alpha = 0.10f)
            "solid" -> sc.copy(alpha = 0.18f)
            else -> sc.copy(alpha = 0.30f)
        }
    val strokeColor = lerp(sc, palette.text, 0.22f)
    val title = content.s("title").ifBlank { "未命名分区" }
    val tabBg =
        if (variant == "solid") lerp(sc, palette.text, 0.45f)
        else lerp(sc, designColors.surface, 0.15f)
    val tabTextColor = if (variant == "solid") designColors.surface else palette.text

    Box(Modifier.fillMaxSize()) {
        Canvas(Modifier.fillMaxSize()) {
            val radius = metrics.cornerRadiusDp.dp.toPx()
            drawRoundRect(
                color = fill,
                cornerRadius = CornerRadius(radius, radius),
            )
            drawRoundRect(
                color = strokeColor,
                cornerRadius = CornerRadius(radius, radius),
                style =
                    Stroke(
                        width = metrics.borderWidthDp.dp.toPx(),
                        pathEffect =
                            if (dashed) {
                                PathEffect.dashPathEffect(
                                    floatArrayOf(metrics.dashOnDp.dp.toPx(), metrics.dashOffDp.dp.toPx())
                                )
                            } else {
                                null
                            },
                    ),
            )
        }

        Surface(
            modifier =
                Modifier.align(Alignment.TopStart)
                    .offset(y = (-36).dp)
                    .height(30.dp)
                    .widthIn(max = metrics.titleMaxWidthDp.dp)
                    .graphicsLayer {
                        transformOrigin = TransformOrigin(0f, 1f)
                        scaleX = metrics.titleScale.toFloat()
                        scaleY = metrics.titleScale.toFloat()
                    },
            shape = RoundedCornerShape(10.dp),
            color = tabBg,
            shadowElevation = 1.dp,
        ) {
            Box(Modifier.padding(horizontal = 12.dp), contentAlignment = Alignment.CenterStart) {
                Text(
                    text = title,
                    color = tabTextColor,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun StrokeItemView(
    content: JSONObject,
    style: JSONObject,
    designColors: DesignTokens.Colors,
    dark: Boolean,
) {
    val tool =
        if (content.s("tool") == "highlighter" || style.s("tool") == "highlighter") "highlighter"
        else "pen"
    val look = strokeLook(tool, style.s("color").ifBlank { null }, style.dNullable("size"))
    val color = resolveBoardTokenColor(look.stroke, designColors)
    val points = itemStrokePoints(content)
    val blendMode =
        if (tool == "highlighter") {
            if (dark) BlendMode.Screen else BlendMode.Multiply
        } else {
            BlendMode.SrcOver
        }

    Canvas(Modifier.fillMaxSize()) {
        if (points.isEmpty()) return@Canvas
        val path = buildStrokeCanvasPath(points, density)
        drawPath(
            path = path,
            color = color.copy(alpha = look.opacity.toFloat()),
            style =
                Stroke(
                    width = look.width.toFloat() * density,
                    cap = StrokeCap.Round,
                    join = StrokeJoin.Round,
                ),
            blendMode = blendMode,
        )
    }
}

@Composable
private fun UnknownItemPlaceholderView(
    content: JSONObject,
    designColors: DesignTokens.Colors,
    palette: JourneyPalette,
) {
    val type = content.s("type")
    Box(
        modifier =
            Modifier.fillMaxSize()
                .background(designColors.surface.copy(alpha = 0.85f), RoundedCornerShape(14.dp))
                .border(1.dp, palette.border, RoundedCornerShape(14.dp))
                .padding(12.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = if (type.isNotEmpty()) "暂不支持的内容 ($type)" else "暂不支持的内容",
            color = palette.muted,
            fontSize = 12.sp,
            textAlign = TextAlign.Center,
        )
    }
}
