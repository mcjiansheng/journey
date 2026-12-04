package wang.jscloud.journey

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import org.json.JSONObject

private val GUIDE_COLOR = Color(0xFFE5487D)

internal fun resolvedFrameForDisplay(
    item: JSONObject,
    liveFrames: Map<String, BoardFrame>,
    measuredTextSizes: Map<String, BoardSize>,
): BoardFrame {
    val id = item.s("id")
    val base = liveFrames[id] ?: itemBoardFrameWithRotation(item)
    if (itemContentObj(item).s("type") == "text") {
        val m = measuredTextSizes[id]
        if (m != null) {
            val autoWidth = itemStyleObj(item).opt("autoWidth") != false
            return base.copy(w = if (autoWidth) m.w else base.w, h = m.h)
        }
    }
    return base
}

@Composable
fun BoardOverlays(
    view: BoardViewport,
    selectedItems: List<JSONObject>,
    activeItems: List<JSONObject>,
    liveFrames: Map<String, BoardFrame>,
    measuredTextSizes: Map<String, BoardSize>,
    sectionHints: Map<String, String>,
    marqueeRect: BoardRect?,
    guides: List<SnapGuide>,
    dimLabel: String?,
    groupAngleLabel: String?,
    editingId: String?,
    gestureActive: Boolean,
    handlesEnabled: Boolean = true,
    designColors: DesignTokens.Colors,
    palette: JourneyPalette,
    stageCoordsProvider: () -> LayoutCoordinates?,
    onSingleHandleDragStart: (itemId: String, anchor: String) -> Unit,
    onGroupHandleDragStart: (anchor: String) -> Unit,
    onHandleDragMove: (worldPt: BoardPoint) -> Unit,
    onHandleDragEnd: () -> Unit,
    onHandleDragCancel: () -> Unit,
) {
    val density = LocalDensity.current.density
    val latestView by rememberUpdatedState(view)
    val latestStageCoordsProvider by rememberUpdatedState(stageCoordsProvider)
    val latestOnHandleDragMove by rememberUpdatedState(onHandleDragMove)
    val latestOnHandleDragEnd by rememberUpdatedState(onHandleDragEnd)
    val latestOnHandleDragCancel by rememberUpdatedState(onHandleDragCancel)

    val multi = selectedItems.size > 1
    val single = if (selectedItems.size == 1) selectedItems.first() else null
    val groupLocked = multi && selectedItems.all(::itemLocked)
    val selectedFrames =
        selectedItems.map { resolvedFrameForDisplay(it, liveFrames, measuredTextSizes) }
    val groupBox = if (multi) groupBounds(selectedFrames) else null

    Box(Modifier.fillMaxSize()) {
        Canvas(Modifier.fillMaxSize()) {
            // Section membership / parent highlights
            if (sectionHints.isNotEmpty()) {
                val hintDash = PathEffect.dashPathEffect(floatArrayOf(5.dp.toPx(), 4.dp.toPx()))
                for (it in activeItems) {
                    val hint = sectionHints[it.s("id")] ?: continue
                    val f = resolvedFrameForDisplay(it, liveFrames, measuredTextSizes)
                    val corners = frameCorners(f).map { p ->
                        val sp = toScreen(p, view)
                        Offset((sp.x * density).toFloat(), (sp.y * density).toFloat())
                    }
                    val path =
                        Path().apply {
                            moveTo(corners[0].x, corners[0].y)
                            lineTo(corners[1].x, corners[1].y)
                            lineTo(corners[2].x, corners[2].y)
                            lineTo(corners[3].x, corners[3].y)
                            close()
                        }
                    if (hint == "parent") {
                        drawPath(path, palette.primary.copy(alpha = 0.06f))
                    }
                    drawPath(
                        path = path,
                        color = palette.primary.copy(alpha = if (hint == "parent") 0.85f else 0.75f),
                        style = Stroke(width = (if (hint == "parent") 2.dp else 1.5.dp).toPx(), pathEffect = hintDash),
                    )
                }
            }

            // Selected item outlines (solid 1.5dp for single, 1dp for multi members)
            for (i in selectedItems.indices) {
                val f = selectedFrames[i]
                val corners = frameCorners(f).map { p ->
                    val sp = toScreen(p, view)
                    Offset((sp.x * density).toFloat(), (sp.y * density).toFloat())
                }
                val path =
                    Path().apply {
                        moveTo(corners[0].x, corners[0].y)
                        lineTo(corners[1].x, corners[1].y)
                        lineTo(corners[2].x, corners[2].y)
                        lineTo(corners[3].x, corners[3].y)
                        close()
                    }
                drawPath(
                    path = path,
                    color = palette.primary.copy(alpha = if (multi) 0.75f else 1f),
                    style = Stroke(width = (if (multi) 1.dp else 1.5.dp).toPx()),
                )

                // Single-item rotate handle stem
                if (!multi &&
                    single != null &&
                    editingId != single.s("id") &&
                    !itemLocked(single) &&
                    itemContentObj(single).s("type") != "section"
                ) {
                    val topMid = Offset((corners[0].x + corners[1].x) / 2f, (corners[0].y + corners[1].y) / 2f)
                    val a = rad(f.rotation)
                    val nx = sin(a).toFloat()
                    val ny = -cos(a).toFloat()
                    val stemTip = Offset(topMid.x + nx * 30.dp.toPx(), topMid.y + ny * 30.dp.toPx())
                    drawLine(
                        color = palette.primary.copy(alpha = 0.6f),
                        start = topMid,
                        end = stemTip,
                        strokeWidth = 1.5.dp.toPx(),
                    )
                }
            }

            // Multi-selection dashed group box + rotate handle stem
            if (groupBox != null) {
                val tl = toScreen(BoardPoint(groupBox.x, groupBox.y), view)
                val br = toScreen(BoardPoint(groupBox.x + groupBox.w, groupBox.y + groupBox.h), view)
                val leftPx = (tl.x * density).toFloat()
                val topPx = (tl.y * density).toFloat()
                val wPx = ((br.x - tl.x) * density).toFloat()
                val hPx = ((br.y - tl.y) * density).toFloat()
                drawRect(
                    color = palette.primary,
                    topLeft = Offset(leftPx, topPx),
                    size = Size(wPx, hPx),
                    style =
                        Stroke(
                            width = 1.5.dp.toPx(),
                            pathEffect = PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 4.dp.toPx())),
                        ),
                )
                if (!groupLocked) {
                    val topMid = Offset(leftPx + wPx / 2f, topPx)
                    drawLine(
                        color = palette.primary.copy(alpha = 0.6f),
                        start = topMid,
                        end = Offset(topMid.x, topMid.y - 30.dp.toPx()),
                        strokeWidth = 1.5.dp.toPx(),
                    )
                }
            }

            // Marquee rectangle
            if (marqueeRect != null) {
                val tl = toScreen(BoardPoint(marqueeRect.x, marqueeRect.y), view)
                val br = toScreen(BoardPoint(marqueeRect.x + marqueeRect.w, marqueeRect.y + marqueeRect.h), view)
                val leftPx = (tl.x * density).toFloat()
                val topPx = (tl.y * density).toFloat()
                val wPx = ((br.x - tl.x) * density).toFloat()
                val hPx = ((br.y - tl.y) * density).toFloat()
                drawRect(
                    color = palette.primary.copy(alpha = 0.10f),
                    topLeft = Offset(leftPx, topPx),
                    size = Size(wPx, hPx),
                )
                drawRect(
                    color = palette.primary,
                    topLeft = Offset(leftPx, topPx),
                    size = Size(wPx, hPx),
                    style = Stroke(width = 1.dp.toPx()),
                )
            }

            // Alignment snap guides
            if (guides.isNotEmpty()) {
                val guideDash = PathEffect.dashPathEffect(floatArrayOf(5.dp.toPx(), 4.dp.toPx()))
                for (g in guides) {
                    val startPt =
                        if (g.axis == "x") toScreen(BoardPoint(g.pos, g.from), view)
                        else toScreen(BoardPoint(g.from, g.pos), view)
                    val endPt =
                        if (g.axis == "x") toScreen(BoardPoint(g.pos, g.to), view)
                        else toScreen(BoardPoint(g.to, g.pos), view)
                    drawLine(
                        color = GUIDE_COLOR,
                        start = Offset((startPt.x * density).toFloat(), (startPt.y * density).toFloat()),
                        end = Offset((endPt.x * density).toFloat(), (endPt.y * density).toFloat()),
                        strokeWidth = 1.5.dp.toPx(),
                        pathEffect = guideDash,
                    )
                }
            }
        }

        // Semantic tags for marquee and guides (used in UI tests / accessibility)
        if (marqueeRect != null) {
            Box(Modifier.size(1.dp).semantics { testTag = "board-marquee-rect" })
        }
        if (guides.isNotEmpty()) {
            Box(Modifier.size(1.dp).semantics { testTag = "board-snap-guides" })
        }

        // Selected item lock badge(s) — shown ONLY when selected (§5 B3)
        for (i in selectedItems.indices) {
            val item = selectedItems[i]
            if (!itemLocked(item)) continue
            val neScreen = toScreen(frameCorners(selectedFrames[i])[1], view)
            Surface(
                modifier =
                    Modifier.offset {
                            IntOffset(
                                ((neScreen.x - 11.0) * density).roundToInt(),
                                ((neScreen.y - 11.0) * density).roundToInt(),
                            )
                        }
                        .size(22.dp)
                        .semantics { testTag = "board-lock-${item.s("id")}" },
                shape = CircleShape,
                color = designColors.surface,
                shadowElevation = 2.dp,
                border = BorderStroke(1.dp, palette.border),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        Icons.Outlined.Lock,
                        contentDescription = "已锁定",
                        tint = palette.muted,
                        modifier = Modifier.size(13.dp),
                    )
                }
            }
        }

        // Single-selection interactive handles + dim label
        if (single != null && !multi && editingId != single.s("id")) {
            val singleId = single.s("id")
            val singleType = itemContentObj(single).s("type")
            val singleLocked = itemLocked(single)
            val f = selectedFrames.first()
            val cornersWorld = frameCorners(f)
            val cornersScreen = cornersWorld.map { toScreen(it, view) }

            if (!singleLocked && handlesEnabled) {
                // 4 corner handles (44dp hot area, 13dp visible circle)
                CORNER_HANDLES.forEachIndexed { idx, anchor ->
                    val sp = cornersScreen[idx]
                    HandleTarget(
                        centerScreenDp = sp,
                        density = density,
                        tag = "board-handle-$anchor",
                        description = "缩放手柄 $anchor",
                        stageCoordsProvider = { latestStageCoordsProvider() },
                        onDragStart = { onSingleHandleDragStart(singleId, anchor) },
                        onDragMove = { pt -> latestOnHandleDragMove(toWorld(pt, latestView)) },
                        onDragEnd = { latestOnHandleDragEnd() },
                        onDragCancel = { latestOnHandleDragCancel() },
                    ) {
                        Box(
                            Modifier.size(13.dp)
                                .shadow(2.dp, CircleShape)
                                .background(designColors.surface, CircleShape)
                                .border(2.dp, palette.primary, CircleShape)
                        )
                    }
                }

                // Side handles for note / text / todo / section, or form-reshape edge handles for widgets
                val edges =
                    if (singleType == "widget") widgetEdgeHandles(single)
                    else B3_SIDE_HANDLES[singleType].orEmpty()
                for (side in edges) {
                    val sideWorld =
                        when (side) {
                            "n" -> BoardPoint((cornersWorld[0].x + cornersWorld[1].x) / 2.0, (cornersWorld[0].y + cornersWorld[1].y) / 2.0)
                            "e" -> BoardPoint((cornersWorld[1].x + cornersWorld[2].x) / 2.0, (cornersWorld[1].y + cornersWorld[2].y) / 2.0)
                            "s" -> BoardPoint((cornersWorld[2].x + cornersWorld[3].x) / 2.0, (cornersWorld[2].y + cornersWorld[3].y) / 2.0)
                            else -> BoardPoint((cornersWorld[3].x + cornersWorld[0].x) / 2.0, (cornersWorld[3].y + cornersWorld[0].y) / 2.0)
                        }
                    val sp = toScreen(sideWorld, view)
                    val horizontal = side == "n" || side == "s"
                    val isWidgetEdge = singleType == "widget"
                    HandleTarget(
                        centerScreenDp = sp,
                        density = density,
                        tag = if (isWidgetEdge) "board-handle-edge-$side" else "board-handle-side-$side",
                        description =
                            when {
                                isWidgetEdge -> "切换小组件规格手柄 $side"
                                singleType == "gallery" -> "切换图库比例手柄 $side"
                                else -> "调尺寸手柄 $side"
                            },
                        stageCoordsProvider = { latestStageCoordsProvider() },
                        onDragStart = {
                            onSingleHandleDragStart(singleId, if (isWidgetEdge) "edge-$side" else "side-$side")
                        },
                        onDragMove = { pt -> latestOnHandleDragMove(toWorld(pt, latestView)) },
                        onDragEnd = { latestOnHandleDragEnd() },
                        onDragCancel = { latestOnHandleDragCancel() },
                    ) {
                        Box(
                            Modifier.size(
                                    width = if (horizontal) 22.dp else 6.dp,
                                    height = if (horizontal) 6.dp else 22.dp,
                                )
                                .graphicsLayer { rotationZ = f.rotation.toFloat() }
                                .shadow(2.dp, RoundedCornerShape(999.dp))
                                .background(designColors.surface, RoundedCornerShape(999.dp))
                                .border(1.5.dp, palette.primary, RoundedCornerShape(999.dp))
                        )
                    }
                }

                // Rotate handle (every type except section)
                if (singleType != "section") {
                    val topMidScreen =
                        BoardPoint(
                            (cornersScreen[0].x + cornersScreen[1].x) / 2.0,
                            (cornersScreen[0].y + cornersScreen[1].y) / 2.0,
                        )
                    val a = rad(f.rotation)
                    val rotCenter =
                        BoardPoint(
                            topMidScreen.x + sin(a) * 30.0,
                            topMidScreen.y - cos(a) * 30.0,
                        )
                    HandleTarget(
                        centerScreenDp = rotCenter,
                        density = density,
                        tag = "board-handle-rotate",
                        description = "旋转手柄",
                        stageCoordsProvider = { latestStageCoordsProvider() },
                        onDragStart = { onSingleHandleDragStart(singleId, "rotate") },
                        onDragMove = { pt -> latestOnHandleDragMove(toWorld(pt, latestView)) },
                        onDragEnd = { latestOnHandleDragEnd() },
                        onDragCancel = { latestOnHandleDragCancel() },
                    ) {
                        Box(
                            Modifier.size(16.dp)
                                .shadow(2.dp, CircleShape)
                                .background(palette.primary, CircleShape)
                                .border(1.5.dp, designColors.surface, CircleShape),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                Icons.Outlined.Refresh,
                                contentDescription = null,
                                tint = designColors.surface,
                                modifier = Modifier.size(11.dp),
                            )
                        }
                    }
                }
            }

            if (gestureActive && dimLabel != null) {
                val bottomY = cornersScreen.maxOf { it.y } + 10.0
                val centerX = cornersScreen.sumOf { it.x } / 4.0
                Surface(
                    modifier =
                        Modifier.offset {
                                IntOffset(
                                    ((centerX - 48.0) * density).roundToInt(),
                                    (bottomY * density).roundToInt(),
                                )
                            }
                            .semantics { testTag = "board-dim-label" },
                    shape = RoundedCornerShape(999.dp),
                    color = palette.primary,
                    shadowElevation = 2.dp,
                ) {
                    Text(
                        text = dimLabel,
                        color = palette.onPrimary,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                    )
                }
            }
        }

        // Multi-selection group handles + count pill
        if (groupBox != null) {
            val tl = toScreen(BoardPoint(groupBox.x, groupBox.y), view)
            val br = toScreen(BoardPoint(groupBox.x + groupBox.w, groupBox.y + groupBox.h), view)
            val groupCorners =
                listOf(
                    BoardPoint(tl.x, tl.y),
                    BoardPoint(br.x, tl.y),
                    BoardPoint(br.x, br.y),
                    BoardPoint(tl.x, br.y),
                )

            Surface(
                modifier =
                    Modifier.offset {
                            IntOffset(
                                (tl.x * density).roundToInt(),
                                ((br.y + 8.0) * density).roundToInt(),
                            )
                        }
                        .semantics { testTag = "board-group-box" },
                shape = RoundedCornerShape(999.dp),
                color = palette.primary,
                shadowElevation = 2.dp,
            ) {
                Text(
                    text = groupAngleLabel ?: "已选 ${selectedItems.size} 项",
                    color = palette.onPrimary,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(horizontal = 9.dp, vertical = 3.dp),
                )
            }

            if (!groupLocked && handlesEnabled) {
                CORNER_HANDLES.forEachIndexed { idx, anchor ->
                    HandleTarget(
                        centerScreenDp = groupCorners[idx],
                        density = density,
                        tag = "board-group-handle-$anchor",
                        description = "整组缩放手柄 $anchor",
                        stageCoordsProvider = { latestStageCoordsProvider() },
                        onDragStart = { onGroupHandleDragStart(anchor) },
                        onDragMove = { pt -> latestOnHandleDragMove(toWorld(pt, latestView)) },
                        onDragEnd = { latestOnHandleDragEnd() },
                        onDragCancel = { latestOnHandleDragCancel() },
                    ) {
                        Box(
                            Modifier.size(13.dp)
                                .shadow(2.dp, CircleShape)
                                .background(designColors.surface, CircleShape)
                                .border(2.dp, palette.primary, CircleShape)
                        )
                    }
                }

                HandleTarget(
                    centerScreenDp = BoardPoint((tl.x + br.x) / 2.0, tl.y - 30.0),
                    density = density,
                    tag = "board-group-handle-rotate",
                    description = "整组旋转手柄",
                    stageCoordsProvider = { latestStageCoordsProvider() },
                    onDragStart = { onGroupHandleDragStart("rotate") },
                    onDragMove = { pt -> latestOnHandleDragMove(toWorld(pt, latestView)) },
                    onDragEnd = { latestOnHandleDragEnd() },
                    onDragCancel = { latestOnHandleDragCancel() },
                ) {
                    Box(
                        Modifier.size(16.dp)
                            .shadow(2.dp, CircleShape)
                            .background(palette.primary, CircleShape)
                            .border(1.5.dp, designColors.surface, CircleShape),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            Icons.Outlined.Refresh,
                            contentDescription = null,
                            tint = designColors.surface,
                            modifier = Modifier.size(11.dp),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun HandleTarget(
    centerScreenDp: BoardPoint,
    density: Float,
    tag: String,
    description: String,
    stageCoordsProvider: () -> LayoutCoordinates?,
    onDragStart: () -> Unit,
    onDragMove: (BoardPoint) -> Unit,
    onDragEnd: () -> Unit,
    onDragCancel: () -> Unit,
    visual: @Composable () -> Unit,
) {
    var handleCoords by remember { mutableStateOf<LayoutCoordinates?>(null) }
    val latestStageProvider by rememberUpdatedState(stageCoordsProvider)
    val latestStart by rememberUpdatedState(onDragStart)
    val latestMove by rememberUpdatedState(onDragMove)
    val latestEnd by rememberUpdatedState(onDragEnd)
    val latestCancel by rememberUpdatedState(onDragCancel)

    Box(
        modifier =
            Modifier.offset {
                    IntOffset(
                        ((centerScreenDp.x - 22.0) * density).roundToInt(),
                        ((centerScreenDp.y - 22.0) * density).roundToInt(),
                    )
                }
                .size(44.dp)
                .onPlaced { handleCoords = it }
                .pointerInput(tag, density) {
                    detectDragGestures(
                        onDragStart = { offset ->
                            latestStart()
                            val sc = latestStageProvider()
                            val hc = handleCoords
                            if (sc != null && sc.isAttached && hc != null && hc.isAttached) {
                                val pos = sc.localPositionOf(hc, offset)
                                latestMove(BoardPoint(pos.x / density.toDouble(), pos.y / density.toDouble()))
                            }
                        },
                        onDrag = { change, _ ->
                            change.consume()
                            val sc = latestStageProvider()
                            val hc = handleCoords
                            if (sc != null && sc.isAttached && hc != null && hc.isAttached) {
                                val pos = sc.localPositionOf(hc, change.position)
                                latestMove(BoardPoint(pos.x / density.toDouble(), pos.y / density.toDouble()))
                            }
                        },
                        onDragEnd = { latestEnd() },
                        onDragCancel = { latestCancel() },
                    )
                }
                .semantics {
                    testTag = tag
                    contentDescription = description
                },
        contentAlignment = Alignment.Center,
    ) {
        visual()
    }
}
