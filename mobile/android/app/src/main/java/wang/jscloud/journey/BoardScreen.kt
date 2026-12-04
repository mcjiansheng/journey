package wang.jscloud.journey

import android.os.SystemClock
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.StickyNote2
import androidx.compose.material.icons.outlined.MoreHoriz
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.roundToInt
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONObject

fun boardWorldDensity(density: Float): Density = Density(density = density, fontScale = 1f)

private data class BoardToastBanner(
    val id: Long,
    val message: String,
    val undoIds: List<String> = emptyList(),
)

private sealed class HandleGesture {
    data class SingleResize(
        val item: JSONObject,
        val anchor: String,
        val frame0: BoardFrame,
        val bbox0: BoardSize,
    ) : HandleGesture()

    data class SingleSide(
        val item: JSONObject,
        val side: String,
        val frame0: BoardFrame,
    ) : HandleGesture()

    data class SingleRotate(
        val item: JSONObject,
        val frame0: BoardFrame,
        val center: BoardPoint,
        val baseAngle: Double,
        var startAngle: Double? = null,
    ) : HandleGesture()

    data class GroupResize(
        val itemsById: Map<String, JSONObject>,
        val frames0: Map<String, BoardFrame>,
        val box0: BoardRect,
        val anchor: String,
    ) : HandleGesture()

    data class GroupRotate(
        val frames0: Map<String, BoardFrame>,
        val center: BoardPoint,
        var startAngle: Double? = null,
    ) : HandleGesture()
}

@Composable
fun BoardScreen(store: JourneyStore) {
    val tripId = store.tripId ?: return
    val boards = store.boards()
    val activeBoard = boards.firstOrNull()
    val boardId = activeBoard?.s("id")?.ifBlank { null } ?: DEFAULT_BOARD_ID
    val boardPayload = activeBoard?.o("payload")
    val boardTitle = boardPayload?.s("title")?.ifBlank { null } ?: DEFAULT_BOARD_TITLE

    val context = LocalContext.current
    val palette = LocalJourneyPalette.current
    val designColors = boardDesignColors(store, palette.dark)
    val density = LocalDensity.current.density
    val scope = rememberCoroutineScope()

    val savedView = remember(tripId, boardId) { store.boardViewport(boardId) }
    var view by remember(tripId, boardId) { mutableStateOf(savedView ?: BoardViewport()) }
    var initializedView by remember(tripId, boardId) { mutableStateOf(savedView != null) }
    var stageSize by remember { mutableStateOf(BoardSize(0.0, 0.0)) }
    var stageCoords by remember { mutableStateOf<LayoutCoordinates?>(null) }
    var manualPlayGifs by remember(tripId, boardId) { mutableStateOf<Set<String>>(emptySet()) }

    // B3 editing & interaction state
    var tool by remember(tripId, boardId) { mutableStateOf(BoardTool.SELECT) }
    var selectedIds by remember(tripId, boardId) { mutableStateOf<Set<String>>(emptySet()) }
    var actionsOpen by remember(tripId, boardId) { mutableStateOf(false) }
    var actionsPop by remember(tripId, boardId) { mutableStateOf<String?>(null) }
    var editingId by remember(tripId, boardId) { mutableStateOf<String?>(null) }
    var contextMenu by remember(tripId, boardId) { mutableStateOf<BoardContextMenuState?>(null) }
    var panelOpen by remember(tripId, boardId) { mutableStateOf(false) }
    var deletionsOpen by remember(tripId, boardId) { mutableStateOf(false) }
    var moreMenuOpen by remember(tripId, boardId) { mutableStateOf(false) }
    var snapOn by remember(context) { mutableStateOf(BoardLocalPrefs.isSnapEnabled(context)) }
    var recentEmoji by remember(context) { mutableStateOf(BoardLocalPrefs.loadRecentEmoji(context)) }

    var liveFrames by remember(tripId, boardId) { mutableStateOf<Map<String, BoardFrame>>(emptyMap()) }
    var liveGuides by remember(tripId, boardId) { mutableStateOf<List<SnapGuide>>(emptyList()) }
    var liveAngleLabel by remember(tripId, boardId) { mutableStateOf<String?>(null) }
    var liveGroupAngleLabel by remember(tripId, boardId) { mutableStateOf<String?>(null) }
    var gestureActive by remember(tripId, boardId) { mutableStateOf(false) }
    var handleGesture by remember(tripId, boardId) { mutableStateOf<HandleGesture?>(null) }
    var marqueeRect by remember(tripId, boardId) { mutableStateOf<BoardRect?>(null) }
    var measuredTextSizes by remember(tripId, boardId) { mutableStateOf<Map<String, BoardSize>>(emptyMap()) }
    var toast by remember(tripId, boardId) { mutableStateOf<BoardToastBanner?>(null) }
    var toastSeq by remember { mutableLongStateOf(0L) }

    var lastTapItemId by remember(tripId, boardId) { mutableStateOf<String?>(null) }
    var lastTapAtMs by remember(tripId, boardId) { mutableLongStateOf(0L) }
    var menuJob by remember(tripId, boardId) { mutableStateOf<Job?>(null) }

    val history = remember(tripId, boardId) { BoardHistoryStack() }
    var historyVersion by remember(tripId, boardId) { mutableIntStateOf(0) }

    val latestView by rememberUpdatedState(view)
    val latestInitializedView by rememberUpdatedState(initializedView)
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
            menuJob?.cancel()
            history.clear()
            historyVersion += 1
            if (latestInitializedView) {
                store.saveBoardViewport(latestBoardId, latestView, targetTripId = latestTripId)
            }
            store.boardSync.resetActiveBoard()
        }
    }

    LaunchedEffect(toast?.id) {
        val id = toast?.id ?: return@LaunchedEffect
        delay(5000)
        if (toast?.id == id) toast = null
    }

    val allActiveItems = store.boardSync.activeItems
    val loading = store.boardSync.loading
    val itemsById = remember(store.boardSync.items) { store.boardSync.items.associateBy { it.s("id") } }

    // Prune stale selection IDs if items were deleted remotely
    LaunchedEffect(allActiveItems) {
        val activeIds = allActiveItems.mapTo(HashSet()) { it.s("id") }
        val filtered = selectedIds.filterTo(LinkedHashSet()) { it in activeIds }
        if (filtered.size != selectedIds.size) {
            selectedIds = filtered
            if (filtered.isEmpty()) {
                actionsOpen = false
                actionsPop = null
            }
        }
        if (editingId != null && editingId !in activeIds) {
            editingId = null
        }
    }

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

    fun showToast(message: String, undoIds: List<String> = emptyList()) {
        toastSeq += 1L
        toast = BoardToastBanner(id = toastSeq, message = message, undoIds = undoIds)
    }

    fun applyPatches(changes: List<Pair<String, JSONObject>>, record: Boolean = true) {
        if (changes.isEmpty()) return
        val historyEntries = mutableListOf<BoardPatchHistoryChange>()
        for ((id, patch) in changes) {
            val target = itemsById[id]
            if (record && target != null) {
                historyEntries.add(recordPatchBefore(target, patch))
            }
        }
        if (record && historyEntries.isNotEmpty()) {
            history.push(BoardHistoryEntry.Patch(historyEntries))
            historyVersion += 1
        }
        store.launch {
            for ((id, patch) in changes) {
                runCatching { store.boardSync.patchBoardItem(id, patch) }
            }
        }
    }

    fun deleteItems(ids: Collection<String>, showDeleteToast: Boolean = true, record: Boolean = true) {
        val list =
            ids.distinct().filter { id ->
                val it = itemsById[id]
                it != null && it.s("state") != "deleted"
            }
        if (list.isEmpty()) return
        if (record) {
            history.push(BoardHistoryEntry.Delete(list))
            historyVersion += 1
        }
        selectedIds = emptySet()
        actionsOpen = false
        actionsPop = null
        if (editingId in list) editingId = null
        store.launch {
            for (id in list) {
                runCatching { store.boardSync.deleteBoardItem(id) }
            }
        }
        if (showDeleteToast) {
            val msg = if (list.size > 1) "已删除 ${list.size} 个对象" else "已删除"
            showToast(msg, undoIds = list)
        }
    }

    fun restoreItems(ids: Collection<String>) {
        val list = ids.distinct()
        if (list.isEmpty()) return
        store.launch {
            for (id in list) {
                runCatching { store.boardSync.restoreBoardItem(id) }
            }
        }
    }

    fun runHistory(entry: BoardHistoryEntry, undoDirection: Boolean) {
        when (entry) {
            is BoardHistoryEntry.Patch -> {
                store.launch {
                    for (c in entry.changes) {
                        val patch = if (undoDirection) c.before else c.after
                        runCatching {
                            store.boardSync.patchBoardItem(c.id, patch, replaceStyle = undoDirection)
                        }
                    }
                }
            }
            is BoardHistoryEntry.Add -> {
                val remove = undoDirection
                store.launch {
                    for (id in entry.ids) {
                        runCatching {
                            if (remove) store.boardSync.deleteBoardItem(id)
                            else store.boardSync.restoreBoardItem(id)
                        }
                    }
                }
            }
            is BoardHistoryEntry.Delete -> {
                val remove = !undoDirection
                store.launch {
                    for (id in entry.ids) {
                        runCatching {
                            if (remove) store.boardSync.deleteBoardItem(id)
                            else store.boardSync.restoreBoardItem(id)
                        }
                    }
                }
            }
        }
    }

    fun performUndo() {
        val entry = history.undo() ?: return
        historyVersion += 1
        menuJob?.cancel()
        selectedIds = emptySet()
        actionsOpen = false
        actionsPop = null
        editingId = null
        runHistory(entry, undoDirection = true)
    }

    fun performRedo() {
        val entry = history.redo() ?: return
        historyVersion += 1
        menuJob?.cancel()
        selectedIds = emptySet()
        actionsOpen = false
        actionsPop = null
        editingId = null
        runHistory(entry, undoDirection = false)
    }

    fun openEditor(item: JSONObject) {
        if (itemLocked(item)) return
        val content = itemContentObj(item)
        val type = content.s("type")
        if (type in setOf("note", "text", "todo", "section")) {
            menuJob?.cancel()
            actionsOpen = false
            actionsPop = null
            selectedIds = setOf(item.s("id"))
            editingId = item.s("id")
        }
    }

    fun createFromSpec(spec: BoardCreateSpec, at: BoardPoint? = null) {
        if (spec is BoardCreateSpec.Emoji) {
            recentEmoji = recordRecentEmoji(recentEmoji, spec.char)
            BoardLocalPrefs.saveRecentEmoji(context, recentEmoji)
        }
        val data = buildCreateItemData(spec, at, stageSize, BoardInsets(), view, allActiveItems)
        val template = specTemplate(spec)
        tool = BoardTool.SELECT
        panelOpen = false
        actionsOpen = false
        actionsPop = null
        store.launch {
            val created = store.boardSync.addBoardItem(data)
            val newId = created.s("id")
            history.push(BoardHistoryEntry.Add(listOf(newId)))
            historyVersion += 1
            selectedIds = setOf(newId)
            if (template.autoEdit) {
                editingId = newId
            }
        }
    }

    fun createTextAt(worldPt: BoardPoint) {
        val frame = textSpawnFrame(worldPt, view.k)
        val data =
            obj(
                "content" to obj("type" to "text", "text" to ""),
                "style" to obj("size" to "body", "autoWidth" to true),
                "frame" to frame.toJson(),
                "z" to topZ(allActiveItems),
            )
        tool = BoardTool.SELECT
        panelOpen = false
        actionsOpen = false
        actionsPop = null
        store.launch {
            val created = store.boardSync.addBoardItem(data)
            val newId = created.s("id")
            history.push(BoardHistoryEntry.Add(listOf(newId)))
            historyVersion += 1
            selectedIds = setOf(newId)
            editingId = newId
        }
    }

    fun duplicateItems(list: List<JSONObject>) {
        if (list.isEmpty()) return
        val specs = duplicateSpecs(list, allActiveItems)
        actionsOpen = false
        actionsPop = null
        store.launch {
            val newIds = mutableListOf<String>()
            for (spec in specs) {
                val created = store.boardSync.addBoardItem(spec)
                newIds.add(created.s("id"))
            }
            if (newIds.isNotEmpty()) {
                history.push(BoardHistoryEntry.Add(newIds))
                historyVersion += 1
                selectedIds = newIds.toSet()
            }
        }
    }

    fun wrapInSection(list: List<JSONObject>) {
        val spec = wrapInSectionSpec(list, allActiveItems) ?: return
        actionsOpen = false
        actionsPop = null
        store.launch {
            val created = store.boardSync.addBoardItem(spec)
            val newId = created.s("id")
            history.push(BoardHistoryEntry.Add(listOf(newId)))
            historyVersion += 1
            selectedIds = setOf(newId)
            editingId = newId
        }
    }

    fun selectAllItems() {
        val ids = allActiveItems.filter { boardItemRenderKind(it) != BoardItemRenderKind.SKIP }.mapTo(LinkedHashSet()) { it.s("id") }
        selectedIds = ids
        actionsOpen = false
        actionsPop = null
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

    fun toggleSnap() {
        val next = !snapOn
        snapOn = next
        BoardLocalPrefs.setSnapEnabled(context, next)
    }

    val sortedRenderItems = remember(store.boardSync.items) { renderableBoardItems(store.boardSync.items) }
    val displayItems =
        remember(sortedRenderItems, liveFrames, handleGesture) {
            if (liveFrames.isEmpty()) {
                sortedRenderItems
            } else {
                val sideResizingTextId =
                    (handleGesture as? HandleGesture.SingleSide)?.let { g ->
                        if (itemContentObj(g.item).s("type") == "text") g.item.s("id") else null
                    }
                sortedRenderItems.map { it ->
                    val lf = liveFrames[it.s("id")] ?: return@map it
                    val oldFrame = itemBoardFrame(it)
                    val content = itemContentObj(it)
                    val isResizedStroke =
                        content.s("type") == "stroke" &&
                            itemFrameObj(it) != null &&
                            (lf.w != oldFrame.w || lf.h != oldFrame.h)
                    it.copyJson().apply {
                        put("frame", lf.toJson())
                        if (it.s("id") == sideResizingTextId) {
                            put("style", itemStyleObj(it).copyJson().apply { put("autoWidth", false) })
                        }
                        if (isResizedStroke) {
                            val pts = content.optJSONArray("points")
                            if (pts != null) {
                                put("content", content.copyJson().apply {
                                    put("points", scaleStrokePointsArray(pts, oldFrame, lf))
                                })
                            }
                        }
                    }
                }
            }
        }
    val visibleItems =
        remember(displayItems, view, stageSize) {
            filterVisibleItems(displayItems, view, stageSize)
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

    val selectedItems = remember(displayItems, selectedIds) { displayItems.filter { it.s("id") in selectedIds } }
    val unlockedSelected = remember(selectedItems) { selectedItems.filter { !itemLocked(it) } }
    val sectionHints =
        remember(selectedItems, allActiveItems, liveFrames) {
            computeSectionHints(selectedItems, allActiveItems, liveFrames)
        }
    val selectedFrames =
        remember(selectedItems, liveFrames, measuredTextSizes) {
            selectedItems.map { resolvedFrameForDisplay(it, liveFrames, measuredTextSizes) }
        }
    val selectionBounds = remember(selectedFrames) { groupBounds(selectedFrames) }

    val dimLabel =
        remember(selectedItems, liveFrames, liveAngleLabel, gestureActive) {
            if (!gestureActive || selectedItems.size != 1) null
            else {
                val one = selectedItems.first()
                val lf = liveFrames[one.s("id")] ?: itemBoardFrameWithRotation(one)
                transformDimLabel(one, lf, liveAngleLabel)
            }
        }

    // Persist wrapped height for fixed-width text after layout settles (Board.jsx:314-328)
    LaunchedEffect(measuredTextSizes, gestureActive, editingId, allActiveItems, stageSize) {
        if (gestureActive || editingId != null || stageSize.w <= 0.0) return@LaunchedEffect
        val changes = mutableListOf<Pair<String, JSONObject>>()
        for (it in allActiveItems) {
            val id = it.s("id")
            if (itemContentObj(it).s("type") != "text") continue
            if (itemStyleObj(it).opt("autoWidth") != false) continue
            val m = measuredTextSizes[id] ?: continue
            val f = itemBoardFrame(it)
            if (abs(f.h - m.h) > 1.0) {
                changes.add(id to obj("frame" to f.copy(h = m.h).toJson()))
            }
        }
        if (changes.isNotEmpty()) {
            applyPatches(changes, record = false)
        }
    }

    // Updated states for pointer gestures
    val latestActiveItems by rememberUpdatedState(allActiveItems)
    val latestItemsById by rememberUpdatedState(itemsById)
    val latestVisibleItems by rememberUpdatedState(visibleItems)
    val latestSelectedIds by rememberUpdatedState(selectedIds)
    val latestSnapOn by rememberUpdatedState(snapOn)
    val latestMeasuredTextSizes by rememberUpdatedState(measuredTextSizes)
    val latestStageSize by rememberUpdatedState(stageSize)
    val latestTool by rememberUpdatedState(tool)
    val latestApplyPatches by rememberUpdatedState(::applyPatches)
    val latestOpenEditor by rememberUpdatedState(::openEditor)
    val latestCreateTextAt by rememberUpdatedState(::createTextAt)

    fun startSingleHandleGesture(itemId: String, anchor: String) {
        val it = itemsById[itemId] ?: return
        if (itemLocked(it)) return
        menuJob?.cancel()
        gestureActive = true
        val f0 = resolvedFrameForDisplay(it, emptyMap(), latestMeasuredTextSizes)
        handleGesture =
            when {
                anchor == "rotate" ->
                    HandleGesture.SingleRotate(
                        item = it,
                        frame0 = f0,
                        center = frameCenter(f0),
                        baseAngle = f0.rotation,
                    )
                anchor.startsWith("side-") ->
                    HandleGesture.SingleSide(
                        item = it,
                        side = anchor.removePrefix("side-"),
                        frame0 = f0,
                    )
                else ->
                    HandleGesture.SingleResize(
                        item = it,
                        anchor = anchor,
                        frame0 = f0,
                        bbox0 = BoardSize(f0.w, f0.h),
                    )
            }
    }

    fun startGroupHandleGesture(anchor: String) {
        val list = unlockedSelected
        if (list.isEmpty()) return
        menuJob?.cancel()
        gestureActive = true
        val frames0 = list.associate { it.s("id") to resolvedFrameForDisplay(it, emptyMap(), latestMeasuredTextSizes) }
        val box0 = groupBounds(frames0.values.toList()) ?: return
        handleGesture =
            if (anchor == "rotate") {
                HandleGesture.GroupRotate(
                    frames0 = frames0,
                    center = BoardPoint(box0.x + box0.w / 2.0, box0.y + box0.h / 2.0),
                )
            } else {
                HandleGesture.GroupResize(
                    itemsById = list.associateBy { it.s("id") },
                    frames0 = frames0,
                    box0 = box0,
                    anchor = anchor,
                )
            }
    }

    fun updateHandleGesture(worldPt: BoardPoint) {
        when (val g = handleGesture) {
            is HandleGesture.SingleResize -> {
                val cur = toLocal(worldPt, g.frame0)
                val f0 = g.frame0
                val bbox0 = g.bbox0
                var sx = 1.0
                var sy = 1.0
                val bw = if (bbox0.w != 0.0) bbox0.w else 1.0
                val bh = if (bbox0.h != 0.0) bbox0.h else 1.0
                if ('e' in g.anchor) sx = max(0.1, (cur.x - f0.x) / bw)
                if ('w' in g.anchor) sx = max(0.1, (f0.x + bbox0.w - cur.x) / bw)
                if ('s' in g.anchor) sy = max(0.1, (cur.y - f0.y) / bh)
                if ('n' in g.anchor) sy = max(0.1, (f0.y + bbox0.h - cur.y) / bh)
                val next = keepAnchor(f0, scaled(g.item, f0, bbox0, sx, sy, g.anchor), g.anchor)
                liveFrames = mapOf(g.item.s("id") to next)
                liveAngleLabel = null
            }
            is HandleGesture.SingleSide -> {
                val cur = toLocal(worldPt, g.frame0)
                val next = sideFrame(g.frame0, itemContentObj(g.item).s("type"), g.side, cur)
                liveFrames = mapOf(g.item.s("id") to next)
                liveAngleLabel = null
            }
            is HandleGesture.SingleRotate -> {
                val curAngle = handleAngle(g.center, worldPt)
                val startA = g.startAngle ?: curAngle.also { g.startAngle = it }
                val angle = snapAngle(g.baseAngle + curAngle - startA, step = false)
                liveFrames = mapOf(g.item.s("id") to g.frame0.copy(rotation = angle))
                liveAngleLabel = "${boardJsRound(angle).toInt()}°"
            }
            is HandleGesture.GroupResize -> {
                liveFrames = groupResizeFrames(g.itemsById, g.frames0, g.box0, g.anchor, worldPt)
                liveGroupAngleLabel = null
            }
            is HandleGesture.GroupRotate -> {
                val curAngle = handleAngle(g.center, worldPt)
                val startA = g.startAngle ?: curAngle.also { g.startAngle = it }
                val delta = snapAngle(curAngle - startA, step = false)
                liveFrames = rotateFrames(g.frames0, g.center, delta)
                liveGroupAngleLabel = "${boardJsRound(delta).toInt()}°"
            }
            null -> Unit
        }
    }

    fun endHandleGesture() {
        val g = handleGesture
        handleGesture = null
        val pending = liveFrames
        if (g != null && pending.isNotEmpty()) {
            val changes =
                pending.entries.mapNotNull { (id, newFrame) ->
                    val it = itemsById[id] ?: return@mapNotNull null
                    val isTextSide = g is HandleGesture.SingleSide && itemContentObj(it).s("type") == "text"
                    val measuredH = latestMeasuredTextSizes[id]?.h
                    id to buildTransformPatch(it, newFrame, isTextSideResize = isTextSide, measuredTextH = measuredH)
                }
            applyPatches(changes)
        }
        liveFrames = emptyMap()
        liveAngleLabel = null
        liveGroupAngleLabel = null
        gestureActive = false
    }

    fun cancelHandleGesture() {
        handleGesture = null
        liveFrames = emptyMap()
        liveAngleLabel = null
        liveGroupAngleLabel = null
        gestureActive = false
    }

    fun buildA11yActions(item: JSONObject): List<CustomAccessibilityAction> {
        val id = item.s("id")
        val type = itemContentObj(item).s("type")
        val locked = itemLocked(item)
        fun cur() = latestItemsById[id] ?: item
        val actions = mutableListOf<CustomAccessibilityAction>()
        if (!locked) {
            if (type in setOf("note", "text", "todo", "section")) {
                actions.add(CustomAccessibilityAction("编辑") { openEditor(cur()); true })
            }
            actions.add(CustomAccessibilityAction("向上移动") { applyPatches(nudgeChanges(listOf(cur()), 0.0, -10.0)); true })
            actions.add(CustomAccessibilityAction("向下移动") { applyPatches(nudgeChanges(listOf(cur()), 0.0, 10.0)); true })
            actions.add(CustomAccessibilityAction("向左移动") { applyPatches(nudgeChanges(listOf(cur()), -10.0, 0.0)); true })
            actions.add(CustomAccessibilityAction("向右移动") { applyPatches(nudgeChanges(listOf(cur()), 10.0, 0.0)); true })
            actions.add(CustomAccessibilityAction("放大") { applyPatches(listOf(id to a11yScalePatch(cur(), 1.1))); true })
            actions.add(CustomAccessibilityAction("缩小") { applyPatches(listOf(id to a11yScalePatch(cur(), 1.0 / 1.1))); true })
            if (type != "section") {
                actions.add(CustomAccessibilityAction("顺时针旋转 15 度") { applyPatches(listOf(id to a11yRotatePatch(cur(), 15.0))); true })
                actions.add(CustomAccessibilityAction("逆时针旋转 15 度") { applyPatches(listOf(id to a11yRotatePatch(cur(), -15.0))); true })
            }
        }
        actions.add(CustomAccessibilityAction("置于顶层") { applyPatches(bringToFrontChanges(listOf(cur()), latestActiveItems)); true })
        actions.add(CustomAccessibilityAction("置于底层") { applyPatches(sendToBackChanges(listOf(cur()), latestActiveItems)); true })
        actions.add(CustomAccessibilityAction("复制一份") { duplicateItems(listOf(cur())); true })
        actions.add(
            CustomAccessibilityAction(if (locked) "解锁" else "锁定") {
                applyPatches(toggleLockChanges(listOf(cur())))
                true
            }
        )
        actions.add(CustomAccessibilityAction("删除") { deleteItems(listOf(id)); true })
        return actions
    }

    Box(
        modifier =
            Modifier.fillMaxSize()
                .clipToBounds()
                .onGloballyPositioned { stageCoords = it }
                .onSizeChanged { sz ->
                    stageSize = BoardSize((sz.width / density).toDouble(), (sz.height / density).toDouble())
                }
                .semantics { testTag = "board-stage" }
    ) {
        Box(
            modifier =
                Modifier.fillMaxSize()
                    .pointerInput(boardId, density) {
                        awaitEachGesture {
                            val firstDown = awaitFirstDown(requireUnconsumed = true)
                            val startScreen =
                                BoardPoint(
                                    firstDown.position.x / density.toDouble(),
                                    firstDown.position.y / density.toDouble(),
                                )
                            val startWorld = toWorld(startScreen, latestView)
                            val downTimeMs = SystemClock.uptimeMillis()

                            if (latestTool == BoardTool.TEXT) {
                                var moved = false
                                var multiTouch = false
                                val curView0 = latestView
                                while (true) {
                                    val event = awaitPointerEvent(PointerEventPass.Main)
                                    val pressed = event.changes.filter { it.pressed }
                                    if (pressed.size >= 2) {
                                        multiTouch = true
                                        initializedView = true
                                        val c = event.calculateCentroid(useCurrent = false)
                                        val pan = event.calculatePan()
                                        val zoom = event.calculateZoom()
                                        view =
                                            applyTransformGesture(
                                                view = latestView,
                                                centroid = BoardPoint(c.x / density.toDouble(), c.y / density.toDouble()),
                                                pan = BoardPoint(pan.x / density.toDouble(), pan.y / density.toDouble()),
                                                zoomFactor = zoom.toDouble(),
                                            )
                                        event.changes.forEach { it.consume() }
                                    } else if (pressed.isEmpty()) {
                                        if (!moved && !multiTouch && !event.changes.any { it.isConsumed }) {
                                            latestCreateTextAt(startWorld)
                                        }
                                        break
                                    } else if (!multiTouch) {
                                        val p = pressed.first()
                                        if (p.isConsumed) continue
                                        val dx = (p.position.x / density.toDouble()) - startScreen.x
                                        val dy = (p.position.y / density.toDouble()) - startScreen.y
                                        if (hypot(dx, dy) >= BOARD_DRAG_THRESHOLD_DP) {
                                            moved = true
                                            initializedView = true
                                            view = curView0.copy(x = curView0.x + dx, y = curView0.y + dy)
                                        }
                                    }
                                }
                                return@awaitEachGesture
                            }

                            if (latestTool == BoardTool.MARQUEE) {
                                var moved = false
                                var multiTouch = false
                                val baseSelection = emptySet<String>()
                                while (true) {
                                    val event = awaitPointerEvent(PointerEventPass.Main)
                                    val pressed = event.changes.filter { it.pressed }
                                    if (pressed.size >= 2) {
                                        multiTouch = true
                                        marqueeRect = null
                                        initializedView = true
                                        val c = event.calculateCentroid(useCurrent = false)
                                        val pan = event.calculatePan()
                                        val zoom = event.calculateZoom()
                                        view =
                                            applyTransformGesture(
                                                view = latestView,
                                                centroid = BoardPoint(c.x / density.toDouble(), c.y / density.toDouble()),
                                                pan = BoardPoint(pan.x / density.toDouble(), pan.y / density.toDouble()),
                                                zoomFactor = zoom.toDouble(),
                                            )
                                        event.changes.forEach { it.consume() }
                                    } else if (pressed.isEmpty()) {
                                        if (moved && !multiTouch) {
                                            marqueeRect = null
                                            if (latestSelectedIds.isNotEmpty()) {
                                                tool = BoardTool.SELECT
                                            }
                                        }
                                        break
                                    } else if (!multiTouch) {
                                        val p = pressed.first()
                                        if (p.isConsumed) continue
                                        val curScreen =
                                            BoardPoint(
                                                p.position.x / density.toDouble(),
                                                p.position.y / density.toDouble(),
                                            )
                                        val dist = hypot(curScreen.x - startScreen.x, curScreen.y - startScreen.y)
                                        if (!moved && dist >= BOARD_DRAG_THRESHOLD_DP) {
                                            moved = true
                                            actionsOpen = false
                                            actionsPop = null
                                        }
                                        if (moved) {
                                            p.consume()
                                            val rect = rectFrom(startWorld, toWorld(curScreen, latestView))
                                            marqueeRect = rect
                                            selectedIds = marqueeHits(rect, latestActiveItems, baseSelection)
                                        }
                                    }
                                }
                                return@awaitEachGesture
                            }

                            // SELECT tool gesture handling
                            val hitItem =
                                hitTestBoardItem(
                                    worldPt = startWorld,
                                    view = latestView,
                                    visibleItems = latestVisibleItems,
                                    measuredTextSizes = latestMeasuredTextSizes,
                                )
                            val hitId = hitItem?.s("id")
                            val wasAlreadySelected = hitId != null && hitId in latestSelectedIds
                            val view0 = latestView

                            var multiTouch = false
                            var dragMode = 0 // 0=none, 1=itemDrag, 2=canvasPan
                            var longPressed = false
                            var dragFrames0: Map<String, BoardFrame> = emptyMap()
                            var dragBox0: BoardRect? = null
                            var dragOthers: List<BoardRect> = emptyList()

                            while (true) {
                                val remainingMs = (450L - (SystemClock.uptimeMillis() - downTimeMs)).coerceAtLeast(1L)
                                val event =
                                    if (dragMode == 0 && !multiTouch && !longPressed) {
                                        withTimeoutOrNull(remainingMs) { awaitPointerEvent(PointerEventPass.Main) }
                                    } else {
                                        awaitPointerEvent(PointerEventPass.Main)
                                    }

                                if (event == null) {
                                    // Long-press fired while finger stayed stationary
                                    longPressed = true
                                    menuJob?.cancel()
                                    actionsOpen = false
                                    actionsPop = null
                                    if (hitItem != null && hitId != null) {
                                        if (hitId !in latestSelectedIds) {
                                            selectedIds = setOf(hitId)
                                        }
                                        contextMenu = BoardContextMenuState("item", startWorld)
                                    } else {
                                        selectedIds = emptySet()
                                        contextMenu = BoardContextMenuState("canvas", startWorld)
                                    }
                                    continue
                                }

                                val pressed = event.changes.filter { it.pressed }
                                if (pressed.size >= 2) {
                                    multiTouch = true
                                    if (dragMode == 1) {
                                        dragMode = 0
                                        liveFrames = emptyMap()
                                        liveGuides = emptyList()
                                        gestureActive = false
                                    }
                                    initializedView = true
                                    val c = event.calculateCentroid(useCurrent = false)
                                    val pan = event.calculatePan()
                                    val zoom = event.calculateZoom()
                                    view =
                                        applyTransformGesture(
                                            view = latestView,
                                            centroid = BoardPoint(c.x / density.toDouble(), c.y / density.toDouble()),
                                            pan = BoardPoint(pan.x / density.toDouble(), pan.y / density.toDouble()),
                                            zoomFactor = zoom.toDouble(),
                                        )
                                    event.changes.forEach { it.consume() }
                                    continue
                                }

                                if (pressed.isEmpty()) {
                                    val anyConsumed = event.changes.any { it.isConsumed }
                                    if (dragMode == 1) {
                                        val pending = liveFrames
                                        if (pending.isNotEmpty()) {
                                            val curById = latestItemsById
                                            val changes =
                                                pending.entries.mapNotNull { (id, newFrame) ->
                                                    val it = curById[id] ?: return@mapNotNull null
                                                    id to buildTransformPatch(it, newFrame)
                                                }
                                            latestApplyPatches(changes, true)
                                        }
                                        liveFrames = emptyMap()
                                        liveGuides = emptyList()
                                        gestureActive = false
                                    } else if (dragMode == 0 && !multiTouch && !longPressed && !anyConsumed) {
                                        val nowMs = SystemClock.uptimeMillis()
                                        if (hitItem != null && hitId != null) {
                                            if (wasAlreadySelected && lastTapItemId == hitId && (nowMs - lastTapAtMs) <= 280L) {
                                                menuJob?.cancel()
                                                lastTapItemId = null
                                                actionsOpen = false
                                                latestOpenEditor(hitItem)
                                            } else if (wasAlreadySelected) {
                                                lastTapItemId = hitId
                                                lastTapAtMs = nowMs
                                                menuJob?.cancel()
                                                menuJob =
                                                    scope.launch {
                                                        delay(260)
                                                        actionsPop = null
                                                        actionsOpen = !actionsOpen
                                                    }
                                            } else {
                                                menuJob?.cancel()
                                                selectedIds = setOf(hitId)
                                                actionsOpen = false
                                                actionsPop = null
                                                lastTapItemId = hitId
                                                lastTapAtMs = nowMs
                                            }
                                        } else {
                                            menuJob?.cancel()
                                            selectedIds = emptySet()
                                            actionsOpen = false
                                            actionsPop = null
                                            editingId = null
                                            contextMenu = null
                                        }
                                    }
                                    break
                                }

                                if (multiTouch || longPressed) continue

                                val p = pressed.first()
                                if (p.isConsumed && dragMode == 0) continue
                                val curScreen =
                                    BoardPoint(
                                        p.position.x / density.toDouble(),
                                        p.position.y / density.toDouble(),
                                    )
                                val dxScreen = curScreen.x - startScreen.x
                                val dyScreen = curScreen.y - startScreen.y

                                if (dragMode == 0 && hypot(dxScreen, dyScreen) >= BOARD_DRAG_THRESHOLD_DP) {
                                    if (hitItem != null && hitId != null) {
                                        val effectiveSelectedIds =
                                            if (hitId !in latestSelectedIds) {
                                                selectedIds = setOf(hitId)
                                                actionsOpen = false
                                                setOf(hitId)
                                            } else {
                                                latestSelectedIds
                                            }
                                        if (itemLocked(hitItem)) {
                                            continue
                                        }
                                        val curById = latestItemsById
                                        val unlockedIds =
                                            effectiveSelectedIds.filter { id ->
                                                val it = curById[id]
                                                it != null && !itemLocked(it)
                                            }
                                        if (unlockedIds.isEmpty()) continue
                                        val movingIds = withSectionContents(unlockedIds, latestActiveItems)
                                        val movingSet = movingIds.toSet()
                                        dragFrames0 =
                                            movingIds.mapNotNull { id ->
                                                curById[id]?.let { id to resolvedFrameForDisplay(it, emptyMap(), latestMeasuredTextSizes) }
                                            }.toMap()
                                        dragBox0 = groupBounds(dragFrames0.values.toList())
                                        dragOthers =
                                            latestVisibleItems
                                                .filter { it.s("id") !in movingSet && itemContentObj(it).s("type") != "stroke" }
                                                .map { frameBounds(resolvedFrameForDisplay(it, emptyMap(), latestMeasuredTextSizes)) }
                                        menuJob?.cancel()
                                        gestureActive = true
                                        dragMode = 1
                                    } else {
                                        menuJob?.cancel()
                                        selectedIds = emptySet()
                                        actionsOpen = false
                                        actionsPop = null
                                        dragMode = 2
                                    }
                                }

                                if (dragMode == 1) {
                                    p.consume()
                                    val curWorld = toWorld(curScreen, latestView)
                                    var dx = curWorld.x - startWorld.x
                                    var dy = curWorld.y - startWorld.y
                                    var guides = emptyList<SnapGuide>()
                                    val box0 = dragBox0
                                    if (latestSnapOn && dragOthers.isNotEmpty() && box0 != null) {
                                        val movedBox = box0.copy(x = box0.x + dx, y = box0.y + dy)
                                        val snap = snapToGuides(movedBox, dragOthers, 6.0 / latestView.k, 240.0 / latestView.k)
                                        dx += snap.dx
                                        dy += snap.dy
                                        guides = snap.guides
                                    }
                                    val nextFrames = LinkedHashMap<String, BoardFrame>(dragFrames0.size)
                                    for ((id, f0) in dragFrames0) {
                                        nextFrames[id] = f0.copy(x = boardJsRound(f0.x + dx), y = boardJsRound(f0.y + dy))
                                    }
                                    liveFrames = nextFrames
                                    liveGuides = guides
                                } else if (dragMode == 2) {
                                    p.consume()
                                    initializedView = true
                                    view = view0.copy(x = view0.x + dxScreen, y = view0.y + dyScreen)
                                }
                            }
                        }
                    }
        ) {
            BoardCanvasBackground(
                view = view,
                palette = palette,
                modifier = Modifier.fillMaxSize(),
            )

            CompositionLocalProvider(LocalDensity provides remember(density) { boardWorldDensity(density) }) {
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
                                            selected = itemId in selectedIds,
                                            marqueeActive = tool == BoardTool.MARQUEE,
                                            onTodoToggle = { nextContent ->
                                                applyPatches(listOf(itemId to obj("content" to nextContent)))
                                            },
                                            onNoteChecklistToggle = { blockIdx ->
                                                val latest = itemsById[itemId] ?: item
                                                val nextContent = toggleNoteChecklistBlock(itemContentObj(latest), blockIdx)
                                                if (nextContent != null) {
                                                    applyPatches(listOf(itemId to obj("content" to nextContent)))
                                                }
                                            },
                                            onTextMeasure = { measured ->
                                                val prev = measuredTextSizes[itemId]
                                                if (prev == null || abs(prev.w - measured.w) > 0.5 || abs(prev.h - measured.h) > 0.5) {
                                                    measuredTextSizes = measuredTextSizes + (itemId to measured)
                                                }
                                            },
                                            a11yActions = buildA11yActions(item),
                                            onA11yClick = {
                                                if (itemId in selectedIds) {
                                                    actionsPop = null
                                                    actionsOpen = !actionsOpen
                                                } else {
                                                    selectedIds = setOf(itemId)
                                                    actionsOpen = false
                                                }
                                            },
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
            }
        }

        // Selection boxes, handles, marquee, and snap guides in screen coordinates
        BoardOverlays(
            view = view,
            selectedItems = selectedItems,
            activeItems = allActiveItems,
            liveFrames = liveFrames,
            measuredTextSizes = measuredTextSizes,
            sectionHints = sectionHints,
            marqueeRect = marqueeRect,
            guides = liveGuides,
            dimLabel = dimLabel,
            groupAngleLabel = liveGroupAngleLabel,
            editingId = editingId,
            gestureActive = gestureActive,
            handlesEnabled = tool != BoardTool.MARQUEE,
            designColors = designColors,
            palette = palette,
            stageCoordsProvider = { stageCoords },
            onSingleHandleDragStart = ::startSingleHandleGesture,
            onGroupHandleDragStart = ::startGroupHandleGesture,
            onHandleDragMove = ::updateHandleGesture,
            onHandleDragEnd = ::endHandleGesture,
            onHandleDragCancel = ::cancelHandleGesture,
        )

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
                    text = "点下方「贴纸」或「文字」开始创作",
                    color = palette.muted,
                    fontSize = 14.sp,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                )
            }
        }

        // Action Bar + Pop-up + Arrange Rail (shown when selected item is tapped again)
        if (selectedItems.isNotEmpty() && actionsOpen && !gestureActive && editingId == null && selectionBounds != null) {
            BoardActionsOverlay(
                items = selectedItems,
                selectionBoundsWorld = selectionBounds,
                view = view,
                stageSize = stageSize,
                activePop = actionsPop,
                onTogglePop = { pop -> actionsPop = pop },
                onEdit = { item -> openEditor(item) },
                onColor = { colorId ->
                    val changes =
                        unlockedSelected
                            .filter { itemContentObj(it).s("type") in COLORABLE_TYPES }
                            .map { it ->
                                it.s("id") to obj("style" to itemStyleObj(it).copyJson().apply { put("color", colorId) })
                            }
                    applyPatches(changes)
                },
                onStyleVariant = { variantId ->
                    val changes =
                        unlockedSelected
                            .filter { b3VariantsFor(it) != null }
                            .map { it ->
                                it.s("id") to obj("style" to itemStyleObj(it).copyJson().apply { put("variant", variantId) })
                            }
                    applyPatches(changes)
                },
                onAlign = { mode ->
                    val frames =
                        unlockedSelected.associate {
                            it.s("id") to resolvedFrameForDisplay(it, emptyMap(), measuredTextSizes)
                        }
                    val aligned = alignFrames(frames, mode)
                    applyPatches(aligned.entries.map { (id, f) -> id to obj("frame" to f.toJson()) })
                },
                onWrapSection = { wrapInSection(selectedItems) },
                onFront = { applyPatches(bringToFrontChanges(selectedItems, allActiveItems)) },
                onBack = { applyPatches(sendToBackChanges(selectedItems, allActiveItems)) },
                onDuplicate = { duplicateItems(selectedItems) },
                onToggleLock = { applyPatches(toggleLockChanges(selectedItems)) },
                onDelete = { deleteItems(selectedItems.map { it.s("id") }) },
                designColors = designColors,
                palette = palette,
            )
        }

        // Top-left board title chip
        Surface(
            modifier =
                Modifier.align(Alignment.TopStart)
                    .padding(start = 14.dp, top = 10.dp)
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = {},
                    )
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

        // Top-right more menu (最近删除 / 全选 / 适应全板)
        Box(
            modifier =
                Modifier.align(Alignment.TopEnd)
                    .padding(end = 14.dp, top = 10.dp),
        ) {
            Surface(
                modifier = Modifier.semantics { testTag = "board-more-btn" },
                shape = RoundedCornerShape(999.dp),
                color = palette.elevated.copy(alpha = if (palette.reducedTransparency) 1f else 0.92f),
                border = BorderStroke(1.dp, palette.border),
                shadowElevation = if (palette.reducedTransparency) 0.dp else 3.dp,
            ) {
                IconButton(
                    onClick = { moreMenuOpen = true },
                    modifier = Modifier.size(40.dp),
                ) {
                    Icon(Icons.Outlined.MoreHoriz, contentDescription = "白板更多操作", tint = palette.text)
                }
            }
            DropdownMenu(
                expanded = moreMenuOpen,
                onDismissRequest = { moreMenuOpen = false },
            ) {
                DropdownMenuItem(
                    text = { Text("最近删除") },
                    onClick = {
                        moreMenuOpen = false
                        panelOpen = false
                        deletionsOpen = true
                    },
                    modifier = Modifier.semantics { testTag = "board-more-recent-deletions" },
                )
                DropdownMenuItem(
                    text = { Text("全选") },
                    enabled = allActiveItems.isNotEmpty(),
                    onClick = {
                        moreMenuOpen = false
                        selectAllItems()
                    },
                    modifier = Modifier.semantics { testTag = "board-more-select-all" },
                )
                DropdownMenuItem(
                    text = { Text("适应全板") },
                    enabled = allActiveItems.isNotEmpty(),
                    onClick = {
                        moreMenuOpen = false
                        fitContent()
                    },
                    modifier = Modifier.semantics { testTag = "board-more-fit" },
                )
            }
        }

        // Toast banner (5s delete undo + info notices)
        val activeToast = toast
        if (activeToast != null) {
            Surface(
                modifier =
                    Modifier.align(Alignment.BottomCenter)
                        .padding(bottom = 112.dp, start = 16.dp, end = 16.dp)
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            onClick = {},
                        )
                        .semantics { testTag = "board-toast-banner" },
                shape = RoundedCornerShape(999.dp),
                color = palette.text,
                shadowElevation = 6.dp,
            ) {
                Row(
                    modifier = Modifier.padding(start = 16.dp, end = if (activeToast.undoIds.isNotEmpty()) 6.dp else 16.dp, top = 6.dp, bottom = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = activeToast.message,
                        color = palette.page,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                    )
                    if (activeToast.undoIds.isNotEmpty()) {
                        TextButton(
                            onClick = {
                                val idsToRestore = activeToast.undoIds
                                toast = null
                                restoreItems(idsToRestore)
                            },
                            modifier = Modifier.height(32.dp).semantics { testTag = "board-toast-undo" },
                        ) {
                            Text("撤销", color = designColors.noteYellow, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                        }
                    }
                }
            }
        }

        // Bottom HUD: Zoom + Snap pill above Editing Toolbar
        Column(
            modifier =
                Modifier.align(Alignment.BottomCenter)
                    .padding(bottom = 10.dp, start = 10.dp, end = 10.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            BoardZoomAndSnapPill(
                zoomK = view.k,
                snapOn = snapOn,
                onZoomOut = { zoomBy(1.0 / BOARD_ZOOM_STEP) },
                onToggleZoom = ::toggleZoom,
                onZoomIn = { zoomBy(BOARD_ZOOM_STEP) },
                onZoom100 = ::zoomTo100,
                onToggleSnap = ::toggleSnap,
                onFitContent = ::fitContent,
                palette = palette,
            )
            BoardToolbar(
                activeTool = tool,
                panelOpen = panelOpen,
                canUndo = historyVersion >= 0 && history.canUndo,
                canRedo = historyVersion >= 0 && history.canRedo,
                onSelectTool = { nextTool ->
                    tool = nextTool
                    if (nextTool != BoardTool.SELECT && nextTool != BoardTool.MARQUEE) {
                        selectedIds = emptySet()
                        actionsOpen = false
                        actionsPop = null
                    }
                },
                onTogglePanel = {
                    deletionsOpen = false
                    panelOpen = !panelOpen
                },
                onUndo = ::performUndo,
                onRedo = ::performRedo,
                palette = palette,
            )
        }
    }

    // Long-press context menu
    val activeContextMenu = contextMenu
    if (activeContextMenu != null) {
        BoardContextMenuSheet(
            state = activeContextMenu,
            selectedItems = selectedItems,
            hasActiveItems = allActiveItems.isNotEmpty(),
            onDismiss = { contextMenu = null },
            onAddSpecAt = { spec, worldPt -> createFromSpec(spec, worldPt) },
            onSelectAll = ::selectAllItems,
            onFitContent = ::fitContent,
            onEdit = { item -> openEditor(item) },
            onOpenLookPop = { pop ->
                menuJob?.cancel()
                actionsPop = pop
                actionsOpen = true
            },
            onDuplicate = { duplicateItems(selectedItems) },
            onFront = { applyPatches(bringToFrontChanges(selectedItems, allActiveItems)) },
            onBack = { applyPatches(sendToBackChanges(selectedItems, allActiveItems)) },
            onAlign = { mode ->
                val frames =
                    unlockedSelected.associate {
                        it.s("id") to resolvedFrameForDisplay(it, emptyMap(), measuredTextSizes)
                    }
                val aligned = alignFrames(frames, mode)
                applyPatches(aligned.entries.map { (id, f) -> id to obj("frame" to f.toJson()) })
            },
            onWrapSection = { wrapInSection(selectedItems) },
            onToggleLock = { applyPatches(toggleLockChanges(selectedItems)) },
            onDelete = { deleteItems(selectedItems.map { it.s("id") }) },
            palette = palette,
        )
    }

    // Sticker panel sheet (Note / Emoji)
    if (panelOpen) {
        BoardStickerSheet(
            recentEmoji = recentEmoji,
            onSelectSpec = { spec -> createFromSpec(spec, null) },
            onDismiss = { panelOpen = false },
            designColors = designColors,
            palette = palette,
        )
    }

    // Recent deletions sheet
    if (deletionsOpen) {
        BoardRecentDeletionsSheet(
            deletedItems = store.boardSync.deletedItems,
            onRestore = { id -> restoreItems(listOf(id)) },
            onDismiss = { deletionsOpen = false },
            palette = palette,
        )
    }

    // Active object editor dialog / sheet
    val editingItem = editingId?.let { itemsById[it] }
    if (editingItem != null && editingItem.s("state") != "deleted") {
        val editId = editingItem.s("id")
        val editContent = itemContentObj(editingItem)
        when (editContent.s("type")) {
            "note" -> {
                BoardRichNoteEditDialog(
                    item = editingItem,
                    onCommit = { text, html, fontSize, tallerH ->
                        editingId = null
                        val patch = JSONObject()
                        if (text != editContent.s("text") || html != editContent.s("html")) {
                            patch.put("content", editContent.copyJson().apply {
                                put("text", text)
                                put("html", html)
                            })
                        }
                        val editStyle = itemStyleObj(editingItem)
                        val initialFontSize = editStyle.s("fontSize").ifBlank { "m" }
                        if (fontSize != initialFontSize) {
                            patch.put("style", editStyle.copyJson().apply { put("fontSize", fontSize) })
                        }
                        if (tallerH != null) {
                            patch.put("frame", itemBoardFrame(editingItem).copy(h = tallerH).toJson())
                        }
                        if (patch.length() > 0) applyPatches(listOf(editId to patch))
                    },
                    onDismiss = { editingId = null },
                    designColors = designColors,
                    palette = palette,
                )
            }
            "text" -> {
                BoardTextEditDialog(
                    item = editingItem,
                    onCommit = { text, newSize ->
                        editingId = null
                        if (text.trim().isEmpty()) {
                            history.popIfTopAdd(editId)
                            historyVersion += 1
                            deleteItems(listOf(editId), showDeleteToast = false, record = false)
                        } else {
                            val patch = JSONObject()
                            if (text != editContent.s("text")) {
                                patch.put("content", editContent.copyJson().apply { put("text", text) })
                            }
                            if (newSize != null) {
                                val f0 = itemBoardFrame(editingItem)
                                if (abs(f0.w - newSize.w) > 1.0 || abs(f0.h - newSize.h) > 1.0) {
                                    patch.put("frame", f0.copy(w = newSize.w, h = newSize.h).toJson())
                                }
                            }
                            if (patch.length() > 0) applyPatches(listOf(editId to patch))
                        }
                    },
                    onDismiss = { editingId = null },
                    palette = palette,
                )
            }
            "todo" -> {
                BoardTodoEditSheet(
                    item = editingItem,
                    onCommit = { nextContent, tallerH ->
                        editingId = null
                        val patch = JSONObject()
                        if (nextContent.toString() != editContent.toString()) {
                            patch.put("content", nextContent)
                        }
                        if (tallerH != null) {
                            patch.put("frame", itemBoardFrame(editingItem).copy(h = tallerH).toJson())
                        }
                        if (patch.length() > 0) applyPatches(listOf(editId to patch))
                    },
                    onDismiss = { editingId = null },
                    designColors = designColors,
                    palette = palette,
                )
            }
            "section" -> {
                BoardSectionRenameDialog(
                    item = editingItem,
                    onCommit = { title ->
                        editingId = null
                        if (title != editContent.s("title")) {
                            applyPatches(
                                listOf(
                                    editId to obj("content" to editContent.copyJson().apply { put("title", title) })
                                )
                            )
                        }
                    },
                    onDismiss = { editingId = null },
                    palette = palette,
                )
            }
        }
    }
}

@Composable
private fun BoardCanvasBackground(
    view: BoardViewport,
    palette: JourneyPalette,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier = modifier) {
        val spec = boardDotGridSpec(view)
        val stepPx = (spec.stepDp * density).toFloat()
        if (stepPx <= 0.5f) return@Canvas
        val radius = (spec.radiusDp * density).toFloat()
        val dotColor = palette.text.copy(alpha = spec.alpha)
        val rawStartX = (spec.firstX * density).toFloat()
        val rawStartY = (spec.firstY * density).toFloat()
        val startX = if (rawStartX - stepPx >= -radius) rawStartX - stepPx else rawStartX
        val startY = if (rawStartY - stepPx >= -radius) rawStartY - stepPx else rawStartY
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
