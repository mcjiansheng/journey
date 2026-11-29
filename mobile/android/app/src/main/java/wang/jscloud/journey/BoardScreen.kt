package wang.jscloud.journey

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.StickyNote2
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.FitScreen
import androidx.compose.material.icons.outlined.Remove
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.delay

@Composable
fun BoardScreen(store: JourneyStore) {
    val tripId = store.tripId ?: return
    val boards = store.boards()
    val activeBoard = boards.firstOrNull()
    val boardId = activeBoard?.s("id")?.ifBlank { null } ?: DEFAULT_BOARD_ID
    val boardPayload = activeBoard?.o("payload")
    val boardTitle = boardPayload?.s("title")?.ifBlank { null } ?: DEFAULT_BOARD_TITLE
    val boardBackground =
        boardPayload?.s("background")?.takeIf { it in BOARD_BACKGROUNDS } ?: DEFAULT_BOARD_BACKGROUND

    val palette = LocalJourneyPalette.current
    val designColors = boardDesignColors(store, palette.dark)
    val density = LocalDensity.current.density

    val savedView = remember(tripId, boardId) { store.boardViewport(boardId) }
    var view by remember(tripId, boardId) { mutableStateOf(savedView ?: BoardViewport()) }
    var initializedView by remember(tripId, boardId) { mutableStateOf(savedView != null) }
    var stageSize by remember { mutableStateOf(BoardSize(0.0, 0.0)) }
    var manualPlayGifs by remember(tripId, boardId) { mutableStateOf<Set<String>>(emptySet()) }

    val latestView by rememberUpdatedState(view)
    val latestTripId by rememberUpdatedState(tripId)
    val latestBoardId by rememberUpdatedState(boardId)

    LaunchedEffect(tripId, store.snapshot != null, boards.isEmpty()) {
        if (store.snapshot != null && boards.isEmpty()) {
            store.ensureDefaultBoard()
        }
    }

    LaunchedEffect(tripId, boardId) {
        store.launch { store.openBoard(boardId) }
    }

    DisposableEffect(tripId, boardId) {
        onDispose {
            store.saveBoardViewport(latestBoardId, latestView, targetTripId = latestTripId)
            store.boardSync.resetActiveBoard()
        }
    }

    val allActiveItems = store.boardSync.activeItems
    val loading = store.boardSync.loading

    LaunchedEffect(loading, allActiveItems, stageSize, boardId) {
        if (!initializedView && !loading && stageSize.w > 0.0 && stageSize.h > 0.0) {
            initializedView = true
            if (allActiveItems.isNotEmpty()) {
                view = center(allActiveItems, stageSize, maxK = DEFAULT_ZOOM)
            }
        }
    }

    LaunchedEffect(view, boardId, initializedView) {
        if (!initializedView) return@LaunchedEffect
        delay(500)
        store.saveBoardViewport(boardId, view)
    }

    val sortedRenderItems = remember(store.boardSync.items) { renderableBoardItems(store.boardSync.items) }
    val visibleItems =
        remember(sortedRenderItems, view, stageSize) {
            filterVisibleItems(sortedRenderItems, view, stageSize)
        }
    val playingGifIds =
        remember(visibleItems, view, stageSize, palette.reducedMotion, manualPlayGifs) {
            selectPlayingGifIds(
                visibleItems = visibleItems,
                view = view,
                stage = stageSize,
                reducedMotion = palette.reducedMotion,
                manualPlayIds = manualPlayGifs,
            )
        }

    fun zoomCenter(): Pair<Double, Double> =
        if (stageSize.w > 0.0 && stageSize.h > 0.0) (stageSize.w / 2.0) to (stageSize.h / 2.0)
        else 200.0 to 200.0

    fun zoomBy(factor: Double) {
        initializedView = true
        val (cx, cy) = zoomCenter()
        view = zoomAround(view, factor, cx, cy)
    }

    fun fitContent() {
        if (stageSize.w <= 0.0 || stageSize.h <= 0.0) return
        initializedView = true
        view = center(allActiveItems, stageSize, maxK = DEFAULT_ZOOM)
    }

    fun zoomTo100() {
        initializedView = true
        val (cx, cy) = zoomCenter()
        view = zoomTo(view, 1.0, cx, cy)
    }

    fun toggleZoom() {
        if (abs(view.k - DEFAULT_ZOOM) < 0.01) fitContent()
        else {
            initializedView = true
            val (cx, cy) = zoomCenter()
            view = zoomTo(view, DEFAULT_ZOOM, cx, cy)
        }
    }

    Box(
        modifier =
            Modifier.fillMaxSize()
                .clipToBounds()
                .onSizeChanged { sz ->
                    stageSize = BoardSize((sz.width / density).toDouble(), (sz.height / density).toDouble())
                }
                .pointerInput(boardId, density) {
                    detectTransformGestures { centroid, pan, zoom, _ ->
                        initializedView = true
                        view =
                            applyTransformGesture(
                                view = view,
                                centroid = BoardPoint(centroid.x / density.toDouble(), centroid.y / density.toDouble()),
                                pan = BoardPoint(pan.x / density.toDouble(), pan.y / density.toDouble()),
                                zoomFactor = zoom.toDouble(),
                            )
                    }
                }
                .semantics { testTag = "board-stage" }
    ) {
        BoardCanvasBackground(
            background = boardBackground,
            view = view,
            palette = palette,
            modifier = Modifier.fillMaxSize(),
        )

        Box(
            modifier =
                Modifier.fillMaxSize()
                    .graphicsLayer {
                        transformOrigin = TransformOrigin(0f, 0f)
                        translationX = (view.x * density).toFloat()
                        translationY = (view.y * density).toFloat()
                        scaleX = view.k.toFloat()
                        scaleY = view.k.toFloat()
                    }
        ) {
            Layout(
                content = {
                    visibleItems.forEachIndexed { index, item ->
                        val itemId = item.s("id")
                        key(itemId) {
                            Box(modifier = Modifier.zIndex(index.toFloat())) {
                                BoardItemView(
                                    item = item,
                                    store = store,
                                    tripId = tripId,
                                    zoom = view.k.toFloat(),
                                    designColors = designColors,
                                    playingGifIds = playingGifIds,
                                    reducedMotion = palette.reducedMotion,
                                    onManualPlayGif = { id -> manualPlayGifs = manualPlayGifs + id },
                                    onOneShotGifComplete = { id -> manualPlayGifs = manualPlayGifs - id },
                                )
                            }
                        }
                    }
                },
            ) { measurables, _ ->
                val unconstrained = Constraints()
                val placeables = measurables.map { it.measure(unconstrained) }
                layout(1, 1) {
                    placeables.forEachIndexed { index, placeable ->
                        val f = itemFrameRect(visibleItems[index])
                        placeable.place(
                            x = (f.x * density).roundToInt(),
                            y = (f.y * density).roundToInt(),
                            zIndex = index.toFloat(),
                        )
                    }
                }
            }
        }

        if (loading && allActiveItems.isEmpty()) {
            CircularProgressIndicator(
                modifier = Modifier.align(Alignment.Center),
                color = palette.primary,
            )
        } else if (!loading && sortedRenderItems.isEmpty()) {
            Surface(
                modifier = Modifier.align(Alignment.Center).padding(24.dp),
                shape = RoundedCornerShape(16.dp),
                color = palette.elevated.copy(alpha = 0.9f),
                border = BorderStroke(1.dp, palette.border),
            ) {
                Text(
                    text = "白板还没有内容",
                    color = palette.muted,
                    fontSize = 14.sp,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                )
            }
        }

        // Top-left board title chip
        Surface(
            modifier =
                Modifier.align(Alignment.TopStart)
                    .padding(start = 14.dp, top = 10.dp)
                    .semantics { testTag = "board-title-chip" },
            shape = RoundedCornerShape(999.dp),
            color = palette.elevated.copy(alpha = if (palette.reducedTransparency) 1f else 0.92f),
            border = BorderStroke(1.dp, palette.border),
            shadowElevation = if (palette.reducedTransparency) 0.dp else 3.dp,
        ) {
            Row(
                modifier = Modifier.height(40.dp).padding(horizontal = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(
                    Icons.AutoMirrored.Outlined.StickyNote2,
                    contentDescription = null,
                    tint = palette.primary,
                    modifier = Modifier.size(18.dp),
                )
                Text(
                    text = boardTitle,
                    color = palette.text,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }

        // Bottom-center zoom control pill
        Surface(
            modifier =
                Modifier.align(Alignment.BottomCenter)
                    .padding(bottom = 12.dp, start = 12.dp, end = 12.dp)
                    .semantics { testTag = "board-zoom-bar" },
            shape = RoundedCornerShape(999.dp),
            color = palette.elevated.copy(alpha = if (palette.reducedTransparency) 1f else 0.94f),
            border = BorderStroke(1.dp, palette.border),
            shadowElevation = if (palette.reducedTransparency) 0.dp else 4.dp,
        ) {
            Row(
                modifier = Modifier.height(44.dp).padding(horizontal = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                IconButton(
                    onClick = { zoomBy(1.0 / BOARD_ZOOM_STEP) },
                    modifier = Modifier.size(38.dp).semantics { testTag = "board-zoom-out" },
                ) {
                    Icon(Icons.Outlined.Remove, contentDescription = "缩小", tint = palette.text)
                }

                Box(
                    modifier =
                        Modifier.height(34.dp)
                            .clickable(onClick = ::toggleZoom)
                            .padding(horizontal = 8.dp)
                            .semantics {
                                testTag = "board-zoom-value"
                                contentDescription = "当前缩放 ${(view.k * 100).roundToInt()}%"
                            },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = "${(view.k * 100).roundToInt()}%",
                        color = palette.text,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                    )
                }

                IconButton(
                    onClick = { zoomBy(BOARD_ZOOM_STEP) },
                    modifier = Modifier.size(38.dp).semantics { testTag = "board-zoom-in" },
                ) {
                    Icon(Icons.Outlined.Add, contentDescription = "放大", tint = palette.text)
                }

                VerticalDivider(
                    modifier = Modifier.height(20.dp).padding(horizontal = 2.dp),
                    color = palette.border,
                )

                TextButton(
                    onClick = ::zoomTo100,
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                    modifier = Modifier.height(34.dp).semantics { testTag = "board-zoom-100" },
                ) {
                    Text("100%", fontSize = 12.sp, fontWeight = FontWeight.Medium, maxLines = 1)
                }

                IconButton(
                    onClick = ::fitContent,
                    modifier = Modifier.size(38.dp).semantics { testTag = "board-zoom-fit" },
                ) {
                    Icon(Icons.Outlined.FitScreen, contentDescription = "适应全板", tint = palette.text)
                }
            }
        }
    }
}

@Composable
private fun BoardCanvasBackground(
    background: String,
    view: BoardViewport,
    palette: JourneyPalette,
    modifier: Modifier = Modifier,
) {
    if (background == "plain") return
    Canvas(modifier = modifier) {
        val sparse = view.k < 0.4
        val stepDp = (if (sparse) 48.0 else 24.0) * view.k
        val stepPx = (stepDp * density).toFloat().coerceAtLeast(8f)
        val rawX = (view.x * density).toFloat()
        val rawY = (view.y * density).toFloat()
        val startX = ((rawX % stepPx) + stepPx) % stepPx
        val startY = ((rawY % stepPx) + stepPx) % stepPx

        if (background == "grid") {
            val lineColor = palette.text.copy(alpha = if (sparse) 0.06f else 0.10f)
            val stroke = 1.dp.toPx()
            var x = startX
            while (x <= size.width) {
                drawLine(lineColor, Offset(x, 0f), Offset(x, size.height), strokeWidth = stroke)
                x += stepPx
            }
            var y = startY
            while (y <= size.height) {
                drawLine(lineColor, Offset(0f, y), Offset(size.width, y), strokeWidth = stroke)
                y += stepPx
            }
        } else {
            val dotColor = palette.text.copy(alpha = if (sparse) 0.10f else 0.18f)
            val radius = (if (sparse) 1.0f else 1.2f) * density
            var x = startX
            while (x <= size.width + radius) {
                var y = startY
                while (y <= size.height + radius) {
                    drawCircle(dotColor, radius = radius, center = Offset(x, y))
                    y += stepPx
                }
                x += stepPx
            }
        }
    }
}
